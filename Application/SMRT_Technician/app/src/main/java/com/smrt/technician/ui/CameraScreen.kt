package com.smrt.technician.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    mode: String,                       // "plate" | "odometer"
    onCaptured: (Bitmap, ByteArray) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    BackHandler(onBack = onCancel)
    val reportError = onError

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (!it) {
            onError("Camera unavailable. Check permissions.")
            onCancel()
        }
    }
    LaunchedEffect(Unit) { if (!granted) permissionLauncher.launch(Manifest.permission.CAMERA) }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) { onDispose { provider?.unbindAll() } }

    var stage by remember { mutableStateOf(IntSize.Zero) }
    var capturing by remember { mutableStateOf(false) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { worker.shutdown() } }

    // Overlay rectangle, same geometry as .camera-overlay-rect in the web app:
    // 78% of the stage width, 4:1.6 for plates and 4:3 for odometers, centred.
    val aspect = if (mode == "plate") 1.6f / 4f else 3f / 4f
    fun overlay(): Rect {
        val ow = stage.width * 0.78f
        val oh = ow * aspect
        val left = (stage.width - ow) / 2f
        val top = (stage.height - oh) / 2f
        return Rect(left.roundToInt(), top.roundToInt(), (left + ow).roundToInt(), (top + oh).roundToInt())
    }

    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().background(Color.Black)
                .onSizeChanged { stage = it },
        ) {
            if (granted) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            val previewView = this
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                try {
                                    val p = future.get()
                                    provider = p
                                    previewView.doOnLayout {
                                        try {
                                            val preview = Preview.Builder()
                                                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                                                .build()
                                                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                                            val group = UseCaseGroup.Builder()
                                                .addUseCase(preview)
                                                .addUseCase(imageCapture)
                                                .apply { previewView.viewPort?.let { setViewPort(it) } }
                                                .build()
                                            p.unbindAll()
                                            p.bindToLifecycle(
                                                lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group,
                                            )
                                        } catch (e: Exception) {
                                            onError("Camera unavailable. Check permissions.")
                                            onCancel()
                                        }
                                    }
                                } catch (e: Exception) {
                                    onError("Camera unavailable. Check permissions.")
                                    onCancel()
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                        }
                    },
                )
            }

            // Dimmed surround + gold frame
            Canvas(Modifier.fillMaxSize()) {
                if (stage.width == 0) return@Canvas
                val r = overlay()
                val hole = RoundRect(
                    r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(),
                    CornerRadius(10.dp.toPx()),
                )
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                    addRoundRect(hole)
                }
                drawPath(path, Color(0x8C000000))
                drawRoundRect(
                    Gold,
                    topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                    size = Size(r.width().toFloat(), r.height().toFloat()),
                    cornerRadius = CornerRadius(10.dp.toPx()),
                    style = Stroke(3.dp.toPx()),
                )
            }

            Text(
                if (mode == "plate") "Align the plate in the box" else "Align the odometer in the box",
                color = Paper, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
            )
        }

        Row(
            Modifier.fillMaxWidth().background(Ink).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 30.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.width(80.dp)) {
                Text("Cancel", color = Paper, fontWeight = FontWeight.SemiBold)
            }
            Box(
                Modifier.size(74.dp).clip(CircleShape).background(Paper)
                    .border(5.dp, Red, CircleShape)
                    .clickable(enabled = granted && !capturing) {
                        capturing = true
                        val r = overlay()
                        val sw = stage.width
                        val sh = stage.height
                        imageCapture.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val result = try {
                                    processShot(image, r, sw, sh)
                                } catch (e: Exception) {
                                    null
                                } finally {
                                    image.close()
                                }
                                Handler(Looper.getMainLooper()).post {
                                    capturing = false
                                    if (result != null) onCaptured(result.first, result.second)
                                    else reportError("Camera not ready. Try again.")
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                Handler(Looper.getMainLooper()).post {
                                    capturing = false
                                    reportError("Camera not ready. Try again.")
                                }
                            }
                        })
                    },
            )
            Spacer(Modifier.width(80.dp))
        }
    }
}

/**
 * Port of captureShot() in technician.js: crop the camera frame to exactly what is inside
 * the gold rectangle, then JPEG-encode at quality 88.
 */
private fun processShot(image: ImageProxy, overlay: Rect, stageW: Int, stageH: Int): Pair<Bitmap, ByteArray> {
    var bmp = image.toBitmap()

    // If CameraX handed over the full frame plus a crop rect, apply the crop.
    val cr = Rect(image.cropRect)
    if (!cr.intersect(0, 0, bmp.width, bmp.height)) cr.set(0, 0, bmp.width, bmp.height)
    if (cr.width() > 0 && cr.height() > 0 && (cr.width() < bmp.width || cr.height() < bmp.height)) {
        bmp = Bitmap.createBitmap(bmp, cr.left, cr.top, cr.width(), cr.height())
    }
    val rotation = image.imageInfo.rotationDegrees
    if (rotation != 0) {
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }

    // "object-fit: cover" mapping between the frame and the on-screen stage.
    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()
    val scale = max(stageW / bw, stageH / bh)
    val offX = (bw * scale - stageW) / 2f
    val offY = (bh * scale - stageH) / 2f
    var x = ((overlay.left + offX) / scale).roundToInt()
    var y = ((overlay.top + offY) / scale).roundToInt()
    var w = (overlay.width() / scale).roundToInt()
    var h = (overlay.height() / scale).roundToInt()
    x = x.coerceIn(0, bmp.width - 1)
    y = y.coerceIn(0, bmp.height - 1)
    w = w.coerceIn(1, bmp.width - x)
    h = h.coerceIn(1, bmp.height - y)
    val cropped = Bitmap.createBitmap(bmp, x, y, w, h)

    val out = ByteArrayOutputStream()
    cropped.compress(Bitmap.CompressFormat.JPEG, 88, out)
    return cropped to out.toByteArray()
}
