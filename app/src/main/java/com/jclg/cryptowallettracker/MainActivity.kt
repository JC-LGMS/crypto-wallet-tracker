// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import com.jclg.cryptowallettracker.data.Coins
import com.jclg.cryptowallettracker.data.Wallet
import com.jclg.cryptowallettracker.ui.AboutScreen
import com.jclg.cryptowallettracker.ui.AppTheme
import com.jclg.cryptowallettracker.ui.AppViewModel
import com.jclg.cryptowallettracker.ui.ChangelogDialog
import com.jclg.cryptowallettracker.ui.CurrencyDialog
import com.jclg.cryptowallettracker.ui.DetailScreen
import com.jclg.cryptowallettracker.ui.DialogTitle
import com.jclg.cryptowallettracker.ui.EditScreen
import com.jclg.cryptowallettracker.ui.HomeScreen
import com.jclg.cryptowallettracker.ui.ImportCodeDialog
import com.jclg.cryptowallettracker.ui.LockScreen
import com.jclg.cryptowallettracker.ui.PriceScreen
import com.jclg.cryptowallettracker.ui.SettingsScreen
import com.jclg.cryptowallettracker.ui.UiState
import com.jclg.cryptowallettracker.ui.UnlockResult
import com.jclg.cryptowallettracker.ui.WalletQrDialog
import com.jclg.cryptowallettracker.ui.resolveUnlock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val vm: AppViewModel by lazy { ViewModelProvider(this)[AppViewModel::class.java] }
    private var pendingExportCode = ""
    /** Vrai si la session affichait le jeu de leurre ; restauré avant le premier rendu. */
    var bisSession = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Masque l'aperçu dans les récents (les captures manuelles restent possibles sur Android 13+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        } else {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        pendingExportCode = savedInstanceState?.getString(KEY_EXPORT_CODE).orEmpty()
        // Le ViewModel est neuf après une mort du processus : on le met sur le leurre
        // avant setContent, sinon les vrais portefeuilles apparaissent une fraction de seconde.
        bisSession = savedInstanceState?.getBoolean(KEY_BIS) == true
        if (bisSession) vm.setBisMode(true)
        setContent {
            val state by vm.state.collectAsState()
            AppTheme(state.settings.theme) {
                App(vm, state)
            }
        }
    }

    /** Le code d'export survit à une rotation ou à une mort du processus pendant le sélecteur. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_EXPORT_CODE, pendingExportCode)
        outState.putBoolean(KEY_BIS, bisSession)
    }

    /** Export JSON : requestCode fixe (les ActivityResultLauncher de Compose provoquaient un crash). */
    fun launchExport(fileName: String, code: String) {
        pendingExportCode = code
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        startActivityForResult(intent, RC_EXPORT)
    }

    fun launchImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        startActivityForResult(intent, RC_IMPORT)
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                RC_NOTIFICATIONS,
            )
        } else {
            vm.setNotifyBalanceChange(true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == RC_EXPORT) pendingExportCode = ""
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            RC_EXPORT -> {
                vm.exportTo(uri, pendingExportCode)
                pendingExportCode = ""
            }
            RC_IMPORT -> vm.importFrom(uri)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RC_NOTIFICATIONS) {
            vm.setNotifyBalanceChange(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        }
    }

    /** Vrai si le téléphone a une empreinte ou un visage enrôlé. */
    fun canUseDeviceLock(): Boolean =
        BiometricManager.from(this).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /** Déverrouillage par empreinte/visage ou code du téléphone, en plus du PIN ou du schéma. */
    fun promptDeviceUnlock(onSuccess: () -> Unit) {
        if (!canUseDeviceLock()) return
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Déverrouiller Crypto Wallet Tracker")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .setNegativeButtonText("Utiliser le code de l'application")
            .build()
        runCatching { prompt.authenticate(info) }
    }

    private companion object {
        const val RC_EXPORT = 1001
        const val RC_IMPORT = 1002
        const val RC_NOTIFICATIONS = 1003
        const val KEY_EXPORT_CODE = "pendingExportCode"
        const val KEY_BIS = "bisSession"
        val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK
    }
}

@Composable
private fun App(vm: AppViewModel, state: UiState) {
    val context = LocalContext.current
    val activity = context as? MainActivity
    val snackbar = remember { SnackbarHostState() }

    var route by rememberSaveable { mutableStateOf("home") }
    var changelogOpen by rememberSaveable { mutableStateOf(false) }
    var currencyOpen by rememberSaveable { mutableStateOf(false) }
    var qrWallet by remember { mutableStateOf<Wallet?>(null) }
    var bis by rememberSaveable { mutableStateOf(activity?.bisSession == true) }

    // Pas de rememberSaveable : après une mort du processus, le code est redemandé.
    var unlocked by remember { mutableStateOf(vm.unlocked) }
    LaunchedEffect(unlocked) { vm.unlocked = unlocked }
    val lockEnabled by rememberUpdatedState(state.settings.lockEnabled)
    var canUseDeviceLock by remember { mutableStateOf(activity?.canUseDeviceLock() == true) }

    // Maintient le ViewModel sur le bon jeu de données, même après restauration du processus.
    LaunchedEffect(bis) {
        vm.setBisMode(bis)
        activity?.bisSession = bis
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var quotesJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    vm.sync(force = false)
                    // Tant que l'app est visible, les cours suivent le graphique (verrouillé : rien à voir).
                    quotesJob?.cancel()
                    quotesJob = scope.launch {
                        while (true) {
                            delay(AppViewModel.QUOTES_TTL / 2)
                            if (unlocked) vm.refreshQuotes()
                        }
                    }
                }
                Lifecycle.Event.ON_RESUME -> canUseDeviceLock = activity?.canUseDeviceLock() == true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    quotesJob?.cancel()
                    quotesJob = null
                    if (lockEnabled) unlocked = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            quotesJob?.cancel()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler(enabled = route != "home") {
        route = when {
            route.startsWith("wallet/") -> "home"
            route.startsWith("edit/") && route != "edit/new" -> "wallet/${route.removePrefix("edit/")}"
            else -> "home"
        }
    }

    if (state.settingsUnreadable) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Réglages illisibles", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Text(
                "Le verrou de l'application ne peut pas être vérifié. " +
                    "Les portefeuilles restent masqués. Fermez l'application.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = { activity?.finish() }) { Text("Fermer l'application") }
        }
        return
    }

    if (state.settings.lockEnabled && !unlocked) {
        LockScreen(
            type = state.settings.lockType,
            verify = { code -> resolveUnlock(code, state.settings) },
            onBiometric = if (canUseDeviceLock) {
                {
                    // L'empreinte ou le visage ouvre uniquement le jeu de portefeuilles de leurre.
                    activity?.promptDeviceUnlock {
                        bis = true
                        vm.setBisMode(true)
                        route = "home"
                        qrWallet = null
                        changelogOpen = false
                        currencyOpen = false
                        unlocked = true
                    }
                }
            } else {
                null
            },
            onUnlocked = { result ->
                val isBis = result == UnlockResult.BIS
                bis = isBis
                vm.setBisMode(isBis)
                if (isBis) {
                    route = "home"
                    qrWallet = null
                    changelogOpen = false
                    currencyOpen = false
                }
                unlocked = true
            },
        )
        return
    }

    Box(Modifier.fillMaxSize()) {
        when {
            route == "home" -> HomeScreen(
                state = state,
                onRefresh = { vm.sync(force = true) },
                onAdd = { route = "edit/new" },
                onOpenWallet = { route = "wallet/$it" },
                onOpenPrice = { route = "price/$it" },
                onOpenSettings = { route = "settings" },
                onExportFile = { code ->
                    val name = "cryptowallet-v${BuildConfig.VERSION_NAME}-" +
                        SimpleDateFormat("yyyyMMdd", Locale.FRANCE).format(Date()) + ".json"
                    activity?.launchExport(name, code)
                },
                onImportFile = { activity?.launchImport() },
                onVersionClick = { if (!bis) changelogOpen = true },
                onPickCurrency = { currencyOpen = true },
                onRefreshLogos = { vm.refreshLogos() },
                onToggleHidden = { vm.setHideBalances(!state.settings.hideBalances) },
                onToggleChart = { vm.toggleHomeChart(it) },
                onMoveChart = { id, delta -> vm.moveChart(id, delta) },
                onMoveWallet = { wallet, delta -> vm.moveWallet(wallet, delta) },
                onDeleteWallet = { wallet -> vm.delete(wallet) },
            )

            route == "settings" -> SettingsScreen(
                state = state,
                bis = bis,
                onBack = { route = "home" },
                onTheme = vm::setTheme,
                onCurrency = vm::setCurrency,
                onPriceSource = vm::setPriceSource,
                onAbout = { route = "about" },
                onVersionClick = { if (!bis) changelogOpen = true },
                onBackgroundSync = vm::setBackgroundSyncHours,
                onNotify = { enabled ->
                    if (enabled) activity?.requestNotificationPermission()
                    else vm.setNotifyBalanceChange(false)
                },
                onLock = { type, code ->
                    if (bis) {
                        vm.setBisCode(code)
                    } else {
                        vm.setLock(type, code)
                        unlocked = true
                    }
                },
                onBisCode = vm::setBisCode,
                onApiKeys = vm::setApiKeys,
            )

            route == "about" -> AboutScreen(onBack = { route = "settings" })

            route.startsWith("wallet/") -> {
                val wallet = state.wallets.firstOrNull { it.id == route.removePrefix("wallet/") }
                val coin = wallet?.coin
                if (wallet == null || coin == null) {
                    route = "home"
                } else {
                    DetailScreen(
                        wallet = wallet,
                        coin = coin,
                        balance = state.balances[wallet.id],
                        fiat = state.balances[wallet.id]?.amount?.let { amount ->
                            state.price(coin.id)?.let { amount * it }
                        },
                        currency = state.settings.currency,
                        image = state.markets[coin.id]?.image,
                        history = state.history[wallet.id],
                        hidden = state.settings.hideBalances,
                        onBack = { route = "home" },
                        onEdit = { route = "edit/${wallet.id}" },
                        onDelete = { vm.delete(wallet); route = "home" },
                        onShowQr = { qrWallet = wallet },
                        onRefresh = { vm.refreshWallet(wallet, force = true) },
                        onLoadHistory = { vm.loadHistory(wallet) },
                        onSourceChange = { source -> vm.setWalletSource(wallet, source) },
                        onPickCurrency = { currencyOpen = true },
                    )
                }
            }

            route.startsWith("edit/") -> {
                val id = route.removePrefix("edit/")
                val initial = state.wallets.firstOrNull { it.id == id }
                EditScreen(
                    initial = initial,
                    catalog = state.catalog,
                    marketImages = state.markets.mapValues { it.value.image },
                    onBack = {
                        route = if (initial == null || id == "new") "home" else "wallet/${initial.id}"
                    },
                    onSave = { wallet ->
                        vm.upsert(wallet)
                        route = "wallet/${wallet.id}"
                    },
                )
            }

            route.startsWith("price/") -> {
                val coinId = route.removePrefix("price/")
                val coin = state.catalog.firstOrNull { it.id == coinId } ?: Coins.byId(coinId)
                if (coin == null) {
                    route = "home"
                } else {
                    // Aligne la valeur affichée sur la courbe que l'on va charger.
                    LaunchedEffect(coin.id) { vm.refreshQuotes(force = true) }
                    PriceScreen(
                        coin = coin,
                        state = state,
                        onBack = { route = "home" },
                        onRange = { vm.setChartRange(coin.id, it) },
                    )
                }
            }
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    qrWallet?.let { wallet ->
        WalletQrDialog(wallet = wallet, onDismiss = { qrWallet = null })
    }

    if (changelogOpen) {
        ChangelogDialog(onDismiss = { changelogOpen = false })
    }

    if (currencyOpen) {
        CurrencyDialog(
            current = state.settings.currency,
            onPick = {
                currencyOpen = false
                vm.setCurrency(it)
            },
            onDismiss = { currencyOpen = false },
        )
    }

    if (state.importLocked) {
        ImportCodeDialog(
            error = state.importError,
            onConfirm = vm::importEncrypted,
            onDismiss = vm::cancelImportCode,
        )
    }

    state.importReport?.let { report ->
        AlertDialog(
            onDismissRequest = vm::clearImportReport,
            title = { DialogTitle("Import terminé", vm::clearImportReport) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "${report.added} portefeuille(s) importé(s).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    report.note?.let { note ->
                        Text(note, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (report.rejected.isNotEmpty()) {
                        Text(
                            "${report.rejected.size} écarté(s) :",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        report.rejected.forEach { reason ->
                            Text("• $reason", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (state.storageError != null) {
        AlertDialog(
            onDismissRequest = vm::clearStorageError,
            title = { DialogTitle("Portefeuilles illisibles", vm::clearStorageError) },
            text = { Text(state.storageError) },
            confirmButton = {
                Button(onClick = vm::restoreBadCopy) { Text("Restaurer la copie") }
            },
        )
    }

    if (state.syncErrors.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = vm::clearSyncErrors,
            title = { DialogTitle("Synchronisation incomplète", vm::clearSyncErrors) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Les données précédentes sont conservées.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.syncErrors.forEach { failure ->
                        Text("• $failure", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {},
        )
    }
}
