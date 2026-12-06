// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jclg.cryptowallettracker.BuildConfig
import com.jclg.cryptowallettracker.data.Coin
import com.jclg.cryptowallettracker.data.Currency
import com.jclg.cryptowallettracker.data.Wallet
import com.jclg.cryptowallettracker.data.WalletPayload
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val qrJson = Json { encodeDefaults = false }

/** Titre de dialogue avec la croix de fermeture à droite, commune à toutes les boîtes. */
@Composable
fun DialogTitle(text: String, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = "Fermer")
        }
    }
}

/** Sélecteur de crypto commun à l'accueil (marchés) et à la fiche d'ajout. */
@Composable
fun CoinPickerDialog(
    title: String,
    coins: List<Coin>,
    images: Map<String, String?> = emptyMap(),
    onPick: (Coin) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val available = coins
        .filter {
            it.name.contains(query.trim(), ignoreCase = true) ||
                it.symbol.contains(query.trim(), ignoreCase = true)
        }
        .sortedBy { it.name }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(title, onDismiss) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Rechercher une crypto") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    coins.isEmpty() -> Text(
                        "Toutes les cryptos sont déjà ajoutées.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    available.isEmpty() -> Text(
                        "Aucune crypto trouvée.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    else -> LazyColumn(Modifier.heightIn(max = 430.dp)) {
                        items(available, key = { it.id }) { coin ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(coin) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoinLogo(coin, images[coin.id], 30.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${coin.name} (${coin.symbol})",
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        coin.capabilities,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
fun CurrencyDialog(current: Currency, onPick: (Currency) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle("Devise d'affichage", onDismiss) },
        text = {
            Column {
                Currency.entries.forEach { currency ->
                    Surface(
                        onClick = { onPick(currency) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (currency == current) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(currency.label, style = MaterialTheme.typography.bodyLarge)
                            Text(currency.code, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
fun WalletQrDialog(wallet: Wallet, onDismiss: () -> Unit) {
    val payload = remember(wallet) {
        runCatching { qrJson.encodeToString(WalletPayload.from(wallet)) }.getOrNull()
    }
    var bitmap by remember(payload) { mutableStateOf<ImageBitmap?>(null) }
    var ready by remember(payload) { mutableStateOf(payload == null) }
    // L'encodage du QR (640 × 640) est trop lourd pour le fil principal.
    LaunchedEffect(payload) {
        if (payload != null) bitmap = withContext(Dispatchers.Default) { qrBitmap(payload) }
        ready = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle(wallet.name.ifBlank { wallet.coin?.name ?: "Portefeuille" }, onDismiss) },
        text = {
            when {
                !ready -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                bitmap != null -> Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    Image(
                        bitmap = bitmap!!,
                        contentDescription = "QR code du portefeuille",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                    )
                    Text(
                        "Scannez ce code depuis l'application pour importer le portefeuille.",
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> Text("Contenu trop long pour tenir dans un QR code. Raccourcissez le commentaire.")
            }
        },
        confirmButton = {},
    )
}

/** Code optionnel avant l'export : vide = fichier JSON lisible, sinon fichier chiffré. */
@Composable
fun ExportCodeDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var mismatch by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle("Protéger l'export", onDismiss) },
        text = {
            Column {
                Text(
                    "Le fichier contient les portefeuilles, les marchés de l'accueil et les réglages " +
                        "(hors verrou et jeu bis ; les clés API sont incluses). Laissez vide pour un " +
                        "fichier lisible ; avec un code, il est chiffré et le même code sera demandé " +
                        "à l'import. Un fichier lisible contient aussi une éventuelle clé d'affichage Monero.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        if (it.isEmpty()) confirmation = ""
                        mismatch = false
                    },
                    label = { Text("Code (optionnel)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                if (code.isNotEmpty()) {
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = {
                            confirmation = it
                            mismatch = false
                        },
                        label = { Text("Confirmez le code") },
                        singleLine = true,
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text("Les codes ne correspondent pas") }
                        } else {
                            null
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (code == confirmation) onConfirm(code) else mismatch = true
                },
            ) { Text("Exporter") }
        },
    )
}

/** Demande le code d'un fichier d'import chiffré ; reste ouvert si le code est faux. */
@Composable
fun ImportCodeDialog(error: String?, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle("Fichier protégé", onDismiss) },
        text = {
            Column {
                Text("Ce fichier a été exporté avec un code.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Code") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(code) }) { Text("Importer") } },
    )
}

@Composable
fun ChangelogDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val changelog = remember {
        runCatching {
            context.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() }
        }.getOrDefault("")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle("Version ${BuildConfig.VERSION_NAME}", onDismiss) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    changelog.replace(Regex("(?m)^#{1,6} "), ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {},
    )
}

private fun qrBitmap(text: String, size: Int = 640): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) black else white
            }
        }
        Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }.getOrNull()
