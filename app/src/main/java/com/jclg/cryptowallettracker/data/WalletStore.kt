// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import java.io.File

/** Stockage local chiffré (AES-GCM, clé du Keystore) : un simple JSON, écrit de façon atomique. */
class WalletStore(private val file: File, private val crypto: FileCrypto) {
    constructor(context: Context, fileName: String = "wallets.json") :
        this(File(context.filesDir, fileName), KeystoreFileCrypto)

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Fichier `.bad` créé quand le fichier était illisible : rien n'est affiché, il faut le dire. */
    var badCopy: String? = null
        private set

    fun exists(): Boolean = file.exists()

    fun load(): List<Wallet> {
        badCopy = null
        if (!file.exists()) return emptyList()
        val raw = runCatching { file.readText() }.getOrElse {
            // Fichier présent mais illisible : même traitement qu'un JSON abîmé.
            setAside(null)
            return emptyList()
        }
        val encrypted = crypto.isEncrypted(raw)
        val text = try {
            decrypt(raw)
        } catch (e: Exception) {
            // Clé absente (autre appareil) ou contenu altéré : ne jamais l'écraser.
            setAside(raw)
            return emptyList()
        }
        val elements = runCatching { json.parseToJsonElement(text).jsonArray }.getOrElse {
            // Fichier entièrement illisible : on le garde de côté, on n'écrase rien.
            setAside(raw)
            return emptyList()
        }
        // Une seule entrée abîmée ne doit pas effacer les autres, mais elle ne doit pas
        // disparaître en silence : on garde une copie complète du fichier d'origine.
        val (wallets, dropped) = parse(elements)
        if (dropped) writeBad(text)
        // Migration d'un fichier des versions ≤ 1.17 (clair sur le disque).
        if (!encrypted) save(wallets)
        return wallets
    }

    /** Relit la copie `.bad` et rend les entrées valides qu'elle contient. */
    fun readBadCopy(): List<Wallet> {
        val bad = File(file.parentFile, "${file.name}.bad")
        if (!bad.exists()) return emptyList()
        val raw = runCatching { bad.readText() }.getOrNull() ?: return emptyList()
        val text = runCatching { decrypt(raw) }.getOrNull() ?: return emptyList()
        val elements = runCatching { json.parseToJsonElement(text).jsonArray }.getOrNull()
            ?: return emptyList()
        return parse(elements).first
    }

    private fun parse(elements: List<JsonElement>): Pair<List<Wallet>, Boolean> {
        val wallets = ArrayList<Wallet>(elements.size)
        var dropped = false
        elements.forEach { element ->
            val wallet = runCatching { json.decodeFromJsonElement<Wallet>(element) }.getOrNull()
            val migrated = wallet?.let(::migrate)?.let(::normalized)
            if (migrated == null) dropped = true else wallets.add(migrated)
        }
        return wallets to dropped
    }

    /** Une crypto sans source ou une adresse invalide ne doit jamais être affichée ni appelée. */
    private fun normalized(wallet: Wallet): Wallet? {
        val coin = wallet.coin ?: return null
        val trimmed = if (wallet.address != wallet.address.trim()) {
            wallet.copy(address = wallet.address.trim())
        } else {
            wallet
        }
        return trimmed.takeIf { coin.sources.isNotEmpty() && coin.matchesAddress(it.address) }
    }

    private fun decrypt(raw: String): String =
        if (crypto.isEncrypted(raw)) crypto.decrypt(raw) else raw

    /** Réécrit `.bad` seulement si son contenu a changé (l'IV AES rend les octets différents). */
    private fun writeBad(plain: String) {
        val bad = File(file.parentFile, "${file.name}.bad")
        val rawBad = runCatching { bad.readText() }.getOrNull()
        val existing = rawBad?.let { runCatching { decrypt(it) }.getOrNull() }
        if (rawBad != null && crypto.isEncrypted(rawBad) && existing == plain) {
            badCopy = bad.name
            return
        }
        if (runCatching { bad.writeText(crypto.encrypt(plain)) }.isSuccess) badCopy = bad.name
    }

    /** Met le fichier illisible de côté, chiffré si son contenu était encore en clair. */
    private fun setAside(raw: String?) {
        val bad = File(file.parentFile, "${file.name}.bad")
        if (raw != null && !crypto.isEncrypted(raw)) {
            if (runCatching { bad.writeText(crypto.encrypt(raw)) }.isSuccess) {
                file.delete()
                badCopy = bad.name
            }
        } else if (runCatching { file.renameTo(bad) }.getOrDefault(false)) {
            badCopy = bad.name
        }
    }

    /** Les versions 1.0 stockaient un enum `chain` : on le convertit en identifiant de crypto. */
    private fun migrate(wallet: Wallet): Wallet? {
        if (wallet.coinId.isNotBlank()) return wallet
        val coin = Coins.fromLegacy(wallet.chain) ?: return null
        return wallet.copy(coinId = coin.id, source = coin.sources.firstOrNull())
    }

    fun save(wallets: List<Wallet>): Boolean = runCatching {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(crypto.encrypt(json.encodeToString(wallets)))
        if (tmp.renameTo(file)) return@runCatching true
        file.writeText(tmp.readText())
        tmp.delete()
        true
    }.getOrDefault(false)
}
