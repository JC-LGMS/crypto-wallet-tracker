# AGENTS.md

Application Android (Kotlin + Jetpack Compose) de suivi multi-portefeuilles crypto : soldes en euros
ou autre devise, historique, cours et graphiques. UI entièrement en français.

## Commandes

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"   # JDK 25, testé
.\gradlew.bat assembleDebug        # APK : app/build/outputs/apk/debug/app-debug.apk
.\gradlew.bat assembleRelease      # APK release signé : app/build/outputs/apk/release/CryptoWalletTracker-v<version>-release.apk
```

L'APK de release porte toujours son nom complet, même avec un simple `assembleRelease` :
`app/build/outputs/apk/release/CryptoWalletTracker-v<version>-release.apk`.

La release est signée avec `keystore/cryptowallettracker.jks` (identifiants dans
`keystore.properties`, tous deux ignorés par git) et optimisée par R8. Garder la même clé pour les
mises à jour. Les règles R8 indispensables à kotlinx.serialization **et à WorkManager/Room** sont dans
`app/proguard-rules.pro` : sans elles l'app plante au démarrage
(`Failed to create an instance of class androidx.work.impl.WorkDatabase`).

JDK 17+ suffit. `.\gradlew.bat test` lance les 40 tests unitaires (export chiffré
(portefeuilles, marchés, réglages), verrou, import tolérant, adresses, chiffrement, stockage, taux,
fusion du snapshot, couverture des réglages, liste du leurre). Pas de lint. Un test instrumenté du
Keystore (`app/src/androidTest`) se compile avec `.\gradlew.bat assembleDebugAndroidTest` mais ne
tourne pas en CI. La CI (`.github/workflows/ci.yml`) exécute `testDebugUnitTest` et
`assembleRelease` (R8) sur chaque push et PR.
Vérification = build + installation sur l'émulateur
(`%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`), puis
`adb install -r ...`, `adb shell am force-stop com.jclg.cryptowallettracker`.

Chaîne d'outils : Gradle 9.9.1, AGP 9.5.1, Kotlin 2.2.10 **built-in AGP**, compileSdk/targetSdk 37,
minSdk 26, build-tools 36.0.0, Compose BOM 2026.09.00.

- AGP 9 compile Kotlin tout seul : **ne pas réappliquer `org.jetbrains.kotlin.android`**.
  Seuls `plugin.compose` et `plugin.serialization` sont déclarés, à la version du KGP d'AGP.
- `material3` ne tire plus `material-icons-core` : l'icône `Icons.*` exige la dépendance explicite.
- `targetSdk` 35+ impose l'edge-to-edge : `enableEdgeToEdge()` + `AppTheme` règle la couleur des
  icônes de barre système selon le thème.
- Le SDK 36 n'est pas installé ; c'est `platforms/android-37.0`. Les anciens SDK restent installés.
- `local.properties` est propre à la machine, ne pas le committer.
- Si Gradle échoue avec « Could not move temporary workspace » / « workspace metadata » :
  supprimer `%USERPROFILE%\.gradle\caches\<version>` et les daemons java restants.

## Structure

Un seul module `:app`, aucune DI, aucune lib de navigation : `MainActivity.kt` garde une route texte
(`home`, `wallet/<id>`, `edit/<id|new>`, `price/<coinId>`, `settings`, `about`) et un `when`.
`ui/AppViewModel.kt` détient tout l'état (`StateFlow<UiState>`) et orchestre les appels réseau.

- `data/Coins.kt` : définitions des cryptos **avec source de solde** (id CoinGecko, symbole, décimales,
  couleur, paire Binance, `sources`, regex d'adresse, `explorerAddress`). `Coins.priceOnly(...)` génère
  les autres cryptos du top 100 (cours seulement, ajout impossible).
- `data/Markets.kt` : top 100 CoinGecko (`coins/markets?per_page=100`) → cours, logos, mini-courbes,
  catalogue (`MarketSnapshot.catalog`), taux, graphiques (CoinGecko ≤ 365 j, Binance > 1 an, Kraken).
- `data/Balances.kt` : une implémentation par `SourceId` (solde) + historiques (Blockscout, mempool,
  dcrdata). `SourceId.history` pilote ce que l'UI annonce.
- `data/SnapshotStore.kt` : `snapshot.json` (soldes + horodatage) pour l'affichage hors ligne et la
  synchro de fond.
- `sync/BalanceSyncWorker.kt` : Worker périodique (WorkManager) + `SyncScheduler`.
- `ui/` : `Home.kt`, `Detail.kt`, `Edit.kt`, `Price.kt` (graphique), `Settings.kt`, `About.kt`,
  `Dialogs.kt`, `Theme.kt`, `Components.kt`, `Scrollbars.kt`.
- `data/Settings.kt` (`SharedPreferences` JSON chiffré) et `data/WalletStore.kt`
  (`filesDir/wallets.json` chiffré).
- `data/StoreCrypto.kt` : chiffrement AES-GCM des fichiers de stockage, clé non exportable du
  Keystore Android (`cwt-store`) ; les tests JVM injectent `PlainFileCrypto` ou une clé AES via
  `StoreCipher`, et `androidTest` exerce `KeystoreFileCrypto`.
- `Wallet` stocke `coinId` + `source` ; les anciens fichiers 1.0 (`chain: ETHEREUM`) sont migrés au
  chargement via `Coins.fromLegacy`.

## Règles de conception

- L'accueil n'affiche **jamais** l'adresse d'un portefeuille (uniquement nom, source, commentaire, solde).
- L'accueil ne liste que les cryptos de `Settings.homeCharts` (sinon message d'invite) ; le + à côté
  de « Marchés » et l'appui long sur un graphique modifient ce même réglage, qui est une **liste
  ordonnée** (l'ordre d'affichage est celui de la liste, pas l'ordre alphabétique). Les réglages ne
  proposent plus de liste de cryptos.
- L'ordre des portefeuilles est celui de la liste `wallets` (`AppViewModel.moveWallet`) : l'accueil ne
  retrie jamais les portefeuilles par nom.
- Plusieurs portefeuilles peuvent partager la même crypto ; l'import déduplique sur `coinId + adresse`.
- Tous les montants passent par `UiState.price()` (USD × taux) ; la devise est globale (`Settings`).
- Les cours sont normalisés en USD ; les taux viennent des cotations BTC en EUR/GBP/JPY/CNY, avec
  repli sur les taux de la BCE (`api.frankfurter.app`) si CoinGecko échoue.
- `Settings.chartRanges` mémorise la période de graphique par crypto.
- Chaque source affichée est accompagnée de sa **date de dernière synchro** (accueil, fiche
  portefeuille, graphique) ; le pull-to-refresh est disponible sur l'accueil, la fiche et le graphique.
- Le top 100 vient de CoinGecko à chaque synchro des cours : `UiState.catalog` est la seule liste à
  utiliser pour les marchés et les réglages (ne pas coder 100 cryptos en dur).
- Fonctions transverses : `Settings.hideBalances` (icône œil sur le total), `Settings.lockType`
  (`PIN` ou `PATTERN` propre à l'application, haché en PBKDF2 dans `LockCode` ; 5 essais libres puis
  attente doublante jusqu'à 15 min via `LockAttempts` ; le code du téléphone et l'empreinte ne sont
  plus utilisés), `Settings.backgroundSyncHours` +
  `Settings.notifyBalanceChange` (WorkManager), lien explorateur via `Coin.explorerUrl(adresse)`.
- Mode leurre : `Bis` (4 adresses réelles) et fichiers séparés `bis-wallets.json` /
  `bis-snapshot.json` (chiffrés par les mêmes magasins) ; `setBisMode` pose `bis.session` (remis à
  zéro au démarrage) et `BalanceSyncWorker` ne notifie jamais pendant une session leurre.
- Chiffrement : tous les fichiers `wallets.json`, `snapshot.json`, `bis-*` et le JSON des réglages
  (`SharedPreferences`) passent par `StoreCipher` (préfixe `CWTK1:`) ; les fichiers en clair ≤ 1.17
  sont réécrits chiffrés au chargement ; `.bad` et `.tmp` sont chiffrés aussi. `dataExtractionRules`
  exclut le cloud et le transfert d'appareil à appareil. Une copie brute n'est pas portable :
  l'export est la migration.
- L'historique est plafonné (20 tx Blockscout/Bitcoin, 5 Decred) ; `HistoryState.hasMore` affiche
  « Seules les N transactions les plus récentes sont affichées » quand la source en contient plus.
- L'ajout d'un portefeuille se fait par saisie de l'adresse ou scan d'un QR (`ui/QrScanner.kt`) ; la
  fiche affiche un QR (`WalletCodec`) à côté de l'adresse. Le scan utilise CameraX + ZXing, pas le
  module Google `play-services-code-scanner` (absent de nombreux appareils, échec constaté).
- Les graphiques viennent de CoinGecko (≤ 365 j), Binance (2 ans/5 ans/max), Kraken en secours
  (XMR, DCR) ; la source réelle est affichée sous la courbe.

## Limites d'API et cache

- CoinGecko public : ~5 à 15 requêtes/minute et **365 jours d'historique maximum** (HTTP 401 au-delà).
  D'où Binance/Kraken pour 2 ans, 5 ans et max.
- Politique de synchronisation (à respecter) :
  - cours, variations 24 h, mini-courbes et taux : revalidés toutes les **10 min** au lancement, à
    chaque retour au premier plan et par le minuteur tant que l'application est visible
    (`AppViewModel.sync(force = false)`, `QUOTES_TTL`), ou immédiatement sur pull-to-refresh / bouton.
  - solde et historique d'un portefeuille : **24 h** par portefeuille (`WALLET_TTL`), conservés
    indéfiniment en mémoire et réaffichés tels quels si une synchro échoue.
  - graphiques : **10 min** quelle que soit la période ; jamais préchargés hors de la page de
    graphique.
  - logos : gardés toute la session ; le menu « Mettre à jour les logos » force le rechargement
    (`LogoLoader.clear()`).
  - graphiques : 100 entrées en mémoire ; au-delà, la plus ancienne est évincée (jamais de
    `clear()` global).
- Les anciennes données ne sont jamais effacées au début d'une synchro (`Balance.updatedAt`,
  `HistoryState.updatedAt`, `ChartData.fetchedAt`).
- Tout échec conserve l'ancienne valeur et alimente `UiState.syncErrors` avec la donnée **et** la
  source (ex. « Solde BTC — mempool.space (pas de connexion) »), affiché dans une boîte de dialogue.
- Les mini-courbes d'accueil viennent de `coins/markets?sparkline=true` : une seule requête pour tout,
  jamais un appel `market_chart` par crypto.
- Binance `ticker/price` renvoie toutes les paires : un appel `symbols=[...]` échoue en bloc si un
  symbole est invalide.

## Sources de données (clés facultatives)

- Cours : CoinGecko `coins/markets` (logos + mini-courbes inclus) ; `simple/price` pour les taux,
  `api.frankfurter.app` (BCE) en secours.
  Alternative Binance `ticker/price`.
- Graphiques : CoinGecko `market_chart` (≤ 365 j), Binance `klines` (2 ans/5 ans/max),
  Kraken `OHLC` en secours (XMR, DCR).
- Soldes : RPC Ethereum/BSC/Avalanche/Polygon/Arbitrum/Optimism (dont `balanceOf` ERC-20),
  Blockscout / Routescan (solde et historique Ethereum via l'API officielle `api.blockscout.com`
  si `Settings.blockscoutKey`
  est renseignée, sinon via l'API Routescan compatible Etherscan sans clé : l'API publique Blockscout
  est protégée par Cloudflare), mempool.space, Blockstream, Ripple `s1.ripple.com`, Solana RPC,
  dogechain.info, Koios, TronGrid, Horizon, litecoinspace.org (API mempool), toncenter, dcrdata,
  LWS Monero.
- Chaînes suivies via leur API publique : NEAR (`rpc.mainnet.near.org`), Algorand (Algonode),
  Cosmos (`cosmos-rest.publicnode.com`, denom `uatom`), Hedera (mirrornode), Stacks (Hiro),
  VeChain (`mainnet.vechain.org/accounts`), Aptos (`fullnode.mainnet.aptoslabs.com`), Filecoin
  (Filfox). Toutes en lecture seule, sans clé.
- Ethereum : `etherscan.io` (API V2, `chainid=1`) et `beaconcha.in` (API V1, execution address)
  **exigent une clé gratuite**, saisie dans Réglages › Clés API (`Settings.etherscanKey`,
  `Settings.beaconchainKey`). Sans clé, la source échoue avec un message explicite. La clé
  `Settings.blockscoutKey` est facultative : elle active l'API officielle Blockscout pour Ethereum,
  sinon Routescan sans clé est utilisé.
- Monero exige la clé d'affichage + un enregistrement préalable sur
  `https://lightwallet.monero.fail/register` (le LWS répond 500 sinon). Aucun historique possible.
- Crypto sans source de solde (cours seulement) : **SUI, DOT, BCH**. Ne pas inventer de solde :
  l'UI les marque « Cours seulement » et l'ajout est désactivé.
  (Testés sans succès : BitPay Insight pour BCH, Blockchair 430, JSON-RPC SUI déprécié.)
- CryptoCompare exige désormais une clé API (401) : ne pas le réintroduire sans clé.
- Decred : `/api/address/{addr}` répète le même txid → dédupliquer ; les montants envoyés nécessitent
  de remonter les entrées (cache `TxFetcher`), sinon `null` → l'UI affiche « — ».

## À ne pas casser

- Export/import de fichiers et permission de notification : **ne pas utiliser
  `rememberLauncherForActivityResult`** (crash release `Can only use lower 16 bits for requestCode`
  constaté avec R8). `MainActivity` utilise `startActivityForResult` avec des codes fixes
  (`RC_EXPORT=1001`, `RC_IMPORT=1002`, `RC_NOTIFICATIONS=1003`).


- Format d'échange export/import = `BackupPayload` (`wallets`, `markets`, `settings`) dans
  `data/Models.kt` ; `settings` = `SettingsPayload` (tout sauf verrou et jeu bis). Un ancien fichier
  (liste de `WalletPayload` ou objet unique) reste lu. Le décodage est tolérant : un portefeuille
  ou des réglages illisibles n'empêchent pas d'importer le reste et sont signalés dans le rapport ;
  un bundle sans portefeuille (marchés/réglages seuls) est reconnu. Le QR encode un seul
  `WalletPayload`.
  `c` accepte encore les anciens noms `ETHEREUM`/`DECRED`/`MONERO`. Un export fichier avec code est
  chiffré en AES-GCM et préfixé `CWT1:` (`ExportCodec`) : l'import détecte le préfixe et demande le
  code. Le QR n'est jamais chiffré. En mode bis, l'export porte les marchés du jeu bis et les
  réglages partagés ; l'import les applique (marchés dans `bisHomeCharts`), sans message spécifique.
  Le verrou et le code bis restent exclus dans les deux cas.
- Version : `val appVersionName` dans `app/build.gradle.kts` (affichée `v1.23`, centrée sur l'accueil)
  **et** entrée dans `app/src/main/assets/CHANGELOG.md` (les `#` Markdown sont retirés à l'affichage).
- `versionCode` à incrémenter en même temps.
- Montants en `Double` à l'affichage ; conversions wei/atoms/drops via `BigDecimal`.

## Licence

- Le dépôt est distribué sous **GNU AGPL-3.0 « seulement »** (`AGPL-3.0-only`), avec une licence
  commerciale sur demande (voir `LICENSING.md`). `LICENSE` est le texte officiel : ne jamais le
  modifier.
- Tout nouveau fichier source porte ses deux en-têtes SPDX en première ligne, avec la syntaxe du
  langage : `SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>` puis
  `SPDX-License-Identifier: AGPL-3.0-only`. Un XML les place juste après `<?xml … ?>`, un HTML
  après `<!doctype html>`, un script après son éventuel shebang ; JSON, lockfiles, binaires et
  fichiers générés n'en reçoivent pas. Les autres langages suivent leur syntaxe (`#`, `/* */`, `-- `).
- Une dépendance ajoutée doit rester compatible (Apache-2.0, MIT, BSD) : une licence copyleft
  incompatible (GPL-2.0-only, CC BY-NC…) rendrait la double licence impossible.
- Une contribution extérieure exige la signature DCO (`git commit -s`, voir `CONTRIBUTING.md`) :
  elle rend le code relicenciable sous l'une ou l'autre des deux licences.
- Le code d'un tiers (fork, extrait, bibliothèque) n'est jamais relicencié.
