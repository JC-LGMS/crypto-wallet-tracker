// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class KeystoreFileCryptoTest {

    @Test
    fun encryptsAndDecryptsWithTheDeviceKey() {
        val plain = """[{"coinId":"bitcoin","address":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}]"""
        val first = KeystoreFileCrypto.encrypt(plain)
        val second = KeystoreFileCrypto.encrypt(plain)
        assertTrue(StoreCipher.isEncrypted(first))
        assertNotEquals(first, second)
        assertEquals(plain, KeystoreFileCrypto.decrypt(first))
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val garbage = "CWTK1:" + Base64.getEncoder().encodeToString(ByteArray(40) { 1 })
        assertThrows(Exception::class.java) { KeystoreFileCrypto.decrypt(garbage) }
    }
}
