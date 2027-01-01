// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File

@Serializable
data class BalanceEntry(val amount: Double, val updatedAt: Long)

/** Dernier état connu, conservé sur disque pour l'affichage hors ligne et la synchro en arrière-plan. */
@Serializable
data class BalanceSnapshot(
    val balances: Map<String, BalanceEntry> = emptyMap(),
    /** Derniers cours connus, pour afficher un total hors ligne. */
    val markets: Map<String, Market> = emptyMap(),
    val rates: Rates = Rates(emptyMap()),
    val quotesUpdatedAt: Long? = null,
)

class SnapshotStore(private val file: File, private val crypto: FileCrypto) {
    constructor(context: Context, fileName: String = "snapshot.json") :
        this(File(context.filesDir, fileName), KeystoreFileCrypto)

    private val json = Json { ignoreUnknownKeys = true }

    fun load(): BalanceSnapshot = synchronized(LOCK) {
        val raw = readRaw()
        val snapshot = parse(raw)
        // Migration d'un fichier des versions ≤ 1.17 (clair sur le disque).
        if (raw != null && !crypto.isEncrypted(raw)) {
            runCatching { write(crypto.encrypt(json.encodeToString(snapshot))) }
        }
        snapshot
    }

    /** Fusionne avec l'état du disque : l'interface et le worker écrivent tous les deux. */
    fun save(snapshot: BalanceSnapshot, keepBalances: Set<String>? = null): Boolean =
        synchronized(LOCK) {
            runCatching {
                val merged = merge(parse(readRaw()), snapshot)
                val pruned = if (keepBalances == null) merged
                else merged.copy(balances = merged.balances.filterKeys { it in keepBalances })
                write(crypto.encrypt(json.encodeToString(pruned)))
                true
            }.getOrDefault(false)
        }

    private fun readRaw(): String? = runCatching { file.readText() }.getOrNull()

    private fun parse(raw: String?): BalanceSnapshot = raw?.let {
        runCatching {
            val text = if (crypto.isEncrypted(it)) crypto.decrypt(it) else it
            json.decodeFromString<BalanceSnapshot>(text)
        }.getOrDefault(BalanceSnapshot())
    } ?: BalanceSnapshot()

    private fun write(text: String) {
        file.writeText(text)
    }

    private fun merge(old: BalanceSnapshot, new: BalanceSnapshot): BalanceSnapshot {
        val balances = HashMap(old.balances)
        new.balances.forEach { (id, entry) ->
            val current = balances[id]
            if (current == null || entry.updatedAt >= current.updatedAt) balances[id] = entry
        }
        val newer = if ((new.quotesUpdatedAt ?: 0) >= (old.quotesUpdatedAt ?: 0)) new else old
        val older = if (newer === new) old else new
        return BalanceSnapshot(
            balances = balances,
            markets = newer.markets.ifEmpty { older.markets },
            rates = if (newer.rates.byCurrency.isEmpty()) older.rates else newer.rates,
            quotesUpdatedAt = newer.quotesUpdatedAt ?: older.quotesUpdatedAt,
        )
    }

    private companion object {
        val LOCK = Any()
    }
}

/** Décodage d'un QR code ou d'un fichier d'import. */
object WalletCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeBackup(payload: BackupPayload): String = json.encodeToString(payload)

    /** Accepte le bundle, un ancien export (liste) ou un QR (objet unique). */
    fun decodeBackup(text: String): BackupPayload? {
        val element = runCatching { json.parseToJsonElement(text.trim()) }.getOrNull() ?: return null
        return when (element) {
            is JsonArray -> {
                val rejected = mutableListOf<String>()
                BackupPayload(wallets = decodeWallets(element, rejected), rejected = rejected)
            }

            is JsonObject -> if (element.containsKey("wallets") ||
                element.containsKey("markets") || element.containsKey("settings")
            ) {
                decodeBundle(element)
            } else {
                runCatching { json.decodeFromJsonElement<WalletPayload>(element) }
                    .getOrNull()?.let { BackupPayload(wallets = listOf(it)) }
            }

            else -> null
        }
    }

    private fun decodeBundle(element: JsonObject): BackupPayload {
        val rejected = mutableListOf<String>()
        val wallets = when (val raw = element["wallets"]) {
            null -> emptyList()
            is JsonArray -> decodeWallets(raw, rejected)
            else -> {
                rejected += "Liste de portefeuilles illisible"
                emptyList()
            }
        }
        val markets = element["markets"]?.let { raw ->
            runCatching { json.decodeFromJsonElement<List<String>>(raw) }.getOrNull()
                ?: run {
                    rejected += "Marchés ignorés : format non reconnu"
                    null
                }
        }
        val settings = element["settings"]?.let { raw ->
            runCatching { json.decodeFromJsonElement<SettingsPayload>(raw) }.getOrNull()
                ?: run {
                    rejected += "Réglages ignorés : format non reconnu"
                    null
                }
        }
        return BackupPayload(wallets, markets, settings, rejected)
    }

    private fun decodeWallets(array: JsonArray, rejected: MutableList<String>): List<WalletPayload> {
        val wallets = ArrayList<WalletPayload>(array.size)
        array.forEachIndexed { index, item ->
            val payload = runCatching { json.decodeFromJsonElement<WalletPayload>(item) }.getOrNull()
            if (payload == null) rejected += "Portefeuille illisible (entrée ${index + 1})"
            else wallets += payload
        }
        return wallets
    }

    /** Accepte un export fichier (liste) ou un QR code (objet unique). */
    fun decodeAll(text: String): List<WalletPayload> {
        val trimmed = text.trim()
        return runCatching { json.decodeFromString<List<WalletPayload>>(trimmed) }.getOrNull()
            ?: listOf(json.decodeFromString<WalletPayload>(trimmed))
    }

    fun decode(text: String): WalletPayload? =
        runCatching { decodeAll(text) }.getOrNull()?.firstOrNull()
}
