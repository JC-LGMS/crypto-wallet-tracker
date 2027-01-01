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
import com.jclg.cryptowallettracker.ui.codeClashesWithBis
import com.jclg.cryptowallettracker.ui.forceTooSoon
import com.jclg.cryptowallettracker.ui.mergeSettings
import com.jclg.cryptowallettracker.ui.resolveUnlock
import com.jclg.cryptowallettracker.ui.validateImport
import java.io.File
import java.lang.reflect.Modifier
import java.math.BigInteger
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec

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
        val store = WalletStore(File(dir, "wallets.json"), PlainFileCrypto)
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

        val realWallets = WalletStore(File(dir, "wallets.json"), PlainFileCrypto)
        val bisWallets = WalletStore(File(dir, "bis-wallets.json"), PlainFileCrypto)
        realWallets.save(
            listOf(Wallet(coinId = "bitcoin", address = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")),
        )
        bisWallets.save(Bis.wallets)
        bisWallets.save(emptyList())
        assertEquals(1, realWallets.load().size)

        val realSnapshot = SnapshotStore(File(dir, "snapshot.json"), PlainFileCrypto)
        val bisSnapshot = SnapshotStore(File(dir, "bis-snapshot.json"), PlainFileCrypto)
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
        val store = SnapshotStore(File(dir, "snapshot.json"), PlainFileCrypto)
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
        val store = WalletStore(File(dir, "wallets.json"), PlainFileCrypto)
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

    @Test
    fun storeCipherRoundTripsAndRejectsAnotherKey() {
        val key = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val other = SecretKeySpec(ByteArray(32) { 8 }, "AES")
        val encrypted = StoreCipher.encrypt("""{"a":1}""", key)
        assertTrue(StoreCipher.isEncrypted(encrypted))
        assertEquals("""{"a":1}""", StoreCipher.decrypt(encrypted, key))
        assertThrows(Exception::class.java) { StoreCipher.decrypt(encrypted, other) }
    }

    @Test
    fun unreadableFileIsSetAsideBeforeAnySave() {
        val dir = Files.createTempDirectory("cwt-unreadable").toFile()
        val file = File(dir, "wallets.json")
        assertTrue(file.mkdir())
        val store = WalletStore(file, PlainFileCrypto)

        assertTrue(store.load().isEmpty())
        assertEquals("wallets.json.bad", store.badCopy)
        assertTrue(File(dir, "wallets.json.bad").exists())
    }

    @Test
    fun walletWithUnknownCoinIsSetAside() {
        val dir = Files.createTempDirectory("cwt-unknown").toFile()
        val store = WalletStore(File(dir, "wallets.json"), PlainFileCrypto)
        File(dir, "wallets.json").writeText(
            """[{"coinId":"bitcoin","address":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"},""" +
                """{"coinId":"inconnu","address":"x"}]""",
        )

        assertEquals(1, store.load().size)
        assertEquals("wallets.json.bad", store.badCopy)
    }

    @Test
    fun importRequiresAMoneroViewKey() {
        val address =
            "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A"
        val key = "0123456789abcdef".repeat(4)
        val (added, rejected) = validateImport(
            listOf(
                WalletPayload(c = "monero", a = address, v = ""),
                WalletPayload(c = "monero", a = address, v = key),
            ),
            emptyList(),
        )
        assertEquals(1, added.size)
        assertEquals(1, rejected.size)
    }

    @Test
    fun theRealCodeMayNotReuseTheBisCode() {
        val (salt, hash) = LockCode.hash("5678")
        val settings = Settings(bisCodeSalt = salt, bisCodeHash = hash)
        assertTrue(codeClashesWithBis("5678", settings))
        assertFalse(codeClashesWithBis("0000", settings))
        assertFalse(codeClashesWithBis("5678", settings.copy(bisCodeSalt = "", bisCodeHash = "")))
    }

    @Test
    fun forcedQuoteRefreshIsThrottledForOneMinute() {
        assertTrue(forceTooSoon(1_059_999, 1_000_000))
        assertFalse(forceTooSoon(1_060_000, 1_000_000))
        assertFalse(forceTooSoon(1_000_000, null))
        assertTrue(forceTooSoon(1_059_999, null, 1_000_000))
        assertFalse(forceTooSoon(1_060_000, null, 1_000_000))
        assertFalse(forceTooSoon(1_060_000, 1_000_000, 500_000))
    }

    @Test
    fun savingWithWalletIdsDropsBalancesOfRemovedWallets() {
        val dir = Files.createTempDirectory("cwt-prune").toFile()
        val store = SnapshotStore(File(dir, "snapshot.json"), PlainFileCrypto)
        store.save(
            BalanceSnapshot(
                balances = mapOf("a" to BalanceEntry(1.0, 1), "b" to BalanceEntry(2.0, 2)),
            ),
        )
        store.save(BalanceSnapshot(), keepBalances = setOf("a"))
        assertEquals(setOf("a"), store.load().balances.keys)
    }

    @Test
    fun backupRoundTripsWalletsMarketsAndSettings() {
        val backup = BackupPayload(
            wallets = listOf(
                WalletPayload(c = "bitcoin", a = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"),
            ),
            markets = listOf("bitcoin", "ethereum"),
            settings = SettingsPayload(
                theme = ThemeMode.DARK,
                currency = Currency.USD,
                priceSource = PriceSource.BINANCE,
                chartRanges = mapOf("bitcoin" to "Y1"),
                backgroundSyncHours = 6,
                notifyBalanceChange = true,
                hideBalances = true,
                etherscanKey = "ek",
                beaconchainKey = "bk",
                blockscoutKey = "sk",
            ),
        )
        val text = WalletCodec.encodeBackup(backup)
        val decoded = WalletCodec.decodeBackup(text)!!
        assertEquals(1, decoded.wallets.size)
        assertEquals(listOf("bitcoin", "ethereum"), decoded.markets)
        assertEquals(ThemeMode.DARK, decoded.settings!!.theme)
        assertEquals(Currency.USD, decoded.settings!!.currency)
        assertEquals(PriceSource.BINANCE, decoded.settings!!.priceSource)
        assertEquals(6, decoded.settings!!.backgroundSyncHours)
        assertEquals("ek", decoded.settings!!.etherscanKey)
        assertEquals("sk", decoded.settings!!.blockscoutKey)
        assertFalse(text.contains("lockCodeHash"))
        assertFalse(text.contains("bisCode"))
    }

    @Test
    fun oldWalletOnlyFilesStillDecode() {
        val list = WalletCodec.decodeBackup(
            """[{"c":"bitcoin","a":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}]""",
        )!!
        assertNull(list.markets)
        assertNull(list.settings)
        assertEquals(1, list.wallets.size)

        val single = WalletCodec.decodeBackup(
            """{"c":"bitcoin","a":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}""",
        )!!
        assertEquals(1, single.wallets.size)
    }

    @Test
    fun importedSettingsKeepTheLockAndBis() {
        val current = Settings(
            homeCharts = listOf("bitcoin"),
            lockType = LockType.PIN,
            lockSalt = "salt",
            lockCodeHash = "hash",
            bisCodeSalt = "bisSalt",
            bisCodeHash = "bisHash",
            bisHomeCharts = listOf("solana"),
        )
        val payload = SettingsPayload(theme = ThemeMode.DARK, currency = Currency.USD, etherscanKey = "key")
        val merged = mergeSettings(current, payload, listOf("ethereum"))

        assertEquals("hash", merged.lockCodeHash)
        assertEquals("bisHash", merged.bisCodeHash)
        assertEquals(listOf("solana"), merged.bisHomeCharts)
        assertEquals(listOf("ethereum"), merged.homeCharts)
        assertEquals(ThemeMode.DARK, merged.theme)
        assertEquals(Currency.USD, merged.currency)
        assertEquals("key", merged.etherscanKey)
        assertTrue(mergeSettings(current, null, emptyList()).homeCharts.isEmpty())
    }

    @Test
    fun walletStoreEncryptsAndMigratesPlaintext() {
        val dir = Files.createTempDirectory("cwt-cipher").toFile()
        val crypto = CipherFileCrypto()
        val wallet = Wallet(
            id = "w1",
            coinId = "bitcoin",
            address = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
        )
        val store = WalletStore(File(dir, "wallets.json"), crypto)
        assertTrue(store.save(listOf(wallet)))
        assertTrue(StoreCipher.isEncrypted(File(dir, "wallets.json").readText()))
        assertEquals(listOf(wallet), store.load())

        val plain = File(dir, "plain-wallets.json")
        plain.writeText("""[{"id":"w1","coinId":"bitcoin","address":"${wallet.address}"}]""")
        assertEquals(listOf(wallet), WalletStore(plain, crypto).load())
        assertTrue(StoreCipher.isEncrypted(plain.readText()))

        val blocked = File(dir, "absent/wallets.json")
        assertFalse(WalletStore(blocked, crypto).save(listOf(wallet)))
    }

    @Test
    fun snapshotStoreEncryptsAndMigratesPlaintext() {
        val dir = Files.createTempDirectory("cwt-snapshot-cipher").toFile()
        val crypto = CipherFileCrypto()
        val file = File(dir, "snapshot.json")
        val store = SnapshotStore(file, crypto)
        assertTrue(store.save(BalanceSnapshot(balances = mapOf("w" to BalanceEntry(1.5, 100)))))
        assertTrue(StoreCipher.isEncrypted(file.readText()))
        assertEquals(1.5, store.load().balances.getValue("w").amount, 0.0)

        val plain = File(dir, "plain-snapshot.json")
        plain.writeText("""{"balances":{"w":{"amount":2.0,"updatedAt":50}}}""")
        val migrating = SnapshotStore(plain, crypto)
        assertEquals(2.0, migrating.load().balances.getValue("w").amount, 0.0)
        assertTrue(StoreCipher.isEncrypted(plain.readText()))

        val blocked = File(dir, "absent/snapshot.json")
        assertFalse(SnapshotStore(blocked, crypto).save(BalanceSnapshot()))
    }

    @Test
    fun invalidStoredAddressIsSetAsideAndBadCopyCanBeRecovered() {
        val dir = Files.createTempDirectory("cwt-addr").toFile()
        val crypto = CipherFileCrypto()
        val valid = """{"id":"ok","coinId":"bitcoin","address":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}"""
        val extra = """{"id":"extra","coinId":"bitcoin","address":"bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"}"""
        val invalid = """{"id":"bad","coinId":"bitcoin","address":"pas une adresse"}"""
        val file = File(dir, "wallets.json")
        file.writeText(crypto.encrypt("[$valid,$invalid]"))
        val store = WalletStore(file, crypto)
        assertEquals(listOf("ok"), store.load().map { it.id })
        assertEquals("wallets.json.bad", store.badCopy)

        val bad = File(dir, "wallets.json.bad")
        val firstBad = bad.readText()
        // Relire le même fichier ne réécrit pas la copie (l'IV AES la rendrait différente).
        store.load()
        assertEquals(firstBad, bad.readText())

        bad.writeText(crypto.encrypt("[$valid,$invalid,$extra]"))
        assertEquals(listOf("ok", "extra"), store.readBadCopy().map { it.id })
    }

    @Test
    fun backupWithoutWalletsStillDecodesMarketsAndSettings() {
        val backup = BackupPayload(
            wallets = emptyList(),
            markets = listOf("bitcoin"),
            settings = SettingsPayload(theme = ThemeMode.DARK),
        )
        val decoded = WalletCodec.decodeBackup(WalletCodec.encodeBackup(backup))!!
        assertTrue(decoded.wallets.isEmpty())
        assertEquals(listOf("bitcoin"), decoded.markets)
        assertEquals(ThemeMode.DARK, decoded.settings!!.theme)

        val noWalletsKey = WalletCodec.decodeBackup(
            """{"markets":["ethereum"],"settings":{"currency":"USD"}}""",
        )!!
        assertTrue(noWalletsKey.wallets.isEmpty())
        assertEquals(listOf("ethereum"), noWalletsKey.markets)
        assertEquals(Currency.USD, noWalletsKey.settings!!.currency)
    }

    @Test
    fun invalidEntriesDoNotBlockTheImport() {
        val valid = """{"c":"bitcoin","a":"bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"}"""
        val bundle = WalletCodec.decodeBackup(
            """{"wallets":[$valid,{"a":"sans crypto"},{"c":"bitcoin","a":42}],""" +
                """"markets":["bitcoin"],"settings":{"theme":"DARK","currency":"INCONNUE"}}""",
        )!!
        assertEquals(1, bundle.wallets.size)
        assertEquals(listOf("bitcoin"), bundle.markets)
        assertNull(bundle.settings)
        assertEquals(3, bundle.rejected.size)

        val legacy = WalletCodec.decodeBackup("""[$valid,{"c":42}]""")!!
        assertEquals(1, legacy.wallets.size)
        assertEquals(1, legacy.rejected.size)
    }

    @Test
    fun viewKeyIsOnlyKeptForMonero() {
        val btc = WalletPayload(
            c = "bitcoin",
            a = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
            v = "secret",
        ).toWallet()!!
        assertEquals("", btc.viewKey)
        val viewKey = "0123456789abcdef".repeat(4)
        val xmr = WalletPayload(
            c = "monero",
            a = "44AFFq5kSiGBoZ4NMDwYtN18obc8AemS33DBLWs3H7otXft3XjrpDtQGv7SqSsaBYBb98uNbr2VBBEt7f2wfn3RVGQBEP3A",
            v = viewKey,
        ).toWallet()!!
        assertEquals(viewKey, xmr.viewKey)
    }

    @Test
    fun settingsPayloadCoversEveryExportableSetting() {
        val fields = fieldNames(Settings::class.java)
        val exportable = fields.filterNot {
            it == "homeCharts" || it.startsWith("lock") || it.startsWith("bis")
        }.toSet()
        assertEquals(exportable, fieldNames(SettingsPayload::class.java))
        assertTrue(exportable.contains("theme"))
    }

    @Test
    fun everyExportableSettingSurvivesBackupAndMerge() {
        val source = Settings(
            theme = ThemeMode.DARK,
            currency = Currency.USD,
            priceSource = PriceSource.BINANCE,
            chartRanges = mapOf("bitcoin" to "Y5"),
            backgroundSyncHours = 24,
            notifyBalanceChange = true,
            hideBalances = true,
            etherscanKey = "ek",
            beaconchainKey = "bk",
            blockscoutKey = "sk",
        )
        val current = Settings(
            homeCharts = listOf("bitcoin"),
            bisHomeCharts = listOf("solana"),
            lockType = LockType.PIN,
            lockSalt = "salt",
            lockCodeHash = "hash",
            bisCodeSalt = "bisSalt",
            bisCodeHash = "bisHash",
        )
        val merged = mergeSettings(current, SettingsPayload.from(source), null)
        val exportable = fieldNames(Settings::class.java).filterNot {
            it == "homeCharts" || it.startsWith("lock") || it.startsWith("bis")
        }
        exportable.forEach { name ->
            val field = Settings::class.java.getDeclaredField(name).apply { isAccessible = true }
            assertEquals(name, field.get(source), field.get(merged))
        }
        assertEquals(current.lockType, merged.lockType)
        assertEquals(current.lockSalt, merged.lockSalt)
        assertEquals(current.lockCodeHash, merged.lockCodeHash)
        assertEquals(current.bisCodeSalt, merged.bisCodeSalt)
        assertEquals(current.bisCodeHash, merged.bisCodeHash)
        assertEquals(current.homeCharts, merged.homeCharts)
        assertEquals(current.bisHomeCharts, merged.bisHomeCharts)
    }

    @Test
    fun explorerBalanceParsesWeiAndReportsErrors() {
        assertEquals(
            1.5,
            Balances.parseExplorerBalance("""{"status":"1","message":"OK","result":"1500000000000000000"}"""),
            0.0,
        )
        assertThrows(IllegalStateException::class.java) {
            Balances.parseExplorerBalance("""{"status":"0","message":"NOTOK","result":"rate limited"}""")
        }
    }

    @Test
    fun explorerUrlUsesBlockscoutWhenAKeyIsSet() {
        val query = "module=account&action=balance&address=0x1&tag=latest"
        val without = Balances.ethereumExplorerUrl("", query)
        assertTrue(without.startsWith("https://api.routescan.io/"))
        assertFalse(without.contains("apikey"))
        val withKey = Balances.ethereumExplorerUrl("secret", query)
        assertTrue(withKey.startsWith("https://api.blockscout.com/v2/api?chain_id=1&"))
        assertTrue(withKey.endsWith("&apikey=secret"))
    }

    @Test
    fun explorerHistorySignsSentAndReceivedTransactions() {
        val address = "0x71ee6a81718fe1240cd24f43752145d4cce44e2c"
        val json = """{"status":"1","message":"OK","result":[""" +
            """{"hash":"0xaaa","from":"$address","to":"0xbbb","value":"1000000000000000000","timeStamp":"1798785203"},""" +
            """{"hash":"0xbbb","from":"0xccc","to":"$address","value":"2500000000000000000","timeStamp":"1798781435"}""" +
            """]}"""
        val page = Balances.parseExplorerTxs(json, address)
        assertEquals(2, page.txs.size)
        assertEquals(-1.0, page.txs[0].amount!!, 0.0)
        assertEquals(2.5, page.txs[1].amount!!, 0.0)
        assertEquals("ETH", page.txs[0].symbol)
        assertEquals(1798785203_000L, page.txs[0].timeMillis)
        assertEquals("https://eth.blockscout.com/tx/0xaaa", page.txs[0].explorerUrl)
        assertFalse(page.hasMore)

        val noTx = Balances.parseExplorerTxs(
            """{"status":"0","message":"NOTOK","result":"No transactions found"}""",
            address,
        )
        assertTrue(noTx.txs.isEmpty())
        assertThrows(IllegalStateException::class.java) {
            Balances.parseExplorerTxs(
                """{"status":"0","message":"NOTOK","result":"rate limited"}""",
                address,
            )
        }

        val many = (1..21).joinToString(",") {
            """{"hash":"0x$it","from":"$address","to":"0xbbb","value":"1","timeStamp":"1"}"""
        }
        val page2 = Balances.parseExplorerTxs("""{"status":"1","result":[$many]}""", address)
        assertEquals(20, page2.txs.size)
        assertTrue(page2.hasMore)
    }

    private fun fieldNames(type: Class<*>): Set<String> =
        type.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .mapTo(mutableSetOf()) { it.name }
}

private class CipherFileCrypto(
    private val key: SecretKeySpec = SecretKeySpec(ByteArray(32) { 7 }, "AES"),
) : FileCrypto {
    override fun encrypt(plain: String): String = StoreCipher.encrypt(plain, key)

    override fun decrypt(stored: String): String = StoreCipher.decrypt(stored, key)

    override fun isEncrypted(stored: String): Boolean = StoreCipher.isEncrypted(stored)
}
