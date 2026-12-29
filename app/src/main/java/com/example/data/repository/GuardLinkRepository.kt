package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.OperationType
import com.example.data.handleFirestoreError
import com.example.data.model.AuditLog
import com.example.data.model.CommandType
import com.example.data.model.DeviceRole
import com.example.data.model.DeviceStatus
import com.example.data.model.FileCategory
import com.example.data.model.ManagedDevice
import com.example.data.model.PairingRequest
import com.example.data.model.RemoteCommand
import com.example.data.model.RemoteSession
import com.example.data.model.SharedFile
import com.example.data.model.UserProfile
import com.example.data.model.displayName
import com.example.data.model.sanitizeDeviceName
import com.example.device.DeviceTelemetrySnapshot
import com.example.security.CryptoManager
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

class GuardLinkRepository(
    private val db: FirebaseFirestore
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing GuardLink data.")
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    // --- Real-time Streams ---

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User session mismatch" }
        val path = "users/$uid"
        emitAll(
            userDoc(uid).snapshots()
                .map { snap -> snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error -> logFlowError(error, OperationType.GET, path, uid); throw error }
        )
    }

    private fun deviceSessionKey(device: ManagedDevice): String {
        val normalizedName = device.displayName().trim().lowercase()
        val normalizedModel = device.model.trim().lowercase()
        return when {
            normalizedName.isNotBlank() && normalizedName != "android device" -> normalizedName
            normalizedModel.isNotBlank() -> normalizedModel
            else -> device.id
        }
    }

    private fun deviceSessionKey(deviceName: String, model: String, fallbackId: String): String {
        val normalizedName = sanitizeDeviceName(deviceName, model).trim().lowercase()
        val normalizedModel = model.trim().lowercase()
        return when {
            normalizedName.isNotBlank() && normalizedName != "android device" -> normalizedName
            normalizedModel.isNotBlank() -> normalizedModel
            else -> fallbackId
        }
    }

    fun observeDevices(userId: String): Flow<List<ManagedDevice>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/devices"
        emitAll(
            userDoc(uid).collection("devices")
                .snapshots()
                .map { snap ->
                    val all = snap.toObjects(ManagedDevice::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<ManagedDevice> { it.lastActiveAt?.seconds ?: 0L }
                                .thenByDescending { it.status == DeviceStatus.ONLINE.name }
                                .thenByDescending { it.paired }
                        )
                    // Keep repeated connections of the same physical device merged into one session,
                    // while NEVER hiding a second distinct device/emulator that is actively online too.
                    val kept = mutableListOf<ManagedDevice>()
                    for (candidate in all) {
                        val key = deviceSessionKey(candidate)
                        val isGenericName = key == "android device" || key == "android emulator"
                        val existingSame = kept.firstOrNull { existing ->
                            deviceSessionKey(existing) == key
                        }
                        if (existingSame == null) {
                            kept.add(candidate)
                        } else {
                            val existingSec = existingSame.lastActiveAt?.seconds ?: 0L
                            val candidateSec = candidate.lastActiveAt?.seconds ?: 0L
                            val bothRecentlyActive = existingSame.status == DeviceStatus.ONLINE.name &&
                                candidate.status == DeviceStatus.ONLINE.name &&
                                kotlin.math.abs(existingSec - candidateSec) <= 180L
                            val distinctIds = existingSame.id != candidate.id
                            if (distinctIds && (bothRecentlyActive || isGenericName)) {
                                // Only collapse duplicate generic emulator/device rows if candidate is stale (> 10 min older)
                                val staleGap = existingSec - candidateSec
                                if (!isGenericName || staleGap <= 600L || candidate.status == DeviceStatus.ONLINE.name) {
                                    kept.add(candidate)
                                }
                            }
                            // Otherwise candidate is an older stale duplicate of the same device name -> merged!
                        }
                    }
                    kept
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    fun observePairings(userId: String): Flow<List<PairingRequest>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/pairings"
        emitAll(
            userDoc(uid).collection("pairings")
                .snapshots()
                .map { snap ->
                    snap.toObjects(PairingRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    fun observeCommands(userId: String): Flow<List<RemoteCommand>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/commands"
        emitAll(
            userDoc(uid).collection("commands")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snap ->
                    snap.toObjects(RemoteCommand::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    fun observeFiles(userId: String): Flow<List<SharedFile>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/files"
        emitAll(
            userDoc(uid).collection("files")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snap ->
                    snap.toObjects(SharedFile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    fun observeSessions(userId: String): Flow<List<RemoteSession>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/sessions"
        emitAll(
            userDoc(uid).collection("sessions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(30)
                .snapshots()
                .map { snap ->
                    snap.toObjects(RemoteSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    fun observeAuditLogs(userId: String): Flow<List<AuditLog>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/audit_logs"
        emitAll(
            userDoc(uid).collection("audit_logs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snap ->
                    snap.toObjects(AuditLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error -> logFlowError(error, OperationType.LIST, path, uid); throw error }
        )
    }

    private fun logFlowError(error: Throwable, op: OperationType, path: String, uid: String) {
        val fsError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsError == null && error is CancellationException) throw error
        val exception = fsError ?: (error as? Exception)
        if (exception != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exception, op, path)
        }
    }

    // --- Profile & 2FA Mutations ---

    suspend fun ensureUserProfile(preferredMode: DeviceRole): Result<Unit> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid)
            val existing = try {
                withTimeoutOrNull(6_000L) { ref.get(Source.SERVER).await() }
                    ?: ref.get().await()
            } catch (_: Exception) {
                ref.get().await()
            }
            val user = auth.currentUser
            val displayName = (user?.displayName?.takeIf { it.isNotBlank() } ?: user?.email?.substringBefore("@") ?: "Owner").take(120)
            val email = user?.email?.take(200) ?: ""
            val updateOnlyMap = mapOf(
                "preferredMode" to preferredMode.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName,
                    "email" to email,
                    "preferredMode" to preferredMode.name,
                    "twoFactorEnabled" to false,
                    "pairingSecretFingerprint" to CryptoManager.getOrCreateDeviceKeyFingerprint(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                try {
                    ref.set(payload).await()
                } catch (setErr: FirebaseFirestoreException) {
                    if (setErr.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        setErr.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
                    ) {
                        ref.update(updateOnlyMap).await()
                    } else {
                        throw setErr
                    }
                }
            } else {
                ref.update(updateOnlyMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun configureTwoFactorPin(enabled: Boolean, pin: String?): Result<Unit> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid)
            val updates = if (enabled) {
                require(!pin.isNullOrBlank() && pin.length in 4..8 && pin.all { it.isDigit() }) {
                    "PIN must be 4 to 8 digits."
                }
                val salt = CryptoManager.generateSaltHex()
                val hash = CryptoManager.hashPinWithSalt(pin, salt)
                mapOf(
                    "twoFactorEnabled" to true,
                    "twoFactorSalt" to salt,
                    "twoFactorPinHash" to hash,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            } else {
                mapOf(
                    "twoFactorEnabled" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            }
            ref.update(updates).await()
            appendAuditLog(
                deviceId = "admin_console",
                deviceName = android.os.Build.MODEL,
                action = if (enabled) "TWO_FACTOR_ENABLED" else "TWO_FACTOR_DISABLED",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = if (enabled) "INFO" else "WARNING",
                details = if (enabled) "Admin 2FA PIN lock configured with salted SHA-256 hash" else "Admin 2FA PIN lock turned off"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Device Enrollment & Telemetry ---

    suspend fun upsertCurrentDevice(
        deviceId: String,
        telemetry: DeviceTelemetrySnapshot,
        paired: Boolean = true,
        status: DeviceStatus = DeviceStatus.ONLINE,
        locationConsent: Boolean? = null,
        cameraConsent: Boolean? = null,
        screenConsent: Boolean? = null,
        clipboardConsent: Boolean? = null,
        cameraActive: Boolean? = null,
        screenSharingActive: Boolean? = null
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val devicesCol = userDoc(uid).collection("devices")
            val ref = devicesCol.document(deviceId)
            path = ref.path
            val snap = try {
                withTimeoutOrNull(6_000L) { ref.get(Source.SERVER).await() }
                    ?: ref.get().await()
            } catch (_: Exception) {
                ref.get().await()
            }

            // Merge & clean up ONLY stale duplicate docs for the exact same physical device name
            // (never delete another phone/emulator that is currently actively ONLINE!)
            val targetKey = deviceSessionKey(telemetry.deviceName, telemetry.model, deviceId)
            val isGenericName = targetKey == "android device" || targetKey == "android emulator"
            var inheritedLocationConsent = false
            var inheritedCameraConsent = false
            var inheritedScreenConsent = false
            var inheritedClipboardConsent = false
            val nowSec = System.currentTimeMillis() / 1000L
            val duplicateDocs = if (isGenericName) {
                emptyList()
            } else {
                try {
                    devicesCol.get().await().documents.filter { doc ->
                        if (doc.id == deviceId) return@filter false
                        val sameName = deviceSessionKey(
                            doc.getString("deviceName").orEmpty(),
                            doc.getString("model").orEmpty(),
                            doc.id
                        ) == targetKey
                        if (!sameName) return@filter false
                        val docStatus = doc.getString("status").orEmpty()
                        val docLastSec = doc.getTimestamp("lastActiveAt")?.seconds ?: 0L
                        val isStale = docStatus != DeviceStatus.ONLINE.name || (nowSec - docLastSec) > 180L
                        val docVersion = doc.getString("appVersion").orEmpty()
                        val isLegacyInstall = docVersion.isBlank() || docVersion == "1.0"
                        isStale || isLegacyInstall
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            duplicateDocs.forEach { dup ->
                if (dup.getBoolean("locationConsent") == true) inheritedLocationConsent = true
                if (dup.getBoolean("cameraConsent") == true) inheritedCameraConsent = true
                if (dup.getBoolean("screenConsent") == true) inheritedScreenConsent = true
                if (dup.getBoolean("clipboardConsent") == true) inheritedClipboardConsent = true
            }

            val baseMap = mutableMapOf<String, Any>(
                "userId" to uid,
                "deviceName" to telemetry.deviceName,
                "model" to telemetry.model,
                "manufacturer" to telemetry.manufacturer,
                "androidVersion" to telemetry.androidVersion,
                "sdkInt" to telemetry.sdkInt,
                "status" to status.name,
                "paired" to paired,
                "batteryPercent" to telemetry.batteryPercent,
                "charging" to telemetry.charging,
                "batteryTempC" to telemetry.batteryTempC,
                "storageAvailableMb" to telemetry.storageAvailableMb,
                "storageTotalMb" to telemetry.storageTotalMb,
                "ramAvailableMb" to telemetry.ramAvailableMb,
                "ramTotalMb" to telemetry.ramTotalMb,
                "networkType" to telemetry.networkType.name,
                "networkDetail" to telemetry.networkDetail,
                "healthScore" to telemetry.healthScore,
                "appVersion" to "2.0",
                "keyFingerprint" to telemetry.keyFingerprint,
                "installedAppsCount" to telemetry.installedAppsCount,
                "installedAppsSummary" to telemetry.installedAppsSummary,
                "lastActiveAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (telemetry.latitude != null && telemetry.longitude != null) {
                baseMap["latitude"] = telemetry.latitude
                baseMap["longitude"] = telemetry.longitude
            }
            if (locationConsent != null) baseMap["locationConsent"] = locationConsent
            else if (inheritedLocationConsent) baseMap["locationConsent"] = true
            if (cameraConsent != null) baseMap["cameraConsent"] = cameraConsent
            else if (inheritedCameraConsent) baseMap["cameraConsent"] = true
            if (screenConsent != null) baseMap["screenConsent"] = screenConsent
            else if (inheritedScreenConsent) baseMap["screenConsent"] = true
            if (clipboardConsent != null) baseMap["clipboardConsent"] = clipboardConsent
            else if (inheritedClipboardConsent) baseMap["clipboardConsent"] = true
            if (cameraActive != null) baseMap["cameraActive"] = cameraActive
            if (screenSharingActive != null) baseMap["screenSharingActive"] = screenSharingActive

            if (!snap.exists()) {
                val createMap = baseMap.toMutableMap().apply {
                    putIfAbsent("locationConsent", inheritedLocationConsent)
                    putIfAbsent("cameraConsent", inheritedCameraConsent)
                    putIfAbsent("screenConsent", inheritedScreenConsent)
                    putIfAbsent("clipboardConsent", inheritedClipboardConsent)
                    putIfAbsent("cameraActive", false)
                    putIfAbsent("screenSharingActive", false)
                    put("createdAt", FieldValue.serverTimestamp())
                }
                try {
                    ref.set(createMap).await()
                    appendAuditLog(
                        deviceId = deviceId,
                        deviceName = telemetry.deviceName,
                        action = if (duplicateDocs.isNotEmpty()) "DEVICE_SESSION_MERGED" else "DEVICE_REGISTERED",
                        actor = auth.currentUser?.displayName ?: "Owner",
                        severity = "INFO",
                        details = if (duplicateDocs.isNotEmpty()) {
                            "Merged ${duplicateDocs.size} previous session(s) into ${telemetry.deviceName}"
                        } else {
                            "Enrolled real hardware telemetry (Android ${telemetry.androidVersion})"
                        }
                    )
                } catch (setErr: FirebaseFirestoreException) {
                    // Server doc already exists with an older createdAt -> update safely without overwriting createdAt!
                    if (setErr.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        setErr.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
                    ) {
                        val updateMap = baseMap.toMutableMap().apply { remove("userId") }
                        ref.update(updateMap).await()
                    } else {
                        throw setErr
                    }
                }
            } else {
                val updateMap = baseMap.toMutableMap().apply { remove("userId") }
                ref.update(updateMap).await()
            }

            // Delete merged stale duplicate docs so Device Manager always displays one session per device
            duplicateDocs.forEach { dup ->
                try {
                    dup.reference.delete().await()
                } catch (_: Exception) {
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun sendDeviceHeartbeat(
        deviceId: String,
        telemetry: DeviceTelemetrySnapshot
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("devices").document(deviceId)
            path = ref.path
            ref.update(
                mapOf(
                    "status" to DeviceStatus.ONLINE.name,
                    "networkType" to telemetry.networkType.name,
                    "networkDetail" to telemetry.networkDetail.take(120),
                    "batteryPercent" to telemetry.batteryPercent,
                    "charging" to telemetry.charging,
                    "lastActiveAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // If device doc doesn't exist yet or transient error, fall back to full upsert on next sync
            upsertCurrentDevice(
                deviceId = deviceId,
                telemetry = telemetry,
                paired = true,
                status = DeviceStatus.ONLINE
            )
        }
    }

    suspend fun resetNetworkChannel() {
        try {
            kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                db.disableNetwork().await()
            }
        } catch (_: Exception) {
        }
        try {
            kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                db.enableNetwork().await()
            }
        } catch (_: Exception) {
        }
    }

    suspend fun ensureNetworkEnabled() {
        try {
            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                db.enableNetwork().await()
            }
        } catch (_: Exception) {
        }
    }

    suspend fun updateDeviceFlags(
        deviceId: String,
        deviceName: String,
        updates: Map<String, Any>,
        auditAction: String? = null,
        auditDetails: String? = null,
        severity: String = "INFO"
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("devices").document(deviceId)
            path = ref.path
            val payload = updates.toMutableMap().apply {
                put("updatedAt", FieldValue.serverTimestamp())
                put("lastActiveAt", FieldValue.serverTimestamp())
            }
            ref.update(payload).await()
            if (auditAction != null && auditDetails != null) {
                appendAuditLog(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    action = auditAction,
                    actor = auth.currentUser?.displayName ?: "Owner",
                    severity = severity,
                    details = auditDetails
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Pairing Requests ---

    suspend fun createPairingCode(deviceName: String, deviceModel: String, targetDeviceId: String = ""): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/pairings"
        return try {
            val uid = requireUserId()
            val code = CryptoManager.generatePairingCode(6)
            val ref = userDoc(uid).collection("pairings").document()
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "code" to code,
                "deviceName" to deviceName.trim().ifBlank { "New Android Device" }.take(100),
                "deviceModel" to deviceModel.trim().take(100),
                "targetDeviceId" to targetDeviceId.take(128),
                "status" to "PENDING",
                "requestedBy" to (auth.currentUser?.displayName ?: "Owner").take(120),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            appendAuditLog(
                deviceId = targetDeviceId.ifBlank { ref.id },
                deviceName = deviceName.ifBlank { "Pending Device" },
                action = "PAIRING_CREATED",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "INFO",
                details = "Generated pairing approval code $code"
            )
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePairingStatus(pairing: PairingRequest, newStatus: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/pairings/${pairing.id}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("pairings").document(pairing.id)
            path = ref.path
            ref.update(
                mapOf(
                    "status" to newStatus,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            if (newStatus == "APPROVED" && pairing.targetDeviceId.isNotBlank()) {
                try {
                    userDoc(uid).collection("devices").document(pairing.targetDeviceId)
                        .update(
                            mapOf(
                                "paired" to true,
                                "status" to DeviceStatus.ONLINE.name,
                                "updatedAt" to FieldValue.serverTimestamp(),
                                "lastActiveAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                } catch (_: Exception) {
                }
            }
            appendAuditLog(
                deviceId = pairing.targetDeviceId.ifBlank { pairing.id },
                deviceName = pairing.deviceName,
                action = "PAIRING_$newStatus",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = if (newStatus == "REVOKED" || newStatus == "REJECTED") "WARNING" else "INFO",
                details = "Pairing code ${pairing.code} marked $newStatus"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun verifyAndApprovePairingCode(code: String, deviceId: String, deviceName: String, model: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/pairings"
        return try {
            val uid = requireUserId()
            ensureNetworkEnabled()
            val normalized = code.uppercase().filter { it.isLetterOrDigit() }
            require(normalized.length in 6..12) { "Enter a valid 6-character pairing code." }
            val pairingsRef = userDoc(uid).collection("pairings").whereEqualTo("code", normalized)
            val query = try {
                withTimeoutOrNull(10_000L) { pairingsRef.get(Source.SERVER).await() }
                    ?: pairingsRef.get().await()
            } catch (_: Exception) {
                pairingsRef.get().await()
            }
            val match = query.documents.firstOrNull { it.getString("status") == "PENDING" }
            if (match == null) {
                val existingAny = query.documents.firstOrNull()
                val msg = if (existingAny != null) {
                    val status = existingAny.getString("status").orEmpty()
                    "Code $normalized is already $status. Generate a new code in the Admin Panel."
                } else {
                    "Code $normalized not found on this Google account. Ensure both phones use the exact same Gmail."
                }
                return Result.failure(IllegalArgumentException(msg))
            }
            path = match.reference.path
            match.reference.update(
                mapOf(
                    "deviceName" to deviceName.ifBlank { "Android Device" }.take(100),
                    "deviceModel" to model.ifBlank { "Android" }.take(100),
                    "targetDeviceId" to deviceId.take(128),
                    "status" to "APPROVED",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAuditLog(
                deviceId = deviceId,
                deviceName = deviceName,
                action = "PAIRING_APPROVED",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "INFO",
                details = "Managed device paired securely using code $normalized"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Remote Commands (AES-256-GCM E2EE option) ---

    suspend fun dispatchCommand(
        targetDeviceId: String,
        targetDeviceName: String,
        type: CommandType,
        plaintextPayload: String,
        encrypt: Boolean = true
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/commands"
        return try {
            val uid = requireUserId()
            require(plaintextPayload.length <= 1400) { "Payload is too large." }
            val ref = userDoc(uid).collection("commands").document()
            path = ref.path
            val payloadMap = mutableMapOf<String, Any>(
                "userId" to uid,
                "targetDeviceId" to targetDeviceId.take(128),
                "targetDeviceName" to targetDeviceName.take(100),
                "type" to type.name,
                "encrypted" to encrypt,
                "status" to if (type.requiresConsentDefault) "AWAITING_CONSENT" else "PENDING",
                "requestedBy" to (auth.currentUser?.displayName ?: "Admin").take(120),
                "requiresConsent" to type.requiresConsentDefault,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (encrypt && plaintextPayload.isNotBlank()) {
                val enc = CryptoManager.encryptForSession(plaintextPayload, uid)
                payloadMap["payload"] = enc.ciphertextBase64.take(2000)
                payloadMap["iv"] = enc.ivBase64
            } else {
                payloadMap["payload"] = plaintextPayload.take(2000)
                payloadMap["encrypted"] = false
            }
            ref.set(payloadMap).await()
            appendAuditLog(
                deviceId = targetDeviceId,
                deviceName = targetDeviceName,
                action = "CMD_${type.name}",
                actor = auth.currentUser?.displayName ?: "Admin",
                severity = if (type == CommandType.DISCONNECT || type == CommandType.CAMERA_REQUEST || type == CommandType.SCREEN_SHARE_REQUEST) "WARNING" else "INFO",
                details = if (encrypt) "Dispatched E2EE command (${type.label})" else "Dispatched command (${type.label})",
                encrypted = encrypt
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun respondToCommand(command: RemoteCommand, status: String, responseMessage: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/commands/${command.id}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("commands").document(command.id)
            path = ref.path
            ref.update(
                mapOf(
                    "status" to status,
                    "responseMessage" to responseMessage.take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAuditLog(
                deviceId = command.targetDeviceId,
                deviceName = command.targetDeviceName,
                action = "CMD_RESULT_$status",
                actor = "Managed Device",
                severity = if (status == "DECLINED" || status == "FAILED") "WARNING" else "INFO",
                details = "${CommandType.fromRaw(command.type).label}: $responseMessage".take(600)
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Shared Files (Authorized SAF / Photo Picker records) ---

    suspend fun registerSharedFile(
        deviceId: String,
        name: String,
        mimeType: String,
        sizeBytes: Long,
        folderPath: String = "/Shared",
        localUri: String = "",
        notes: String = "",
        encrypted: Boolean = false
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/files"
        return try {
            val uid = requireUserId()
            val safeName = name.trim().ifBlank { "shared_item" }.take(200)
            val safeMime = mimeType.trim().ifBlank { "application/octet-stream" }.take(120)
            val ref = userDoc(uid).collection("files").document()
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "deviceId" to deviceId.take(128),
                "name" to safeName,
                "mimeType" to safeMime,
                "category" to FileCategory.fromMime(safeMime).name,
                "sizeBytes" to sizeBytes.coerceAtLeast(0L),
                "folderPath" to folderPath.trim().ifBlank { "/Shared" }.take(240),
                "sha256" to CryptoManager.sha256Hex("$safeName:$sizeBytes:$uid").take(32),
                "status" to "SHARED",
                "localUri" to localUri.take(500),
                "encrypted" to encrypted,
                "notes" to notes.take(4000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).await()
            appendAuditLog(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                action = "FILE_SHARED",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "INFO",
                details = "Authorized file shared: $safeName (${sizeBytes / 1024} KB)"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun replaceIndexedFolderFiles(
        deviceId: String,
        folderPath: String,
        entries: List<com.example.device.IndexedFolderEntry>
    ): Result<Int> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/files"
        return try {
            val uid = requireUserId()
            val filesCol = userDoc(uid).collection("files")
            val oldSnap = filesCol
                .whereEqualTo("deviceId", deviceId)
                .whereEqualTo("status", "INDEXED")
                .get()
                .await()

            val batch = db.batch()
            oldSnap.documents.forEach { doc -> batch.delete(doc.reference) }

            val cleanFolder = folderPath.trim().ifBlank { "/Authorized" }.take(240)
            entries.take(40).forEach { entry ->
                val ref = filesCol.document()
                val safeName = entry.name.trim().ifBlank { "Item" }.take(200)
                val safeMime = entry.mimeType.trim().ifBlank { "application/octet-stream" }.take(120)
                val category = if (entry.isDirectory) "OTHER" else FileCategory.fromMime(safeMime).name
                val docMap = mapOf(
                    "userId" to uid,
                    "deviceId" to deviceId.take(128),
                    "name" to safeName,
                    "mimeType" to safeMime,
                    "category" to category,
                    "sizeBytes" to entry.sizeBytes.coerceAtLeast(0L),
                    "folderPath" to cleanFolder,
                    "sha256" to CryptoManager.sha256Hex("${entry.documentId}:$uid").take(32),
                    "status" to "INDEXED",
                    "localUri" to entry.documentId.take(500),
                    "encrypted" to false,
                    "notes" to (if (entry.isDirectory) "FOLDER" else "FILE"),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(ref, docMap)
            }
            batch.commit().await()
            appendAuditLog(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                action = "FILE_INDEX_SYNCED",
                actor = "Managed Device",
                severity = "INFO",
                details = "Synced ${entries.size} item(s) from $cleanFolder"
            )
            Result.success(entries.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateFileMetadata(file: SharedFile, newName: String? = null, newFolder: String? = null, status: String? = null): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/files/${file.id}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("files").document(file.id)
            path = ref.path
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (!newName.isNullOrBlank()) updates["name"] = newName.trim().take(200)
            if (!newFolder.isNullOrBlank()) updates["folderPath"] = newFolder.trim().take(240)
            if (!status.isNullOrBlank()) updates["status"] = status
            ref.update(updates).await()
            appendAuditLog(
                deviceId = file.deviceId,
                deviceName = android.os.Build.MODEL,
                action = "FILE_${status ?: "UPDATED"}",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "INFO",
                details = "Updated file ${file.name} -> ${newName ?: file.name} (${newFolder ?: file.folderPath})"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteSharedFile(file: SharedFile): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/files/${file.id}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("files").document(file.id)
            path = ref.path
            ref.delete().await()
            appendAuditLog(
                deviceId = file.deviceId,
                deviceName = android.os.Build.MODEL,
                action = "FILE_DELETED",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "WARNING",
                details = "Removed shared file record: ${file.name}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Camera / Screen Sharing Signaling Sessions ---

    suspend fun createSession(deviceId: String, kind: String, cameraFacing: String, state: String): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document()
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "deviceId" to deviceId.take(128),
                "kind" to kind,
                "cameraFacing" to cameraFacing,
                "state" to state,
                "sdpOffer" to "guardlink-webrtc-v1:kind=$kind:facing=$cameraFacing",
                "encryptionTag" to "AES-256-GCM",
                "recording" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).await()
            appendAuditLog(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                action = "SESSION_${kind}_$state",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = "WARNING",
                details = "WebRTC signaling session created for $kind ($cameraFacing)"
            )
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSessionState(sessionId: String, deviceId: String, state: String, cameraFacing: String? = null): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            path = ref.path
            val updates = mutableMapOf<String, Any>(
                "state" to state,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cameraFacing != null) updates["cameraFacing"] = cameraFacing
            ref.update(updates).await()
            appendAuditLog(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                action = "SESSION_$state",
                actor = auth.currentUser?.displayName ?: "Owner",
                severity = if (state == "ACTIVE") "WARNING" else "INFO",
                details = "Session $sessionId transitioned to $state"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertActiveCameraSession(deviceId: String, cameraFacing: String): Result<String> {
        val sessionId = "cam_$deviceId"
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            path = ref.path
            val exists = try { ref.get().await().exists() } catch (_: Exception) { false }
            if (exists) {
                ref.update(
                    mapOf(
                        "cameraFacing" to cameraFacing,
                        "state" to "ACTIVE",
                        "liveFrame" to "",
                        "liveFrameSeq" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "deviceId" to deviceId.take(128),
                        "kind" to "CAMERA",
                        "cameraFacing" to cameraFacing,
                        "state" to "ACTIVE",
                        "sdpOffer" to "devicepulse-live-v1:kind=CAMERA:facing=$cameraFacing",
                        "encryptionTag" to "AES-256-GCM",
                        "liveFrame" to "",
                        "liveFrameSeq" to 0L,
                        "recording" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishLiveCameraFrame(
        deviceId: String,
        cameraFacing: String,
        encryptedFrame: String,
        seq: Long
    ): Result<Unit> {
        if (encryptedFrame.length > 175_000) {
            return Result.failure(IllegalArgumentException("Frame too large"))
        }
        val sessionId = "cam_$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            ref.update(
                mapOf(
                    "cameraFacing" to cameraFacing,
                    "state" to "ACTIVE",
                    "liveFrame" to encryptedFrame,
                    "liveFrameSeq" to seq,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // If doc wasn't created yet, fall back to upsert once
            try {
                upsertActiveCameraSession(deviceId, cameraFacing)
                Result.success(Unit)
            } catch (err: Exception) {
                Result.failure(err)
            }
        }
    }

    suspend fun stopCameraSessionDoc(deviceId: String): Result<Unit> {
        val sessionId = "cam_$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            ref.update(
                mapOf(
                    "state" to "STOPPED",
                    "liveFrame" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success(Unit)
        }
    }

    suspend fun upsertActiveScreenSession(deviceId: String): Result<String> {
        val sessionId = "screen_$deviceId"
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            path = ref.path
            val exists = try { ref.get().await().exists() } catch (_: Exception) { false }
            if (exists) {
                ref.update(
                    mapOf(
                        "cameraFacing" to "NONE",
                        "state" to "ACTIVE",
                        "liveFrame" to "",
                        "liveFrameSeq" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "deviceId" to deviceId.take(128),
                        "kind" to "SCREEN",
                        "cameraFacing" to "NONE",
                        "state" to "ACTIVE",
                        "sdpOffer" to "devicepulse-live-v1:kind=SCREEN",
                        "encryptionTag" to "AES-256-GCM",
                        "liveFrame" to "",
                        "liveFrameSeq" to 0L,
                        "recording" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishLiveScreenFrame(
        deviceId: String,
        encryptedFrame: String,
        seq: Long
    ): Result<Unit> {
        if (encryptedFrame.length > 690_000) {
            return Result.failure(IllegalArgumentException("Screen frame too large"))
        }
        val sessionId = "screen_$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            ref.update(
                mapOf(
                    "state" to "ACTIVE",
                    "liveFrame" to encryptedFrame,
                    "liveFrameSeq" to seq,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            try {
                upsertActiveScreenSession(deviceId)
                Result.success(Unit)
            } catch (err: Exception) {
                Result.failure(err)
            }
        }
    }

    suspend fun stopScreenSessionDoc(deviceId: String): Result<Unit> {
        val sessionId = "screen_$deviceId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            ref.update(
                mapOf(
                    "state" to "STOPPED",
                    "liveFrame" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success(Unit)
        }
    }

    suspend fun upsertFileTransferSession(
        sessionId: String,
        deviceId: String,
        metaOffer: String,
        encryptedBytesPacked: String,
        seq: Long,
        state: String = "ACTIVE"
    ): Result<Unit> {
        if (encryptedBytesPacked.length > 695_000) {
            return Result.failure(IllegalArgumentException("Encrypted payload exceeds relay limit"))
        }
        val safeState = if (state in listOf("REQUESTED", "CONSENT_GRANTED", "ACTIVE", "STOPPED", "DECLINED")) {
            state
        } else {
            "ACTIVE"
        }
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            path = ref.path
            val exists = try { ref.get().await().exists() } catch (_: Exception) { false }
            if (exists) {
                ref.update(
                    mapOf(
                        "state" to safeState,
                        "sdpOffer" to metaOffer.take(7900),
                        "encryptionTag" to "AES-256-GCM",
                        "liveFrame" to encryptedBytesPacked,
                        "liveFrameSeq" to seq.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "deviceId" to deviceId.take(128),
                        "kind" to "FILE",
                        "cameraFacing" to "NONE",
                        "state" to safeState,
                        "sdpOffer" to metaOffer.take(7900),
                        "encryptionTag" to "AES-256-GCM",
                        "liveFrame" to encryptedBytesPacked,
                        "liveFrameSeq" to seq.coerceAtLeast(0L),
                        "recording" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun getFileTransferSession(sessionId: String): Result<RemoteSession?> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("sessions").document(sessionId)
            path = ref.path
            val snap = ref.get().await()
            Result.success(snap.toObject(RemoteSession::class.java))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    // --- Append-only Audit Log ---

    suspend fun appendAuditLog(
        deviceId: String,
        deviceName: String,
        action: String,
        actor: String,
        severity: String,
        details: String,
        encrypted: Boolean = false
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/audit_logs"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("audit_logs").document()
            path = ref.path
            val payload = mapOf(
                "userId" to uid,
                "deviceId" to deviceId.ifBlank { "system" }.take(128),
                "deviceName" to deviceName.take(100),
                "action" to action.take(120),
                "actor" to actor.ifBlank { "Owner" }.take(120),
                "severity" to if (severity in listOf("INFO", "WARNING", "CRITICAL")) severity else "INFO",
                "details" to details.take(600),
                "encrypted" to encrypted,
                "createdAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }
}
