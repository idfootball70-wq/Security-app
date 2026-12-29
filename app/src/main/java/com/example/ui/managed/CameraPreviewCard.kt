package com.example.ui.managed

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

private const val LIVE_FRAME_INTERVAL_MS = 650L
private const val LIVE_MAX_DIMENSION = 480
private const val LIVE_JPEG_QUALITY = 52

@Composable
fun ConsentedCameraPreviewCard(
    lensFacing: Int,
    onSwitchLens: () -> Unit,
    onPhotoCaptured: (fileName: String, sizeBytes: Long, uriPath: String) -> Unit,
    onLiveFrame: (jpegBytes: ByteArray, seq: Long) -> Unit = { _, _ -> },
    onStop: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val imageCapture = remember { ImageCapture.Builder().build() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val lastFrameMs = remember { AtomicLong(0L) }
    val frameSeq = remember { AtomicLong(0L) }
    val currentOnLiveFrame by rememberUpdatedState(onLiveFrame)
    var statusMessage by remember { mutableStateOf("Camera active • notification shown in status bar") }

    LaunchedEffect(lensFacing) {
        bindCamera(
            context = context,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            imageCapture = imageCapture,
            lensFacing = lensFacing,
            analysisExecutor = analysisExecutor,
            onFrameAnalysis = { imageProxy ->
                try {
                    val now = System.currentTimeMillis()
                    val prev = lastFrameMs.get()
                    if (now - prev >= LIVE_FRAME_INTERVAL_MS && lastFrameMs.compareAndSet(prev, now)) {
                        val isFront = lensFacing == CameraSelector.LENS_FACING_FRONT
                        val jpeg = imageProxyToCompressedJpeg(imageProxy, isFront)
                        if (jpeg != null && jpeg.size <= 125_000) {
                            currentOnLiveFrame(jpeg, frameSeq.incrementAndGet())
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    imageProxy.close()
                }
            },
            onError = { error -> statusMessage = error }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdownNow()
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    future.get().unbindAll()
                } catch (_: Exception) {
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onSwitchLens,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Cameraswitch, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Flip")
                    }
                    Button(
                        onClick = {
                            val fileName = "safelink_cap_${System.currentTimeMillis()}.jpg"
                            val outFile = File(context.filesDir, fileName)
                            val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
                            imageCapture.takePicture(
                                opts,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        statusMessage = "Captured $fileName"
                                        onPhotoCaptured(fileName, outFile.length(), outFile.absolutePath)
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        statusMessage = "Capture failed: ${exception.message}"
                                    }
                                }
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Snap")
                    }
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Stop, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
            }
        }
    }
}

private fun bindCamera(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    previewView: PreviewView,
    imageCapture: ImageCapture,
    lensFacing: Int,
    analysisExecutor: java.util.concurrent.Executor,
    onFrameAnalysis: (ImageProxy) -> Unit,
    onError: (String) -> Unit
) {
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
        try {
            val provider = future.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        android.util.Size(480, 360),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                    )
                )
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysisExecutor, onFrameAnalysis) }
            val selector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture, analysis)
        } catch (e: Exception) {
            onError("Camera unavailable on this device: ${e.localizedMessage ?: "unknown"}")
        }
    }, ContextCompat.getMainExecutor(context))
}

private fun imageProxyToCompressedJpeg(image: ImageProxy, mirrorHorizontal: Boolean): ByteArray? {
    val yBuffer = image.planes[0].buffer
    val uBuffer = image.planes[1].buffer
    val vBuffer = image.planes[2].buffer
    val ySize = yBuffer.remaining()
    val uSize = uBuffer.remaining()
    val vSize = vBuffer.remaining()
    val nv21 = ByteArray(ySize + uSize + vSize)

    yBuffer.get(nv21, 0, ySize)
    vBuffer.get(nv21, ySize, vSize)
    uBuffer.get(nv21, ySize + vSize, uSize)

    val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
    val rawOut = ByteArrayOutputStream()
    yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 65, rawOut)
    val rawBytes = rawOut.toByteArray()
    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null

    val maxDim = maxOf(decoded.width, decoded.height)
    val scale = if (maxDim > LIVE_MAX_DIMENSION) LIVE_MAX_DIMENSION.toFloat() / maxDim else 1f
    val matrix = Matrix().apply {
        if (scale < 1f) postScale(scale, scale)
        if (mirrorHorizontal) postScale(-1f, 1f)
        val rotation = image.imageInfo.rotationDegrees.toFloat()
        if (rotation != 0f) postRotate(rotation)
    }
    val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (transformed != decoded) decoded.recycle()

    val finalOut = ByteArrayOutputStream()
    transformed.compress(Bitmap.CompressFormat.JPEG, LIVE_JPEG_QUALITY, finalOut)
    transformed.recycle()
    return finalOut.toByteArray()
}
