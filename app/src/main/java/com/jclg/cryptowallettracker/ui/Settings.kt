// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jclg.cryptowallettracker.BuildConfig
import com.jclg.cryptowallettracker.data.Currency
import com.jclg.cryptowallettracker.data.LockType
import com.jclg.cryptowallettracker.data.PriceSource
import com.jclg.cryptowallettracker.data.ThemeMode

private val syncOptions = listOf(0 to "Désactivée", 6 to "6 h", 12 to "12 h", 24 to "24 h")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: UiState,
    bis: Boolean = false,
    onBack: () -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onCurrency: (Currency) -> Unit,
    onPriceSource: (PriceSource) -> Unit,
    onAbout: () -> Unit,
    onVersionClick: () -> Unit,
    onBackgroundSync: (Int) -> Unit,
    onNotify: (Boolean) -> Unit,
    onLock: (LockType, String) -> Unit,
    onBisCode: (String) -> Unit,
    onApiKeys: (String, String, String) -> Unit,
) {
    var currencyDialog by remember { mutableStateOf(false) }
    var lockSetup by remember { mutableStateOf<LockType?>(null) }
    var lockSetupForBis by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    var etherscanKey by remember(state.settings.etherscanKey) {
        mutableStateOf(state.settings.etherscanKey)
    }
    var beaconchainKey by remember(state.settings.beaconchainKey) {
        mutableStateOf(state.settings.beaconchainKey)
    }
    var blockscoutKey by remember(state.settings.blockscoutKey) {
        mutableStateOf(state.settings.blockscoutKey)
    }
    var etherscanFocused by remember { mutableStateOf(false) }
    var beaconchainFocused by remember { mutableStateOf(false) }
    var blockscoutFocused by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val keysChanged = etherscanKey.trim() != state.settings.etherscanKey ||
        beaconchainKey.trim() != state.settings.beaconchainKey ||
        blockscoutKey.trim() != state.settings.blockscoutKey
    fun commitKeys() {
        if (keysChanged) onApiKeys(etherscanKey, beaconchainKey, blockscoutKey)
    }
    BackHandler {
        commitKeys()
        onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Réglages") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            commitKeys()
                            onBack()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SectionTitle("Application")
                Surface(
                    onClick = onAbout,
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("À propos", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }

                SectionTitle("Apparence")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.settings.theme == mode,
                            onClick = { onTheme(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }

                SectionTitle("Devise d'affichage")
                Surface(
                    onClick = { currencyDialog = true },
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(state.settings.currency.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Appliquée à tous les montants et graphiques",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(state.settings.currency.code, style = MaterialTheme.typography.titleMedium)
                    }
                }

                SectionTitle("Source des cours")
                PriceSource.entries.forEach { source ->
                    Surface(
                        onClick = { onPriceSource(source) },
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 1.dp,
                        color = if (state.settings.priceSource == source) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(source.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                source.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                SectionTitle("Clés API")
                Text(
                    "Les sources etherscan.io et beaconcha.in exigent une clé gratuite, créée sur " +
                        "leur site. La clé Blockscout est facultative pour Ethereum : sans elle, " +
                        "Routescan est utilisé. Les autres sources n'en ont pas besoin.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = etherscanKey,
                    onValueChange = { etherscanKey = it },
                    label = { Text("Clé API Etherscan") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focus ->
                            if (etherscanFocused && !focus.isFocused) commitKeys()
                            etherscanFocused = focus.isFocused
                        },
                )
                TextButton(onClick = { uriHandler.openUri("https://etherscan.io/myapikey") }) {
                    Text("Où récupérer la clé Etherscan")
                }
                OutlinedTextField(
                    value = beaconchainKey,
                    onValueChange = { beaconchainKey = it },
                    label = { Text("Clé API beaconcha.in") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focus ->
                            if (beaconchainFocused && !focus.isFocused) commitKeys()
                            beaconchainFocused = focus.isFocused
                        },
                )
                TextButton(onClick = { uriHandler.openUri("https://beaconcha.in/user/settings#api") }) {
                    Text("Où récupérer la clé beaconcha.in")
                }
                OutlinedTextField(
                    value = blockscoutKey,
                    onValueChange = { blockscoutKey = it },
                    label = { Text("Clé API Blockscout (facultative)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focus ->
                            if (blockscoutFocused && !focus.isFocused) commitKeys()
                            blockscoutFocused = focus.isFocused
                        },
                )
                TextButton(onClick = { uriHandler.openUri("https://dev.blockscout.com/") }) {
                    Text("Où récupérer la clé Blockscout")
                }
                TextButton(onClick = { commitKeys() }, enabled = keysChanged) {
                    Text("Enregistrer les clés")
                }

                SectionTitle("Sécurité")
                Text(
                    "Code demandé à l'ouverture de l'application. Il est propre à l'application, " +
                        "pas au code du téléphone.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "L'empreinte ou le visage est proposé sur l'écran de verrouillage si le téléphone " +
                        "a une biométrie enrôlée dans Android. Sinon, seul le code de " +
                        "l'application est demandé.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!bis) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LockType.entries.forEach { type ->
                            FilterChip(
                                selected = state.settings.lockType == type,
                                onClick = {
                                    if (type == LockType.NONE) onLock(LockType.NONE, "")
                                    else {
                                        lockSetupForBis = false
                                        lockSetup = type
                                    }
                                },
                                label = { Text(type.label) },
                            )
                        }
                    }
                }
                Surface(
                    onClick = {
                        lockSetupForBis = true
                        lockSetup = state.settings.lockType
                    },
                    enabled = bis || state.settings.lockEnabled,
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (bis) "Modifier le code" else "Code de leurre",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                when {
                                    bis -> "Appuyez pour changer"
                                    !state.settings.lockEnabled -> "Activez d'abord un PIN ou un schéma"
                                    state.settings.bisEnabled -> "Défini — ouvre 4 autres portefeuilles"
                                    else -> "Aucun"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }
                if (!bis && state.settings.bisEnabled) {
                    TextButton(onClick = { onBisCode("") }) {
                        Text("Désactiver le code de leurre")
                    }
                }

                SectionTitle("Synchro en arrière-plan")
                Text(
                    "Met à jour les soldes même si l'application est fermée.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    syncOptions.forEach { (hours, label) ->
                        FilterChip(
                            selected = state.settings.backgroundSyncHours == hours,
                            onClick = { onBackgroundSync(hours) },
                            label = { Text(label) },
                        )
                    }
                }
                ToggleRow(
                    title = "Notification de changement de solde",
                    subtitle = "À chaque synchro en arrière-plan",
                    checked = state.settings.notifyBalanceChange,
                    onChange = { enabled -> onNotify(enabled) },
                )

                Text(
                    "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .clickable(onClick = onVersionClick),
                )
            }

            ColumnScrollbar(
                state = scrollState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp),
            )
        }
    }

    if (currencyDialog) {
        CurrencyDialog(
            current = state.settings.currency,
            onPick = {
                currencyDialog = false
                onCurrency(it)
            },
            onDismiss = { currencyDialog = false },
        )
    }

    lockSetup?.let { type ->
        LockSetupDialog(
            type = type,
            onConfirm = { code ->
                lockSetup = null
                if (lockSetupForBis) onBisCode(code) else onLock(type, code)
            },
            onDismiss = { lockSetup = null },
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
