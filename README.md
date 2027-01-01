# Crypto Wallet Tracker

Application Android pour suivre le solde de plusieurs portefeuilles crypto sans y toucher :
seules des adresses publiques sont enregistrées, aucune clé permettant de dépenser. Pour Monero,
une clé d'affichage (lecture seule) est aussi stockée.

## Fonctionnalités

- **Top 100 des cryptos** pour les cours et les graphiques ; **36 cryptos** ont en plus une source de
  solde (Ethereum, Bitcoin, BNB, Solana, XRP, Cardano, TRON, Stellar, Litecoin, TON, Monero, Decred,
  Polygon, Arbitrum, Optimism, NEAR, Algorand, Cosmos, Hedera, Stacks, VeChain, Aptos, Filecoin, UNI,
  AAVE, PEPE…).
- Plusieurs portefeuilles par crypto, avec nom et commentaire ; les adresses restent sur la fiche.
- **Verrouillage** de l'application par PIN ou schéma dessiné, propre à l'application ; après 5
  essais, l'attente double jusqu'à 15 minutes.
- **Soldes masquables** d'un appui sur l'icône œil (total, portefeuilles, fiche).
- **Synchro en arrière-plan** toutes les 6, 12 ou 24 h (même application fermée) et **notification** en
  cas de changement de solde (jamais pendant la session ouverte par le second code).
- Ajout d'un portefeuille par saisie de l'adresse **ou scan d'un QR code** (caméra de l'appareil) ;
  icône QR à côté de l'adresse pour la partager.
- Lien vers l'explorateur de la blockchain depuis chaque fiche (mempool.space, Blockscout, xrpscan…).
- Solde par portefeuille et **total dans la devise choisie** : euro, dollar, livre, yen, yuan, BTC
  ou ETH — un appui sur le solde total change la devise partout (aussi depuis la fiche).
- Thème **clair, sombre ou automatique**, palette ocre et icône dorée.
- **Pull-to-refresh** sur l'accueil (tous les portefeuilles + cours + taux + mini-courbes), sur chaque
  fiche de portefeuille (solde + historique) et sur les graphiques (bouton en plus).
- **Date de dernière synchro** affichée à côté de chaque source.
- **Solde total partiel** : si un portefeuille n'a pas pu être actualisé, le total reste affiché avec
  une icône d'avertissement.
- Menu ⋮ → « Mettre à jour les logos » pour recharger les logos des cryptos.
- Données conservées hors ligne : une synchro ratée garde les anciennes valeurs et affiche une alerte
  précisant la donnée et la source en cause. Cours et graphiques sont rafraîchis toutes les
  10 minutes tant que l'application est ouverte ; soldes et historique toutes les 24 h.
- Choix de la **source de données** par portefeuille (RPC, explorateur…), avec ce qui est disponible
  (solde seul ou solde + transactions) indiqué à l'ajout et modifiable ensuite. Ethereum ajoute
  etherscan.io et beaconcha.in, qui demandent une clé API gratuite (Réglages › Clés API, avec un
  lien vers la page de création de chaque clé) ; une clé Blockscout facultative active l'API
  officielle Blockscout pour Ethereum, sinon Routescan est utilisé sans clé.
- Cours : CoinGecko par défaut, Binance en alternative. Graphiques : CoinGecko jusqu'à 1 an,
  Binance (ou Kraken) pour 2 ans, 5 ans et max.
- Graphiques interactifs (1 h, 24 h, 7 j, 30 j, 1 an, 2 ans, 5 ans, max) : axes gradués, appui ou
  glissement pour lire le cours d'un point, source affichée sous la courbe, période mémorisée par
  crypto. L'accueil n'affiche que les cryptos ajoutées avec le + de la section Marchés.
- Historique des transactions pour Ethereum (source Blockscout / Routescan, API officielle avec clé
  ou Routescan sans clé), Bitcoin et Decred, avec lien vers l'explorateur et message quand seules
  les transactions les plus récentes sont affichées.
- Export / import des portefeuilles, des marchés de l'accueil et des réglages (hors verrou et second
  code) par fichier JSON ; le QR d'une fiche reste un portefeuille unique. Un **code optionnel**
  chiffre l'export (AES-GCM) et est demandé à l'import.
- **Fichiers de stockage chiffrés** : portefeuilles, soldes, jeu ouvert par le second code et
  réglages (clés API, verrou) sont chiffrés en AES-GCM avec une clé non exportable du Keystore
  Android. Une copie brute des fichiers ne s'ouvre pas sur un autre appareil ; pour changer de
  téléphone, utilisez l'export (avec un code). En cas de fichier illisible, l'avertissement propose
  de restaurer les entrées valides de la copie de secours.
- Le sélecteur de crypto est trié par ordre alphabétique ; l'accueil suit l'ordre choisi avec les
  boutons de déplacement.
- Appui long sur un portefeuille : le déplacer vers le haut ou le bas, ou le supprimer. Appui long sur
  un graphique : même choix ; le bouton + à côté de « Marchés » en ajoute un. L'ordre des deux listes
  est mémorisé.
- Un second code au verrouillage peut ouvrir des portefeuilles pas à nous.
- Page À propos (en haut des réglages), changelog, version affichée `v1.23`.

## Installation

APK de release signé :

```
app/build/outputs/apk/release/CryptoWalletTracker-v1.23-release.apk
```

Transférer sur le téléphone et autoriser l'installation de sources inconnues. Ou :

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\release\CryptoWalletTracker-v1.23-release.apk
```

Une version de debug (`app/build/outputs/apk/debug/app-debug.apk`) est aussi produite pour les tests.

## Limites (liées aux chaînes et aux API publiques, pas à l'app)

- **Cours seulement** (aucune API gratuite sans clé pour un solde) : Sui, Polkadot, Bitcoin Cash.
  Elles restent consultables dans les marchés si cochées dans les réglages, mais ne peuvent pas être
  ajoutées comme portefeuille.
- **Monero** : l'adresse seule ne suffit pas ; il faut la **clé d'affichage privée** et enregistrer le
  portefeuille sur <https://lightwallet.monero.fail/register>. Aucun historique disponible.
- **Decred** : le montant des envois n'est pas toujours calculable ; l'app affiche alors « — ».
- Les soldes viennent de services publics gratuits : indisponibles hors ligne, soumis à leurs limites
  de débit. Les cours Binance peuvent être bloqués selon le pays (repli automatique : prix CoinGecko
  conservés).
- **Cours et graphiques** : CoinGecko limite l'historique public à **365 jours** (erreur 401 au-delà).
  Les périodes 2 ans, 5 ans et max utilisent donc Binance (ou Kraken pour Monero/Decred) ; la source
  réellement utilisée est indiquée sous le graphique.
- Les données sont conservées jusqu'à une synchro réussie : cours, taux et graphiques sont
  revalidés toutes les 10 minutes tant que l'application est ouverte ; soldes et historique toutes
  les 24 h. Une synchro ratée garde l'ancienne valeur et affiche une alerte (donnée + source).
- Les fichiers de stockage sont chiffrés avec une clé liée à l'appareil : une sauvegarde brute ou une
  migration système ne permet pas de les relire. Utilisez l'export (avec un code) pour transférer.

## Compilation

Prérequis : JDK 17+ (le JDK 25 d'Android Studio convient), Android SDK platform 37 et
build-tools 36.0.0 (Gradle 9.9.1, AGP 9.5.1).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleRelease
```

L'APK est écrit dans `app/build/outputs/apk/release/CryptoWalletTracker-v1.23-release.apk` (signé,
optimisé par R8). `assembleDebug` produit `app/build/outputs/apk/debug/app-debug.apk`.
Les SDK 34 et build-tools 34.0.0 restent installés pour les autres projets.

## Version

`1.23` - voir `app/src/main/assets/CHANGELOG.md`.

## Licence

Copyright © 2026 Jean-Cyril Poiraud.

Crypto Wallet Tracker est distribué sous **GNU Affero General Public License
v3.0, et rien d'autre** — `AGPL-3.0-only`, pas « ou toute version ultérieure »
(voir `LICENSE`) : usage, modification et redistribution libres, à condition de
conserver les mentions de copyright et de mettre le code source correspondant à
disposition — y compris quand le logiciel est proposé en service réseau. Le code
source de cette application est ce dépôt.

Un **usage commercial sans les obligations de l'AGPL** (intégration dans un
produit fermé, service en ligne sans publication des sources) demande une
**licence commerciale**, délivrée sur demande : voir `LICENSING.md`.
