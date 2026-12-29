package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class DeviceRole {
    ADMIN,
    MANAGED;

    companion object {
        fun fromRaw(raw: String?): DeviceRole =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ADMIN
    }
}

enum class DeviceStatus {
    ONLINE,
    OFFLINE,
    PENDING,
    DISCONNECTED;

    companion object {
        fun fromRaw(raw: String?): DeviceStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OFFLINE
    }
}

enum class NetworkKind {
    WIFI,
    CELLULAR,
    ETHERNET,
    OFFLINE,
    UNKNOWN;

    companion object {
        fun fromRaw(raw: String?): NetworkKind =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

enum class CommandType(val label: String, val requiresConsentDefault: Boolean) {
    ALERT_SOUND("Ring Alert", false),
    NOTIFICATION("Remote Notification", false),
    CLIPBOARD_SHARE("Clipboard Share", true),
    TEXT_TRANSFER("Send Text Message", false),
    OPEN_SETTINGS("Open Device Settings", false),
    CAMERA_REQUEST("Request Camera Preview", true),
    CAMERA_STOP("Stop Camera Preview", false),
    SCREEN_SHARE_REQUEST("Request Screen Share", true),
    SCREEN_SHARE_STOP("Stop Screen Share", false),
    FILE_LIST_REQUEST("Request File Index", true),
    FILE_TRANSFER("Transfer File Notice", false),
    REFRESH_TELEMETRY("Refresh Telemetry", false),
    LOCK_GUIDE("Screen Lock / Policy", true),
    DISCONNECT("Disconnect Device", false);

    companion object {
        fun fromRaw(raw: String?): CommandType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NOTIFICATION
    }
}

enum class FileCategory {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    OTHER;

    companion object {
        fun fromMime(mime: String?): FileCategory {
            val m = mime.orEmpty().lowercase()
            return when {
                m.startsWith("image/") -> IMAGE
                m.startsWith("video/") -> VIDEO
                m.startsWith("audio/") -> AUDIO
                m.startsWith("text/") || m.contains("pdf") || m.contains("word") ||
                    m.contains("document") || m.contains("spreadsheet") || m.contains("json") -> DOCUMENT
                else -> OTHER
            }
        }

        fun fromRaw(raw: String?): FileCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val preferredMode: String = DeviceRole.ADMIN.name,
    val twoFactorEnabled: Boolean = false,
    val twoFactorPinHash: String = "",
    val twoFactorSalt: String = "",
    val pairingSecretFingerprint: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ManagedDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val model: String = "",
    val manufacturer: String = "",
    val androidVersion: String = "",
    val sdkInt: Long = 0L,
    val status: String = DeviceStatus.ONLINE.name,
    val paired: Boolean = true,
    val batteryPercent: Long = 0L,
    val charging: Boolean = false,
    val batteryTempC: Double = 0.0,
    val storageAvailableMb: Long = 0L,
    val storageTotalMb: Long = 0L,
    val ramAvailableMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val networkType: String = NetworkKind.UNKNOWN.name,
    val networkDetail: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationConsent: Boolean = false,
    val cameraConsent: Boolean = false,
    val screenConsent: Boolean = false,
    val clipboardConsent: Boolean = false,
    val cameraActive: Boolean = false,
    val screenSharingActive: Boolean = false,
    val healthScore: Long = 100L,
    val appVersion: String = "2.0",
    val keyFingerprint: String = "",
    val installedAppsCount: Long = 0L,
    val installedAppsSummary: List<String> = emptyList(),
    @ServerTimestamp val lastActiveAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val storageUsedPercent: Int
        get() = if (storageTotalMb > 0) {
            (((storageTotalMb - storageAvailableMb).coerceAtLeast(0L) * 100L) / storageTotalMb).toInt()
        } else 0

    val ramUsedPercent: Int
        get() = if (ramTotalMb > 0) {
            (((ramTotalMb - ramAvailableMb).coerceAtLeast(0L) * 100L) / ramTotalMb).toInt()
        } else 0
}

@Keep
@IgnoreExtraProperties
data class PairingRequest(
    @DocumentId val id: String = "",
    val userId: String = "",
    val code: String = "",
    val deviceName: String = "",
    val deviceModel: String = "",
    val targetDeviceId: String = "",
    val status: String = "PENDING",
    val requestedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RemoteCommand(
    @DocumentId val id: String = "",
    val userId: String = "",
    val targetDeviceId: String = "",
    val targetDeviceName: String = "",
    val type: String = CommandType.NOTIFICATION.name,
    val payload: String = "",
    val encrypted: Boolean = false,
    val iv: String = "",
    val status: String = "PENDING",
    val requestedBy: String = "",
    val responseMessage: String = "",
    val requiresConsent: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SharedFile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val name: String = "",
    val mimeType: String = "application/octet-stream",
    val category: String = FileCategory.OTHER.name,
    val sizeBytes: Long = 0L,
    val folderPath: String = "/Shared",
    val sha256: String = "",
    val status: String = "SHARED",
    val localUri: String = "",
    val encrypted: Boolean = false,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RemoteSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val kind: String = "CAMERA",
    val cameraFacing: String = "BACK",
    val state: String = "REQUESTED",
    val sdpOffer: String = "",
    val sdpAnswer: String = "",
    val encryptionTag: String = "AES-256-GCM",
    val liveFrame: String = "",
    val liveFrameSeq: Long = 0L,
    val recording: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AuditLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val action: String = "",
    val actor: String = "",
    val severity: String = "INFO",
    val details: String = "",
    val encrypted: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

fun formatFriendlyDeviceName(manufacturer: String, model: String): String {
    val cleanManufacturer = manufacturer.trim().replaceFirstChar { it.uppercase() }
    val cleanModel = model.trim()
    val combined = if (cleanModel.startsWith(cleanManufacturer, ignoreCase = true)) {
        cleanModel
    } else {
        "$cleanManufacturer $cleanModel".trim()
    }
    return sanitizeDeviceName(combined, cleanModel)
}

fun sanitizeDeviceName(rawName: String, fallbackModel: String = ""): String {
    val candidate = rawName.trim().ifBlank { fallbackModel.trim() }
    val normalized = candidate.lowercase()
    val isEmulatorModel = normalized.contains("sdk_gphone") ||
        normalized.contains("gphone") ||
        normalized.contains("emulator") ||
        normalized.contains("ranchu") ||
        normalized.contains("goldfish") ||
        normalized.contains("generic_x86") ||
        normalized.contains("generic_arm") ||
        normalized.contains("vbox")
    return when {
        candidate.isBlank() -> "Android Device"
        isEmulatorModel -> "Android Emulator"
        else -> candidate
    }
}

fun ManagedDevice.displayName(): String = sanitizeDeviceName(deviceName, model)
