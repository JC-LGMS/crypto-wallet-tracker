// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jclg.cryptowallettracker.data.Balance
import com.jclg.cryptowallettracker.data.BalanceEntry
import com.jclg.cryptowallettracker.data.BalanceSnapshot
import com.jclg.cryptowallettracker.data.Balances
import com.jclg.cryptowallettracker.data.BackupPayload
import com.jclg.cryptowallettracker.data.ChartRange
import com.jclg.cryptowallettracker.data.Coin
import com.jclg.cryptowallettracker.data.Coins
import com.jclg.cryptowallettracker.data.Currency
import com.jclg.cryptowallettracker.data.Bis
import com.jclg.cryptowallettracker.data.ExportCodec
import com.jclg.cryptowallettracker.data.HistoryState
import com.jclg.cryptowallettracker.data.LockCode
import com.jclg.cryptowallettracker.data.LockType
import com.jclg.cryptowallettracker.data.Market
import com.jclg.cryptowallettracker.data.MarketSnapshot
import com.jclg.cryptowallettracker.data.Markets
import com.jclg.cryptowallettracker.data.PriceSource
import com.jclg.cryptowallettracker.data.Rates
import com.jclg.cryptowallettracker.data.Settings
import com.jclg.cryptowallettracker.data.SettingsPayload
import com.jclg.cryptowallettracker.data.SettingsStore
import com.jclg.cryptowallettracker.data.SnapshotStore
import com.jclg.cryptowallettracker.data.SourceId
import com.jclg.cryptowallettracker.data.ThemeMode
import com.jclg.cryptowallettracker.data.Wallet
import com.jclg.cryptowallettracker.data.WalletCodec
import com.jclg.cryptowallettracker.data.WalletPayload
import com.jclg.cryptowallettracker.data.WalletStore
import com.jclg.cryptowallettracker.sync.SyncScheduler
import com.jclg.cryptowallettracker.data.friendly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.util.Collections

data class UiState(
    val wallets: List<Wallet> = emptyList(),
    val settings: Settings = Settings(),
    val markets: Map<String, Market> = emptyMap(),
    val rates: Rates = Rates(mapOf(Currency.USD to 1.0)),
    val balances: Map<String, Balance> = emptyMap(),
    val history: Map<String, HistoryState> = emptyMap(),
    /** Top 100 des cryptos (catalogue des marchés et des réglages). */
    val catalog: List<Coin> = Coins.all,
    val quotesUpdatedAt: Long? = null,
    val refreshing: Boolean = false,
    /** Progression de la synchro globale : éléments terminés / à faire. */
    val syncDone: Int = 0,
    val syncTotal: Int = 0,
    val message: String? = null,
    /** Échecs de la dernière synchronisation : donnée + source. */
    val syncErrors: List<String> = emptyList(),
    /** Un import chiffré attend son code. */
    val importLocked: Boolean = false,
    val importError: String? = null,
    /** Les cours affichés viennent du disque : la dernière synchro des cours a échoué. */
    val quotesFromCache: Boolean = false,
    /** Résultat détaillé du dernier import. */
    val importReport: ImportReport? = null,
    /** Fichier de portefeuilles illisible : copie `.bad` conservée, rien n'est affiché. */
    val storageError: String? = null,
    /** Réglages illisibles : le verrou ne peut pas être vérifié, rien n'est affiché. */
    val settingsUnreadable: Boolean = false,
) {
    fun price(coinId: String): Double? {
        val usd = markets[coinId]?.priceUsd ?: return null
        val rate = rates.rate(settings.currency) ?: return null
        return usd * rate
    }

    /** Somme des portefeuilles disponibles ; `incomplete` si un solde ou un cours manque. */
    fun total(): TotalSummary {
        var sum = 0.0
        var incomplete = false
        for (wallet in wallets) {
            val amount = balances[wallet.id]?.amount
            val price = price(wallet.coinId)
            if (amount == null || price == null) {
                incomplete = true
            } else {
                sum += amount * price
            }
        }
        return TotalSummary(sum, incomplete)
    }

    /** Avancement réel, utilisable même quand les animations système sont désactivées. */
    val syncProgress: Float?
        get() = if (syncTotal > 0) (syncDone.toFloat() / syncTotal).coerceIn(0f, 1f) else null
}

data class TotalSummary(val value: Double, val incomplete: Boolean)

/** Portefeuilles importés, détail des refus et sort des réglages/marchés. */
data class ImportReport(val added: Int, val rejected: List<String>, val note: String? = null)

/** Clé de déduplication : la casse ne compte que pour les adresses hexadécimales. */
internal fun addressKey(wallet: Wallet): String {
    val address = if (wallet.address.startsWith("0x")) wallet.address.lowercase() else wallet.address
    return "${wallet.coinId}|$address"
}

/** Valide un import sans toucher à l'état : rend les portefeuilles à ajouter et les refus. */
internal fun validateImport(
    payloads: List<WalletPayload>,
    existing: List<Wallet>,
): Pair<List<Wallet>, List<String>> {
    val seen = existing.mapTo(HashSet()) { addressKey(it) }
    val added = mutableListOf<Wallet>()
    val rejected = mutableListOf<String>()
    payloads.forEach { payload ->
        val wallet = payload.toWallet()
        val coin = wallet?.coin
        val reason = when {
            wallet == null || coin == null -> "crypto inconnue"
            wallet.address.isBlank() -> "adresse vide"
            coin.sources.isEmpty() -> "crypto sans source de solde"
            !coin.matchesAddress(wallet.address) -> "adresse ${coin.symbol} invalide"
            coin.symbol == "XMR" && !Coins.validViewKey(wallet.viewKey) ->
                "clé d'affichage invalide (64 caractères hexadécimaux)"
            !seen.add(addressKey(wallet)) -> "déjà présent"
            else -> null
        }
        if (wallet != null && reason == null) {
            added += wallet
        } else {
            rejected += "${coin?.symbol ?: payload.c} ${payload.a.trim().take(12)}… : $reason"
        }
    }
    return added to rejected
}

/** Vrai si un rafraîchissement forcé est inutile : réussite ou tentative de moins d'une minute. */
internal fun forceTooSoon(now: Long, lastFetchedAt: Long?, lastAttemptAt: Long? = null): Boolean =
    (lastFetchedAt != null && now - lastFetchedAt < 60_000L) ||
        (lastAttemptAt != null && now - lastAttemptAt < 60_000L)

/** Applique les réglages et marchés importés sans toucher au verrou ni au jeu bis. */
internal fun mergeSettings(
    current: Settings,
    payload: SettingsPayload?,
    markets: List<String>?,
): Settings {
    val withMarkets = if (markets != null) current.copy(homeCharts = markets) else current
    return if (payload == null) withMarkets else withMarkets.copy(
        theme = payload.theme,
        currency = payload.currency,
        priceSource = payload.priceSource,
        chartRanges = payload.chartRanges,
        backgroundSyncHours = payload.backgroundSyncHours,
        notifyBalanceChange = payload.notifyBalanceChange,
        hideBalances = payload.hideBalances,
        etherscanKey = payload.etherscanKey,
        beaconchainKey = payload.beaconchainKey,
        blockscoutKey = payload.blockscoutKey,
    )
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = WalletStore(app)
    private val settingsStore = SettingsStore(app)
    private val snapshotStore = SnapshotStore(app)
    private val bisStore = WalletStore(app, "bis-wallets.json")
    private val bisSnapshotStore = SnapshotStore(app, "bis-snapshot.json")
    private var activeStore = store
    private var activeSnapshotStore = snapshotStore
    private var bisMode = false
    /** Incrémenté à chaque bascule : une synchro de l'autre mode ne doit rien écrire. */
    private var modeGeneration = 0
    /** Session déverrouillée : survit à une rotation, pas à la mort du processus. */
    var unlocked = false
    private val _state = MutableStateFlow(
        UiState(wallets = store.load(), settings = settingsStore.load()),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var quotesLoading = false
    private var quoteAttemptAt: Long? = null
    private var activeRefreshes = 0
    private var pendingImport: String? = null

    init {
        // Le marqueur de session leurre ne survit pas à la mort du processus.
        settingsStore.setBisSession(false)
        _state.update { it.copy(settingsUnreadable = settingsStore.loadError) }
        SyncScheduler.apply(app, _state.value.settings.backgroundSyncHours)
        storageWarning(store)?.let { warning -> _state.update { it.copy(storageError = warning) } }
        val generation = modeGeneration
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { snapshotStore.load() }
            if (staleGeneration(generation)) return@launch
            applySavedSnapshot(saved)
            sync()
        }
    }

    /**
     * Bascule entre les vraies données et celles du mode leurre.
     * Les fichiers sont séparés : rien des vrais portefeuilles n'est modifié.
     */
    fun setBisMode(enabled: Boolean) {
        if (bisMode == enabled) return
        bisMode = enabled
        modeGeneration++
        val generation = modeGeneration
        settingsStore.setBisSession(enabled)
        var seeded = false
        if (enabled) {
            activeStore = bisStore
            activeSnapshotStore = bisSnapshotStore
            val exists = bisStore.exists()
            val stored = if (exists) bisStore.load() else emptyList()
            // Versions ≤ 1.11 : adresses factices, remplacées une fois par les vraies.
            val wallets = Bis.walletsFor(stored, exists)
            val changed = wallets != stored
            seeded = changed && bisStore.save(wallets)
            val saveFailed = changed && !seeded
            val shown = if (saveFailed) stored else wallets
            val shownIds = shown.mapTo(HashSet()) { it.id }
            val settings = settingsStore.load()
            _state.update { s ->
                s.copy(
                    wallets = shown,
                    settings = settings.copy(
                        homeCharts = settings.bisHomeCharts ?: Bis.wallets.map { it.coinId },
                    ),
                    settingsUnreadable = settingsStore.loadError,
                    // Soldes relus du snapshot après coup : ceux de l'ancienne liste
                    // ne correspondent plus aux adresses.
                    balances = if (seeded) s.balances.filterKeys { it !in shownIds } else s.balances,
                    refreshing = false,
                    message = null,
                    syncErrors = emptyList(),
                    importLocked = false,
                    importError = null,
                    importReport = null,
                    storageError = storageWarning(bisStore),
                )
            }
            if (saveFailed) showMessage("Enregistrement impossible")
        } else {
            activeStore = store
            activeSnapshotStore = snapshotStore
            _state.update { s ->
                s.copy(
                    wallets = store.load(),
                    settings = settingsStore.load(),
                    settingsUnreadable = settingsStore.loadError,
                    refreshing = false,
                    message = null,
                    syncErrors = emptyList(),
                    importLocked = false,
                    importError = null,
                    importReport = null,
                    storageError = storageWarning(store),
                )
            }
        }
        val targetSnapshotStore = if (enabled) bisSnapshotStore else snapshotStore
        val skipSavedBalances = seeded
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { targetSnapshotStore.load() }
            if (staleGeneration(generation)) return@launch
            applySavedSnapshot(if (skipSavedBalances) saved.copy(balances = emptyMap()) else saved)
            persistSnapshot()
            sync(force = false)
        }
    }

    /** Intègre un snapshot relu du disque sans écraser des données plus récentes en mémoire. */
    private fun applySavedSnapshot(saved: BalanceSnapshot) {
        if (saved.balances.isEmpty() && saved.markets.isEmpty() &&
            saved.rates.byCurrency.isEmpty() && saved.quotesUpdatedAt == null
        ) return
        _state.update { s ->
            val balances = s.balances.toMutableMap()
            saved.balances.forEach { (id, entry) ->
                val current = balances[id]
                if (current == null || (current.updatedAt ?: 0L) <= entry.updatedAt) {
                    balances[id] = (current ?: Balance()).copy(
                        amount = entry.amount,
                        updatedAt = entry.updatedAt,
                        error = null,
                    )
                }
            }
            val useSavedQuotes = saved.markets.isNotEmpty() &&
                (s.quotesUpdatedAt == null || (saved.quotesUpdatedAt ?: 0L) >= s.quotesUpdatedAt)
            s.copy(
                balances = balances,
                markets = if (useSavedQuotes) saved.markets else s.markets,
                rates = if (saved.rates.byCurrency.isNotEmpty() &&
                    (useSavedQuotes || s.rates.byCurrency.size <= 1)
                ) {
                    Rates(saved.rates.byCurrency)
                } else {
                    s.rates
                },
                quotesUpdatedAt = if (useSavedQuotes) {
                    saved.quotesUpdatedAt ?: s.quotesUpdatedAt
                } else {
                    s.quotesUpdatedAt
                },
            )
        }
    }

    /**
     * Synchronise les données périmées (24 h) ou tout si [force].
     * Les anciennes valeurs restent affichées tant qu'une synchro n'a pas réussi.
     */
    fun sync(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val snapshot = _state.value
        val wallets = snapshot.wallets
        val generation = modeGeneration

        val quotesStale = force || snapshot.quotesUpdatedAt.let { it == null || now - it > QUOTES_TTL }
        val toRefresh = wallets.filter { wallet ->
            snapshot.balances[wallet.id].let { balance ->
                // Un solde absent (échec précédent) doit être retenté sans attendre 24 h.
                balance?.loading != true && (force || balance?.amount == null ||
                    balance?.updatedAt.let { it == null || now - it > WALLET_TTL })
            }
        }
        if (!quotesStale && toRefresh.isEmpty()) return

        _state.update { s ->
            s.copy(
                syncErrors = if (force) emptyList() else s.syncErrors,
                balances = s.balances + toRefresh.associate { wallet ->
                    wallet.id to (s.balances[wallet.id] ?: Balance()).copy(loading = true, error = null)
                },
                syncDone = 0,
                syncTotal = toRefresh.size + if (quotesStale) 1 else 0,
            )
        }
        beginRefresh()

        val failures = Collections.synchronizedList(mutableListOf<String>())

        viewModelScope.launch {
            try {
                supervisorScope {
                    if (quotesStale) launch {
                        fetchQuotes(force, failures)
                        markProgress(generation)
                    }
                    toRefresh.forEach { wallet ->
                        launch {
                            fetchBalance(wallet, failures, generation)
                            markProgress(generation)
                        }
                    }
                }
                _state.update { s ->
                    if (staleGeneration(generation)) s
                    else s.copy(syncErrors = (s.syncErrors + failures).distinct())
                }
            } finally {
                endRefresh()
            }
            persistSnapshot()
        }
    }

    /** Pull-to-refresh d'un portefeuille : solde + historique. */
    fun refreshWallet(wallet: Wallet, force: Boolean = true) {
        val failures = Collections.synchronizedList(mutableListOf<String>())
        val generation = modeGeneration
        _state.update { s ->
            s.copy(
                balances = s.balances + (
                    wallet.id to (s.balances[wallet.id] ?: Balance()).copy(loading = true, error = null)
                    ),
                syncDone = 0,
                syncTotal = 1,
            )
        }
        beginRefresh()
        viewModelScope.launch {
            try {
                fetchBalance(wallet, failures, generation)
                markProgress(generation)
                loadHistory(wallet, force, generation)
                _state.update { s ->
                    if (staleGeneration(generation)) s
                    else s.copy(syncErrors = (s.syncErrors + failures).distinct())
                }
            } finally {
                endRefresh()
            }
            persistSnapshot()
        }
    }

    private suspend fun fetchQuotes(force: Boolean, failures: MutableList<String>) {
        if (quotesLoading) return
        quotesLoading = true
        quoteAttemptAt = System.currentTimeMillis()
        val source = _state.value.settings.priceSource
        runCatching { Markets.snapshot(source, force) }
            .onSuccess { applyQuotes(it) }
            .onFailure { e ->
                failures.add("Cours, variations et mini-courbes — ${source.label} (${e.friendly()})")
                // Cours en cache : on les garde et on le signale sur l'accueil.
                _state.update { if (it.markets.isEmpty()) it else it.copy(quotesFromCache = true) }
            }
        quotesLoading = false
    }

    private fun applyQuotes(snapshot: MarketSnapshot) {
        _state.update { current ->
            current.copy(
                markets = snapshot.markets,
                rates = snapshot.rates,
                quotesUpdatedAt = snapshot.fetchedAt,
                catalog = snapshot.catalog,
                // Une réapplication du cache ne prouve pas qu'une synchro a réussi.
                quotesFromCache = if (snapshot.fetchedAt == current.quotesUpdatedAt) {
                    current.quotesFromCache
                } else {
                    false
                },
            )
        }
    }

    private suspend fun fetchBalance(wallet: Wallet, failures: MutableList<String>, generation: Int) {
        val settings = _state.value.settings
        val result = runCatching {
            Balances.balance(
                wallet,
                settings.etherscanKey,
                settings.beaconchainKey,
                settings.blockscoutKey,
            )
        }
        _state.update { s ->
            val previous = s.balances[wallet.id] ?: Balance()
            val balance = result.fold(
                onSuccess = {
                    previous.copy(
                        amount = it,
                        loading = false,
                        error = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                },
                onFailure = { previous.copy(loading = false, error = it.friendly()) },
            )
            s.copy(balances = s.balances + (wallet.id to balance))
        }
        result.exceptionOrNull()?.let { e ->
            // L'erreur nomme le portefeuille : elle ne doit pas apparaître dans l'autre mode.
            if (staleGeneration(generation)) return
            val coin = wallet.coin?.symbol ?: wallet.coinId
            val source = wallet.sourceOrFirst?.label ?: "source inconnue"
            failures.add("Solde $coin — $source (${e.friendly()})")
        }
    }

    /**
     * Rafraîchit les cours sans indicateur ni alerte. [force] sert à l'ouverture d'un graphique
     * (au plus une fois par minute) pour que la fiche et les Marchés montrent la même valeur.
     * L'écriture du snapshot est laissée à la synchro suivante.
     */
    fun refreshQuotes(force: Boolean = false) {
        if (quotesLoading) return
        if (force && forceTooSoon(
                System.currentTimeMillis(),
                _state.value.quotesUpdatedAt,
                quoteAttemptAt,
            )
        ) return
        viewModelScope.launch {
            fetchQuotes(force, Collections.synchronizedList(mutableListOf()))
        }
    }

    /** Rafraîchit les logos (et les cours) puis recharge les images. */
    fun refreshLogos() {
        viewModelScope.launch {
            runCatching { Markets.snapshot(_state.value.settings.priceSource, force = true) }
                .onSuccess {
                    applyQuotes(it)
                    LogoLoader.clear()
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(syncErrors = (it.syncErrors + "Logos — CoinGecko (${e.friendly()})").distinct())
                    }
                }
        }
    }

    fun upsert(wallet: Wallet) {
        val list = _state.value.wallets
        val index = list.indexOfFirst { it.id == wallet.id }
        val old = list.getOrNull(index)
        val updated = if (index >= 0) list.toMutableList().also { it[index] = wallet } else list + wallet
        if (!persist(updated)) return
        // Changer de crypto, d'adresse ou de source invalide le solde et les transactions de l'ancienne.
        if (old != null) {
            val identityChanged = old.coinId != wallet.coinId || old.address != wallet.address ||
                old.sourceOrFirst != wallet.sourceOrFirst || old.viewKey != wallet.viewKey
            if (identityChanged) {
                _state.update {
                    it.copy(balances = it.balances - wallet.id, history = it.history - wallet.id)
                }
            }
        }
        refreshWallet(wallet)
    }

    fun delete(wallet: Wallet) {
        if (!persist(_state.value.wallets.filterNot { it.id == wallet.id })) return
        _state.update {
            it.copy(
                balances = it.balances - wallet.id,
                history = it.history - wallet.id,
            )
        }
        sync()
    }

    /** Déplace un portefeuille de [delta] rangs dans l'ordre de l'accueil. */
    fun moveWallet(wallet: Wallet, delta: Int) {
        val list = _state.value.wallets.toMutableList()
        val from = list.indexOfFirst { it.id == wallet.id }
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        persist(list)
    }

    fun setWalletSource(wallet: Wallet, source: SourceId) {
        val updated = wallet.copy(source = source)
        if (!persist(_state.value.wallets.map { if (it.id == updated.id) updated else it })) return
        refreshWallet(updated, force = true)
    }

    fun loadHistory(wallet: Wallet, force: Boolean = false, generation: Int = modeGeneration) {
        val coin = wallet.coin ?: return
        val source = wallet.sourceOrFirst
        val current = _state.value.history[wallet.id]

        if (source == null) {
            _state.update {
                it.copy(history = it.history + (wallet.id to HistoryState(note = "Aucune source de solde pour ${coin.symbol}.")))
            }
            return
        }
        if (!source.history) {
            val hint = coin.sources.filter { it.history }.joinToString { it.label }
            val note = if (hint.isBlank()) {
                "Historique non disponible pour ${coin.symbol}."
            } else {
                "Historique non disponible via ${source.label}. Sources avec historique : $hint."
            }
            _state.update { it.copy(history = it.history + (wallet.id to HistoryState(note = note))) }
            return
        }

        val fresh = current?.updatedAt?.let { System.currentTimeMillis() - it < WALLET_TTL } == true
        if (!force && fresh) return
        if (current?.loading == true) return

        _state.update {
            it.copy(history = it.history + (wallet.id to (current ?: HistoryState()).copy(loading = true, error = null)))
        }
        val blockscoutKey = _state.value.settings.blockscoutKey
        viewModelScope.launch {
            val result = runCatching { Balances.history(wallet, blockscoutKey) }
            _state.update { s ->
                val previous = s.history[wallet.id] ?: HistoryState()
                val history = result.fold(
                    onSuccess = { page ->
                        previous.copy(
                            txs = page.txs,
                            hasMore = page.hasMore,
                            loading = false,
                            error = null,
                            updatedAt = System.currentTimeMillis(),
                        )
                    },
                    onFailure = { previous.copy(loading = false, error = it.friendly()) },
                )
                // L'erreur nomme la crypto : elle ne doit pas apparaître dans l'autre mode.
                val errors = if (staleGeneration(generation)) s.syncErrors
                else result.exceptionOrNull()?.let { e ->
                    (s.syncErrors + "Historique ${coin.symbol} — ${source.label} (${e.friendly()})").distinct()
                } ?: s.syncErrors
                s.copy(history = s.history + (wallet.id to history), syncErrors = errors)
            }
        }
    }

    fun setTheme(mode: ThemeMode) {
        updateSettings { it.copy(theme = mode) }
    }

    fun setCurrency(currency: Currency) {
        updateSettings { it.copy(currency = currency) }
    }

    fun setHideBalances(hidden: Boolean) {
        updateSettings { it.copy(hideBalances = hidden) }
    }

    /** Enregistre un PIN ou un schéma (haché) ; [LockType.NONE] efface le verrou. */
    fun setLock(type: LockType, code: String = "") {
        if (type == LockType.NONE) {
            updateSettings {
                it.copy(
                    lockType = type,
                    lockSalt = "",
                    lockCodeHash = "",
                    bisCodeSalt = "",
                    bisCodeHash = "",
                )
            }
            return
        }
        val previousType = _state.value.settings.lockType
        viewModelScope.launch {
            // PBKDF2 : hors du fil principal, sinon l'interface se fige.
            val (salt, hash) = withContext(Dispatchers.Default) { LockCode.hash(code) }
            val settings = _state.value.settings
            val clashes = withContext(Dispatchers.Default) { codeClashesWithBis(code, settings) }
            if (clashes) {
                showMessage("Choisissez un autre code.")
                return@launch
            }
            updateSettings {
                it.copy(
                    lockType = type,
                    lockSalt = salt,
                    lockCodeHash = hash,
                    // Le code de leurre suit le même type d'entrée que le vrai code.
                    bisCodeSalt = if (type == previousType) it.bisCodeSalt else "",
                    bisCodeHash = if (type == previousType) it.bisCodeHash else "",
                )
            }
        }
    }

    /** Enregistre (ou efface) le code qui ouvre le jeu de portefeuilles de leurre. */
    fun setBisCode(code: String) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) {
            updateSettings { it.copy(bisCodeSalt = "", bisCodeHash = "") }
            return
        }
        val settings = _state.value.settings
        if (!settings.lockEnabled) {
            showMessage("Activez d'abord un PIN ou un schéma.")
            return
        }
        viewModelScope.launch {
            val same = withContext(Dispatchers.Default) {
                LockCode.verify(trimmed, settings.lockSalt, settings.lockCodeHash)
            }
            if (same) {
                showMessage("Choisissez un autre code.")
                return@launch
            }
            val (salt, hash) = withContext(Dispatchers.Default) { LockCode.hash(trimmed) }
            if (updateSettings { it.copy(bisCodeSalt = salt, bisCodeHash = hash) }) {
                showMessage("Code enregistré.")
            }
        }
    }

    fun setApiKeys(etherscanKey: String, beaconchainKey: String, blockscoutKey: String) {
        updateSettings {
            it.copy(
                etherscanKey = etherscanKey.trim(),
                beaconchainKey = beaconchainKey.trim(),
                blockscoutKey = blockscoutKey.trim(),
            )
        }
    }

    fun setNotifyBalanceChange(enabled: Boolean) {
        updateSettings { it.copy(notifyBalanceChange = enabled) }
    }

    fun setBackgroundSyncHours(hours: Int) {
        if (updateSettings { it.copy(backgroundSyncHours = hours) }) {
            SyncScheduler.apply(getApplication(), hours)
        }
    }

    fun setPriceSource(source: PriceSource) {
        if (updateSettings { it.copy(priceSource = source) }) sync(force = true)
    }

    fun toggleHomeChart(coinId: String) {
        val enabled = coinId !in _state.value.settings.homeCharts
        val updated = if (enabled) {
            _state.value.settings.homeCharts + coinId
        } else {
            _state.value.settings.homeCharts - coinId
        }
        updateSettings {
            if (bisMode) it.copy(homeCharts = updated, bisHomeCharts = updated)
            else it.copy(homeCharts = updated)
        }
    }

    /** Déplace une crypto de [delta] rangs parmi les graphiques de l'accueil. */
    fun moveChart(coinId: String, delta: Int) {
        val current = _state.value.settings.homeCharts
        val from = current.indexOf(coinId)
        val to = from + delta
        if (from < 0 || to !in current.indices) return
        val list = current.toMutableList()
        list.add(to, list.removeAt(from))
        updateSettings {
            if (bisMode) it.copy(homeCharts = list, bisHomeCharts = list)
            else it.copy(homeCharts = list)
        }
    }

    /** Mémorise la période du graphique pour chaque crypto. */
    fun setChartRange(coinId: String, range: ChartRange) {
        updateSettings { settings ->
            settings.copy(chartRanges = settings.chartRanges + (coinId to range.name))
        }
    }

    fun importText(text: String) {
        val backup = runCatching { WalletCodec.decodeBackup(text) }.getOrNull()
        if (backup == null) {
            showMessage("Import impossible : fichier non reconnu")
            return
        }
        val existing = _state.value.wallets
        val (added, rejected) = validateImport(backup.wallets, existing)
        val walletsSaved = added.isEmpty() || persist(existing + added)
        val imported = if (walletsSaved) added.size else 0
        val failures = if (walletsSaved) backup.rejected + rejected
        else backup.rejected + rejected + "Portefeuilles non enregistrés"
        var note: String? = null
        var settingsApplied = false
        var priceSourceChanged = false
        val hasSettings = backup.settings != null
        val hasMarkets = backup.markets != null
        if (hasSettings || hasMarkets) {
            val previous = _state.value.settings
            var merged = mergeSettings(previous, backup.settings, backup.markets)
            // En mode bis, les marchés importés deviennent ceux de ce jeu, sans toucher aux vrais.
            if (bisMode && backup.markets != null) merged = merged.copy(bisHomeCharts = backup.markets)
            if (updateSettings { merged }) {
                SyncScheduler.apply(getApplication(), merged.backgroundSyncHours)
                if (!bisMode) {
                    note = when {
                        hasSettings && hasMarkets -> "Réglages et marchés importés."
                        hasSettings -> "Réglages importés."
                        else -> "Marchés importés."
                    }
                }
                settingsApplied = true
                priceSourceChanged = previous.priceSource != merged.priceSource
            }
        }
        if (walletsSaved && added.isNotEmpty() || settingsApplied) sync(force = priceSourceChanged)
        _state.update { it.copy(importReport = ImportReport(imported, failures, note)) }
    }

    fun clearImportReport() {
        _state.update { it.copy(importReport = null) }
    }

    fun clearStorageError() {
        _state.update { it.copy(storageError = null) }
    }

    /** Tente de récupérer les entrées valides de la copie `.bad`. */
    fun restoreBadCopy() {
        val existing = _state.value.wallets
        val recovered = activeStore.readBadCopy()
        if (recovered.isEmpty()) {
            showMessage("Aucune entrée récupérable dans la copie")
            return
        }
        val seen = existing.mapTo(HashSet()) { addressKey(it) }
        val added = recovered.filter { seen.add(addressKey(it)) }
        if (added.isEmpty()) {
            showMessage("Aucune entrée à restaurer dans la copie")
            return
        }
        if (!persist(existing + added)) return
        _state.update { it.copy(storageError = null) }
        showMessage("${added.size} portefeuille(s) restauré(s)")
        sync()
    }

    private fun storageWarning(walletStore: WalletStore): String? = walletStore.badCopy?.let { name ->
        "Le fichier de portefeuilles contenait des données illisibles. Une copie du fichier " +
            "d'origine est conservée sous $name ; les entrées concernées ne sont pas affichées. " +
            "Utilisez « Restaurer la copie » pour récupérer les entrées valides."
    }

    fun exportTo(uri: Uri, code: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val s = _state.value
                val backup = BackupPayload(
                    wallets = s.wallets.map { WalletPayload.from(it) },
                    markets = s.settings.homeCharts,
                    settings = SettingsPayload.from(s.settings),
                )
                val plain = WalletCodec.encodeBackup(backup)
                val text = if (code.isBlank()) plain else ExportCodec.encrypt(plain, code)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray())
                } ?: error("fichier inaccessible")
            }.onSuccess { showMessage("Export effectué") }
                .onFailure { e -> showMessage("Export impossible : ${e.friendly()}") }
        }
    }

    fun importFrom(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val text = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()
                    ?.use { it.readText() } ?: error("fichier inaccessible")
            }.getOrElse { e ->
                showMessage("Lecture impossible : ${e.friendly()}")
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (ExportCodec.isEncrypted(text)) {
                    pendingImport = text
                    _state.update { it.copy(importLocked = true, importError = null) }
                } else {
                    importText(text)
                }
            }
        }
    }

    fun importEncrypted(code: String) {
        val text = pendingImport ?: return
        viewModelScope.launch {
            // PBKDF2 : hors du fil principal, sinon l'interface se fige.
            val result = withContext(Dispatchers.Default) { runCatching { ExportCodec.decrypt(text, code) } }
            result.onSuccess { plain ->
                pendingImport = null
                _state.update { it.copy(importLocked = false, importError = null) }
                importText(plain)
            }.onFailure { e ->
                _state.update { it.copy(importError = e.message ?: "code incorrect") }
            }
        }
    }

    fun cancelImportCode() {
        pendingImport = null
        _state.update { it.copy(importLocked = false, importError = null) }
    }

    fun showMessage(message: String) {
        _state.update { it.copy(message = message) }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    fun clearSyncErrors() {
        _state.update { it.copy(syncErrors = emptyList()) }
    }

    private fun beginRefresh() {
        activeRefreshes++
        _state.update { it.copy(refreshing = true) }
    }

    private fun endRefresh() {
        activeRefreshes = (activeRefreshes - 1).coerceAtLeast(0)
        _state.update {
            if (activeRefreshes > 0) {
                it.copy(refreshing = true)
            } else {
                it.copy(refreshing = false, syncDone = 0, syncTotal = 0)
            }
        }
    }

    private fun markProgress(generation: Int) {
        if (staleGeneration(generation)) return
        _state.update { it.copy(syncDone = (it.syncDone + 1).coerceAtMost(it.syncTotal)) }
    }

    /** Une synchro commencée dans l'autre mode n'écrit rien : elle nommerait les mauvais portefeuilles. */
    private fun staleGeneration(generation: Int): Boolean = generation != modeGeneration

    private fun updateSettings(block: (Settings) -> Settings): Boolean {
        val settings = block(_state.value.settings)
        // En mode leurre, la liste de marchés réelle ne doit jamais être écrasée.
        val toSave = if (bisMode) settings.copy(homeCharts = settingsStore.load().homeCharts) else settings
        if (!settingsStore.save(toSave)) {
            showMessage("Enregistrement impossible")
            return false
        }
        _state.update { it.copy(settings = settings) }
        return true
    }

    private fun persist(wallets: List<Wallet>): Boolean {
        if (!activeStore.save(wallets)) {
            showMessage("Enregistrement impossible")
            return false
        }
        _state.update { it.copy(wallets = wallets) }
        return true
    }

    private suspend fun persistSnapshot() {
        val s = _state.value
        val ids = s.wallets.mapTo(HashSet()) { it.id }
        val balances = s.balances.mapNotNull { (id, balance) ->
            if (id !in ids) return@mapNotNull null
            balance.amount?.let { id to BalanceEntry(it, balance.updatedAt ?: System.currentTimeMillis()) }
        }.toMap()
        val target = activeSnapshotStore
        // L'écriture (cours inclus) est trop grosse pour le fil principal.
        withContext(Dispatchers.IO) {
            target.save(
                BalanceSnapshot(
                    balances = balances,
                    markets = s.markets,
                    rates = s.rates,
                    quotesUpdatedAt = s.quotesUpdatedAt,
                ),
                keepBalances = ids,
            )
        }
    }

    companion object {
        /** Cours revalidés à ce rythme tant que l'application est visible. */
        const val QUOTES_TTL = 10 * 60_000L
        private const val WALLET_TTL = 24 * 3_600_000L
    }
}
