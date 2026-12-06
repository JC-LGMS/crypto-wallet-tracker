// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import com.jclg.cryptowallettracker.ui.UnlockResult
import com.jclg.cryptowallettracker.ui.addressKey
import com.jclg.cryptowallettracker.ui.resolveUnlock
import com.jclg.cryptowallettracker.ui.validateImport
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

/** Formats critiques : export chiffré, verrou, import des anciennes sauvegardes, adresses. */
class FormatsTest {

    @Test
    fun encryptedExportRoundTrips() {
        val plain = """[{"c":"bitcoin","a":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}]"""
        val encrypted = ExportCodec.encrypt(plain, "1234")
        assertTrue(ExportCodec.isEncrypted(encrypted))
        assertEquals(plain, ExportCodec.decrypt(encrypted, "1234"))
    }

    @Test
    fun wrongCodeIsRejected() {
        val encrypted = ExportCodec.encrypt("[]", "1234")
        assertThrows(IllegalArgumentException::class.java) {
            ExportCodec.decrypt(encrypted, "4321")
        }
    }

    @Test
    fun lockCodeVerifiesOnlyTheRightPin() {
        val (salt, hash) = LockCode.hash("4821")
        assertTrue(LockCode.verify("4821", salt, hash))
        assertFalse(LockCode.verify("4822", salt, hash))
    }

    @Test
    fun legacyCoinNamesStillImport() {
        assertEquals("ethereum", WalletPayload(c = "ETHEREUM", a = "0x1").toWallet()?.coinId)
        assertEquals("monero", WalletPayload(c = "MONERO", a = "4abc").toWallet()?.coinId)
        assertNull(WalletPayload(c = "inconnu", a = "x").toWallet())
    }

    @Test
    fun bisCodeIsRecognisedSeparatelyFromTheRealCode() {
        val (salt, hash) = LockCode.hash("1234")
        val (bisSalt, bisHash) = LockCode.hash("5678")
        val settings = Settings(
            lockType = LockType.PIN,
            lockSalt = salt,
            lockCodeHash = hash,
            bisCodeSalt = bisSalt,
            bisCodeHash = bisHash,
        )
        assertEquals(UnlockResult.REAL, resolveUnlock("1234", settings))
        assertEquals(UnlockResult.BIS, resolveUnlock("5678", settings))
        assertEquals(UnlockResult.WRONG, resolveUnlock("0000", settings))
    }

    @Test
    fun bisWalletsUseRealAddressesForTheirCoin() {
        assertEquals(4, Bis.wallets.size)
        Bis.wallets.forEach { wallet ->
            val coin = wallet.coin ?: error("crypto inconnue : ${wallet.coinId}")
            assertTrue("${coin.symbol} ${wallet.address}", coin.matchesAddress(wallet.address))
        }
        assertTrue(Bis.wallets.none(Bis::isLegacy))
        assertTrue(Bis.isLegacy(Bis.wallets.first().copy(address = "bc1q" + "0".repeat(38))))
    }

    @Test
    fun unreadableWalletFileIsSetAsideAndReported() {
        val dir = Files.createTempDirectory("cwt-bad").toFile()
        val store = WalletStore(File(dir, "wallets.json"))
        File(dir, "wallets.json").writeText("{ pas du json")

        assertTrue(store.load().isEmpty())
        assertEquals("wallets.json.bad", store.badCopy)
        assertTrue(File(dir, "wallets.json.bad").exists())

        // Le fichier n'existe plus : plus rien à signaler, et aucune donnée n'est inventée.
        assertTrue(store.load().isEmpty())
        assertNull(store.badCopy)
    }

    @Test
    fun bisFilesNeverTouchTheRealOnes() {
        val dir = Files.createTempDirectory("cwt").toFile()

        val realWallets = WalletStore(File(dir, "wallets.json"))
        val bisWallets = WalletStore(File(dir, "bis-wallets.json"))
        realWallets.save(listOf(Wallet(coinId = "bitcoin", address = "bc1qvrai")))
        bisWallets.save(Bis.wallets)
        bisWallets.save(emptyList())
        assertEquals(1, realWallets.load().size)

        val realSnapshot = SnapshotStore(File(dir, "snapshot.json"))
        val bisSnapshot = SnapshotStore(File(dir, "bis-snapshot.json"))
        realSnapshot.save(BalanceSnapshot(balances = mapOf("w" to BalanceEntry(1.0, 1))))
        bisSnapshot.save(BalanceSnapshot())
        assertEquals(1, realSnapshot.load().balances.size)
    }

    @Test
    fun weiConvertsToUnits() {
        assertEquals(1.0, BigInteger.TEN.pow(18).units(18), 0.0)
        assertEquals(1.5, BigInteger.valueOf(1_500_000_000).units(9), 0.0)
    }

    @Test
    fun addressesFollowTheCoinPattern() {
        val btc = Coins.byId("bitcoin")!!
        assertTrue(btc.matchesAddress("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"))
        assertFalse(btc.matchesAddress("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"))
    }

    @Test
    fun snapshotMergeKeepsTheNewestBalanceAndQuotes() {
        val dir = Files.createTempDirectory("cwt-merge").toFile()
        val store = SnapshotStore(File(dir, "snapshot.json"))
        store.save(
            BalanceSnapshot(
                balances = mapOf("w" to BalanceEntry(2.0, 2_000)),
                markets = mapOf("bitcoin" to Market(priceUsd = 10.0)),
                quotesUpdatedAt = 2_000,
            ),
        )
        // L'interface écrit un état plus ancien et sans cours : rien de récent ne doit être perdu.
        store.save(
            BalanceSnapshot(
                balances = mapOf("w" to BalanceEntry(1.0, 1_000)),
                rates = Rates(mapOf(Currency.USD to 1.0)),
            ),
        )
        val merged = store.load()
        assertEquals(2.0, merged.balances.getValue("w").amount, 0.0)
        assertEquals(2_000L, merged.quotesUpdatedAt)
        assertEquals(10.0, merged.markets.getValue("bitcoin").priceUsd!!, 0.0)
        assertEquals(1.0, merged.rates.rate(Currency.USD)!!, 0.0)
    }

    @Test
    fun evmAddressesDeduplicateAcrossCaseButBase58DoesNot() {
        val evm = Wallet(coinId = "ethereum", address = "0xAbCdEf0123456789aBcDeF0123456789AbCdEf01")
        assertEquals(addressKey(evm), addressKey(evm.copy(address = evm.address.lowercase())))
        val solana = Wallet(coinId = "solana", address = "AbCdEf0123456789")
        assertNotEquals(addressKey(solana), addressKey(solana.copy(address = "abcdef0123456789")))
    }

    @Test
    fun lockAttemptsSlowDownAfterFiveFailures() {
        assertEquals(0L, LockAttempts.delayAfter(5))
        assertEquals(30_000L, LockAttempts.delayAfter(6))
        assertEquals(60_000L, LockAttempts.delayAfter(7))
        assertEquals(15 * 60_000L, LockAttempts.delayAfter(20))
    }

    @Test
    fun missingRateIsNotConvertedToOne() {
        assertNull(Rates(mapOf(Currency.EUR to 0.9)).rate(Currency.GBP))
    }

    @Test
    fun ratesUseTheQuotedBtcAndEthWhenTheyAreNotTracked() {
        val rates = Markets.buildRates(
            markets = mapOf("solana" to Market(priceUsd = 64.0)),
            fiat = mapOf(Currency.EUR to 0.9),
            btcUsd = 55_000.0,
            ethUsd = 1_500.0,
        )
        assertEquals(1.0 / 55_000.0, rates.rate(Currency.BTC)!!, 1e-12)
        assertEquals(1.0 / 1_500.0, rates.rate(Currency.ETH)!!, 1e-12)
        assertEquals(0.9, rates.rate(Currency.EUR)!!, 0.0)
        assertNull(rates.rate(Currency.GBP))
    }

    @Test
    fun bisListIsSeededOnlyWhenTheFileDoesNotExist() {
        assertEquals(4, Bis.walletsFor(emptyList(), fileExists = false).size)
        assertTrue(Bis.walletsFor(emptyList(), fileExists = true).isEmpty())
        val custom = Bis.wallets.take(2)
        assertEquals(custom, Bis.walletsFor(custom, fileExists = true))
        val legacy = Bis.wallets.first().copy(address = "bc1q" + "0".repeat(38))
        assertEquals(4, Bis.walletsFor(listOf(legacy), fileExists = true).size)
    }

    @Test
    fun oneBadWalletEntryIsSetAsideAndReported() {
        val dir = Files.createTempDirectory("cwt-partial").toFile()
        val store = WalletStore(File(dir, "wallets.json"))
        File(dir, "wallets.json").writeText(
            """[{"coinId":"bitcoin","address":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"},""" +
                """{"coinId":42}]""",
        )

        val wallets = store.load()
        assertEquals(1, wallets.size)
        assertEquals("wallets.json.bad", store.badCopy)
        assertTrue(File(dir, "wallets.json.bad").exists())
    }

    @Test
    fun importReportsDuplicatesAndInvalidAddresses() {
        val existing = Wallet(
            coinId = "bitcoin",
            address = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
        )
        val (added, rejected) = validateImport(
            listOf(
                WalletPayload(c = "bitcoin", a = existing.address),
                WalletPayload(c = "bitcoin", a = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"),
                WalletPayload(c = "bitcoin", a = "pas une adresse"),
                WalletPayload(c = "inconnu", a = "x"),
            ),
            listOf(existing),
        )
        assertEquals(1, added.size)
        assertEquals(3, rejected.size)
    }

    @Test
    fun dustIsNotRoundedToZero() {
        assertEquals("0", 0.0.coinAmount())
        assertEquals("0,00000001", 0.00000001.coinAmount())
        assertTrue(1e-9.coinAmount().contains("E"))
    }
}
