// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class LockType(val label: String) {
    NONE("Aucun"),
    PIN("PIN"),
    PATTERN("Schéma"),
}

@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val currency: Currency = Currency.EUR,
    val priceSource: PriceSource = PriceSource.COINGECKO,
    /** Cryptos affichées sur l'accueil (avec leur mini-courbe 7 j), dans l'ordre choisi. */
    val homeCharts: List<String> = emptyList(),
    /** Liste de marchés propre au mode leurre ; null = jamais modifiée. */
    val bisHomeCharts: List<String>? = null,
    /** Période de graphique mémorisée par crypto (nom de ChartRange). */
    val chartRanges: Map<String, String> = emptyMap(),
    /** Synchro de fond toutes les N heures (0 = désactivée). */
    val backgroundSyncHours: Int = 0,
    val notifyBalanceChange: Boolean = false,
    /** Code propre à l'application (PIN ou schéma), stocké salé et haché. */
    val lockType: LockType = LockType.NONE,
    val lockSalt: String = "",
    val lockCodeHash: String = "",
    val etherscanKey: String = "",
    val beaconchainKey: String = "",
    val blockscoutKey: String = "",
    val hideBalances: Boolean = false,
    /** Code saisi au verrouillage pour ouvrir le jeu de portefeuilles de leurre. */
    val bisCodeSalt: String = "",
    val bisCodeHash: String = "",
) {
    val lockEnabled: Boolean get() = lockType != LockType.NONE && lockCodeHash.isNotBlank()
    val bisEnabled: Boolean get() = bisCodeHash.isNotBlank()
}

class SettingsStore(context: Context, private val crypto: FileCrypto = KeystoreFileCrypto) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Vrai si un fichier de réglages existait mais qu'aucune copie n'était lisible. */
    var loadError: Boolean = false
        private set

    fun load(): Settings {
        val current = prefs.getString(KEY, null)
        val backup = prefs.getString(KEY_BACKUP, null)
        val decoded = decodeStored(current) ?: decodeStored(backup)
        // Un fichier existait mais aucune copie n'est lisible : ne pas faire comme s'il
        // n'y avait jamais eu de verrou.
        loadError = decoded == null && (current != null || backup != null)
        if (decoded != null) runCatching { migratePlaintext(current, backup) }
        return decoded ?: Settings()
    }

    /** Vrai pendant une session « leurre » : le worker de fond ne doit rien notifier de visible. */
    fun bisSession(): Boolean = prefs.getBoolean(KEY_BIS_SESSION, false)

    fun setBisSession(active: Boolean) {
        prefs.edit().putBoolean(KEY_BIS_SESSION, active).apply()
    }

    fun save(settings: Settings): Boolean = runCatching {
        val previous = prefs.getString(KEY, null)
        val editor = prefs.edit()
        if (previous != null) editor.putString(KEY_BACKUP, encryptStored(previous))
        editor.putString(KEY, encryptStored(json.encodeToString(settings))).apply()
        true
    }.getOrDefault(false)

    private fun decodeStored(stored: String?): Settings? = stored?.let {
        runCatching {
            val plain = if (crypto.isEncrypted(it)) crypto.decrypt(it) else it
            json.decodeFromString<Settings>(plain)
        }.getOrNull()
    }

    private fun encryptStored(stored: String): String =
        if (crypto.isEncrypted(stored)) stored else crypto.encrypt(stored)

    /** Migration d'un fichier de réglages en clair (≤ 1.17). */
    private fun migratePlaintext(current: String?, backup: String?) {
        if ((current != null && !crypto.isEncrypted(current)) ||
            (backup != null && !crypto.isEncrypted(backup))
        ) {
            prefs.edit().apply {
                if (current != null) putString(KEY, encryptStored(current))
                if (backup != null) putString(KEY_BACKUP, encryptStored(backup))
            }.apply()
        }
    }

    private companion object {
        const val KEY = "settings"
        const val KEY_BACKUP = "settings.backup"
        const val KEY_BIS_SESSION = "bis.session"
    }
}
