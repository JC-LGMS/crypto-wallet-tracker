// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Chiffrement des fichiers de stockage : AES-GCM, clé non exportable du Keystore Android. */
interface FileCrypto {
    fun encrypt(plain: String): String

    /** @throws Exception si le contenu est altéré ou si la clé de cet appareil manque. */
    fun decrypt(stored: String): String

    fun isEncrypted(stored: String): Boolean
}

/** Format commun aux fichiers du Keystore et aux tests : `CWTK1:` + base64(IV + chiffré). */
object StoreCipher {
    private const val PREFIX = "CWTK1:"
    private const val IV_BYTES = 12

    fun isEncrypted(stored: String): Boolean = stored.trimStart().startsWith(PREFIX)

    fun encrypt(plain: String, key: SecretKey): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Le Keystore Android refuse un IV fourni en chiffrement : il doit le générer lui-même.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == IV_BYTES) { "IV GCM inattendu" }
        val body = iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(body)
    }

    fun decrypt(stored: String, key: SecretKey): String {
        val body = Base64.getDecoder().decode(stored.trim().removePrefix(PREFIX))
        require(body.size > IV_BYTES) { "fichier chiffré illisible" }
        val iv = body.copyOfRange(0, IV_BYTES)
        val data = body.copyOfRange(IV_BYTES, body.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }
}

/** Clé du Keystore de l'application, partagée par tous les fichiers et le worker de fond. */
object KeystoreFileCrypto : FileCrypto {
    private const val ALIAS = "cwt-store"
    private const val PROVIDER = "AndroidKeyStore"
    private val lock = Any()
    private var cached: SecretKey? = null

    override fun isEncrypted(stored: String): Boolean = StoreCipher.isEncrypted(stored)

    override fun encrypt(plain: String): String =
        StoreCipher.encrypt(plain, key(create = true) ?: error("Keystore indisponible"))

    override fun decrypt(stored: String): String =
        StoreCipher.decrypt(stored, key(create = false) ?: error("clé de chiffrement absente"))

    /**
     * La clé n'existe qu'après le premier enregistrement. En lecture, ne pas en créer une
     * nouvelle : elle ne pourrait pas déchiffrer le fichier existant.
     */
    private fun key(create: Boolean): SecretKey? = synchronized(lock) {
        cached?.let { return it }
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val key = (keyStore.getKey(ALIAS, null) as? SecretKey) ?: if (create) generate() else null
        cached = key
        key
    }

    private fun generate(): SecretKey = KeyGenerator.getInstance(
        KeyProperties.KEY_ALGORITHM_AES,
        PROVIDER,
    ).apply {
        init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()
}

/** Pour les tests JVM uniquement : le Keystore Android n'y existe pas. */
object PlainFileCrypto : FileCrypto {
    override fun encrypt(plain: String): String = plain

    override fun decrypt(stored: String): String = stored

    /** Le texte est déjà « stocké » : les magasins ne tentent pas de le réécrire. */
    override fun isEncrypted(stored: String): Boolean = true
}
