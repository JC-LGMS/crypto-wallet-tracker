// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lecture d'un QR code avec la caméra de l'appareil (CameraX + ZXing).
 * Le module Google `play-services-code-scanner` n'est pas utilisé : absent de nombreux appareils.
 */
@Composable
fun QrScannerDialog(onResult: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(canScan(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current

    // Le dialogue système de permission ne renvoie pas de résultat : on revérifie au retour.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = canScan(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DialogTitle("Scanner un QR code", onDismiss) },
        text = {
            if (granted) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    CameraPreview(onResult)
                }
            } else {
                Text(
                    "L'application a besoin de la caméra pour lire le QR code d'un portefeuille.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            if (!granted) {
                TextButton(onClick = { requestCamera(context) }) { Text("Autoriser la caméra") }
            }
        },
    )
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentResult = rememberUpdatedState(onResult)
    val executor = remember { Executors.newSingleThreadExecutor() }
    val done = remember { AtomicBoolean(false) }
    val closed = remember { AtomicBoolean(false) }
    val lastScan = remember { AtomicLong(0) }
    val provider = remember { arrayOfNulls<ProcessCameraProvider>(1) }

    DisposableEffect(Unit) {
        onDispose {
            // La caméra peut finir de s'initialiser après la fermeture : on ne la branche plus.
            closed.set(true)
            provider[0]?.unbindAll()
            executor.shutdown()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val camera = runCatching { future.get() }.getOrNull() ?: return@addListener
                    if (closed.get()) return@addListener
                    provider[0] = camera
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(surfaceProvider)
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        Size(1280, 720),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                    ),
                                )
                                .build(),
                        )
                        .build()
                    analysis.setAnalyzer(executor) { image ->
                        // Une image sur cinq suffit : chaque essai copie ~1 Mo et essaie 4 orientations.
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (done.get() || now - lastScan.get() < 200) {
                            image.close()
                            return@setAnalyzer
                        }
                        lastScan.set(now)
                        val text = runCatching { decodeQr(image) }.getOrNull()
                        image.close()
                        if (text != null && done.compareAndSet(false, true)) {
                            // Le résultat modifie l'état Compose : retour obligatoire sur le fil principal.
                            ContextCompat.getMainExecutor(context).execute { currentResult.value(text) }
                        }
                    }
                    runCatching {
                        if (closed.get()) return@runCatching
                        camera.unbindAll()
                        camera.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    }
                }, ContextCompat.getMainExecutor(ctx))
            }
        },
    )
}

/** Décode un QR code depuis le plan de luminance de l'image ; essaie les 4 orientations. */
private fun decodeQr(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val data = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    val width = image.width
    val height = image.height
    if (height <= 0 || width <= 0) return null
    val stride = if (data.size >= plane.rowStride * height) plane.rowStride else data.size / height
    if (stride < width) return null
    var source: LuminanceSource =
        PlanarYUVLuminanceSource(data, stride, height, 0, 0, width, height, false)
    repeat(4) {
        val text = runCatching {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull()
        if (text != null) return text
        source = source.rotateCounterClockwise()
    }
    return null
}

private fun canScan(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private fun requestCamera(context: Context) {
    val activity = context as? Activity ?: return
    ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.CAMERA), 2001)
}
