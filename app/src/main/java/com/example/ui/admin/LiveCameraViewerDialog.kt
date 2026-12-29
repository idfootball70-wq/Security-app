package com.example.ui.admin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.ManagedDevice
import com.example.data.model.RemoteSession
import com.example.data.model.displayName
import com.example.security.CryptoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LiveCameraViewerDialog(
    targetDevice: ManagedDevice,
    initialFacing: String,
    ownerUid: String,
    session: RemoteSession?,
    onSwitchLens: (newFacing: String) -> Unit,
    onStopRemoteCamera: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeFacing by remember(targetDevice.id, initialFacing) { mutableStateOf(initialFacing) }
    var currentBitmap by remember(targetDevice.id) { mutableStateOf<Bitmap?>(null) }

    val framePayload = session?.liveFrame.orEmpty()
    val frameSeq = session?.liveFrameSeq ?: 0L
    val sessionActive = session?.state == "ACTIVE"

    LaunchedEffect(session?.cameraFacing) {
        val reported = session?.cameraFacing
        if (reported == "FRONT" || reported == "BACK") {
            activeFacing = reported
        }
    }

    LaunchedEffect(framePayload, frameSeq) {
        if (framePayload.isNotBlank()) {
            val decoded = withContext(Dispatchers.Default) {
                val bytes = CryptoManager.decryptPackedToBytes(framePayload, ownerUid)
                if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
            }
            if (decoded != null) {
                currentBitmap = decoded
            }
        } else if (session?.state == "STOPPED") {
            currentBitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (sessionActive && currentBitmap != null) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.tertiary
                                        }
                                    )
                            )
                            Text(
                                text = targetDevice.displayName(),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EnhancedEncryption,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = when {
                                    sessionActive && currentBitmap != null -> "LIVE • $activeFacing • Frame #$frameSeq • E2EE"
                                    session?.state == "STOPPED" -> "Camera stopped by user"
                                    else -> "Connecting to $activeFacing camera…"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_live_camera_viewer")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close viewer")
                    }
                }

                // Live Viewport
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = currentBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Live camera stream from ${targetDevice.displayName()}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (session?.state != "STOPPED") {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Text(
                                text = if (session?.state == "STOPPED") {
                                    "The camera stream has stopped."
                                } else {
                                    "Waiting for live feed from ${targetDevice.displayName()}…\nMake sure DevicePulse is open in Managed Device mode and Camera permission is granted."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val next = if (activeFacing == "BACK") "FRONT" else "BACK"
                            activeFacing = next
                            onSwitchLens(next)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_camera_flip_button")
                    ) {
                        Icon(Icons.Rounded.Cameraswitch, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (activeFacing == "BACK") "Front" else "Back")
                    }
                    Button(
                        onClick = {
                            onStopRemoteCamera()
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_camera_stop_button")
                    ) {
                        Icon(Icons.Rounded.Stop, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                }
            }
        }
    }
}
