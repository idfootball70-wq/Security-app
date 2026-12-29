package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppPreferences
import com.example.data.local.PersistentPairingState
import com.example.data.local.SharedFolderAccess
import com.example.data.model.AuditLog
import com.example.data.model.CommandType
import com.example.data.model.DeviceRole
import com.example.data.model.DeviceStatus
import com.example.data.model.ManagedDevice
import com.example.data.model.displayName
import com.example.data.model.PairingRequest
import com.example.data.model.RemoteCommand
import com.example.data.model.RemoteSession
import com.example.data.model.SharedFile
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.repository.GuardLinkRepository
import com.example.device.DeviceTelemetryCollector
import com.example.device.LiveNetworkStatus
import com.example.device.NetworkMonitor
import com.example.device.RemoteActionExecutor
import com.example.device.RemoteFileTransferHelper
import com.example.device.SafFolderBrowser
import com.example.device.SafFolderSyncHelper
import com.example.security.CryptoManager
import com.example.service.GuardLinkForegroundService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class GuardLinkViewModel(
    private val appContext: Context,
    private val repository: GuardLinkRepository,
    private val prefs: AppPreferences,
    private val telemetryCollector: DeviceTelemetryCollector,
    private val networkMonitor: NetworkMonitor,
    val currentUserId: String,
    val ownerEmail: String
) : ViewModel() {

    private val _localDeviceId = MutableStateFlow("")
    val localDeviceId: StateFlow<String> = _localDeviceId.asStateFlow()

    private val _selectedMode = MutableStateFlow<DeviceRole?>(null)
    val selectedMode: StateFlow<DeviceRole?> = _selectedMode.asStateFlow()

    private val _isAdminPinUnlocked = MutableStateFlow(false)
    val isAdminPinUnlocked: StateFlow<Boolean> = _isAdminPinUnlocked.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val _activeIncomingCommand = MutableStateFlow<RemoteCommand?>(null)
    val activeIncomingCommand: StateFlow<RemoteCommand?> = _activeIncomingCommand.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isAlertSoundPlaying = MutableStateFlow(false)
    val isAlertSoundPlaying: StateFlow<Boolean> = _isAlertSoundPlaying.asStateFlow()

    private val _remoteCameraRequestFacing = MutableStateFlow<String?>(null)
    val remoteCameraRequestFacing: StateFlow<String?> = _remoteCameraRequestFacing.asStateFlow()

    private val _remoteScreenShareRequest = MutableStateFlow(false)
    val remoteScreenShareRequest: StateFlow<Boolean> = _remoteScreenShareRequest.asStateFlow()

    private val _pairingBusy = MutableStateFlow(false)
    val pairingBusy: StateFlow<Boolean> = _pairingBusy.asStateFlow()

    private val _pairingFeedback = MutableStateFlow<Pair<Boolean, String>?>(null)
    val pairingFeedback: StateFlow<Pair<Boolean, String>?> = _pairingFeedback.asStateFlow()

    private val handledCommandIds = mutableSetOf<String>()
    private val isUploadingFrame = AtomicBoolean(false)
    private var lastAutoSyncAtMs = 0L
    private var vmWasConnected = false
    private var vmLastNetworkKind = com.example.data.model.NetworkKind.OFFLINE

    val darkTheme: StateFlow<Boolean> = prefs.darkThemeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = true
    )

    val pairingState: StateFlow<PersistentPairingState> = prefs.persistentPairingFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = PersistentPairingState()
    )

    val trustedCommandTypes: StateFlow<Set<String>> = prefs.trustedCommandTypesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = emptySet()
    )

    val monitoringNotificationsEnabled: StateFlow<Boolean> = prefs.monitoringNotificationsEnabledFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = true
    )

    val sharedFolder: StateFlow<SharedFolderAccess> = prefs.sharedFolderFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = SharedFolderAccess()
    )

    val sharedFolders: StateFlow<List<SharedFolderAccess>> = prefs.sharedFoldersFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = emptyList()
    )

    val networkStatus: StateFlow<LiveNetworkStatus> = networkMonitor.observeNetworkStatus().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = networkMonitor.currentStatus()
    )

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error -> handleStreamError("profile", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val devicesState: StateFlow<UiState<List<ManagedDevice>>> = repository.observeDevices(currentUserId)
        .map<List<ManagedDevice>, UiState<List<ManagedDevice>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("devices", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val pairingsState: StateFlow<UiState<List<PairingRequest>>> = repository.observePairings(currentUserId)
        .map<List<PairingRequest>, UiState<List<PairingRequest>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("pairings", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val commandsState: StateFlow<UiState<List<RemoteCommand>>> = repository.observeCommands(currentUserId)
        .map<List<RemoteCommand>, UiState<List<RemoteCommand>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("commands", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, UiState.Loading)

    val filesState: StateFlow<UiState<List<SharedFile>>> = repository.observeFiles(currentUserId)
        .map<List<SharedFile>, UiState<List<SharedFile>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("files", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val sessionsState: StateFlow<UiState<List<RemoteSession>>> = repository.observeSessions(currentUserId)
        .map<List<RemoteSession>, UiState<List<RemoteSession>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("sessions", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val auditLogsState: StateFlow<UiState<List<AuditLog>>> = repository.observeAuditLogs(currentUserId)
        .map<List<AuditLog>, UiState<List<AuditLog>>> { UiState.Success(it) }
        .catch { error -> handleStreamError("audit_logs", error) { emit(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    init {
        viewModelScope.launch {
            val id = prefs.getOrCreateDeviceId()
            _localDeviceId.value = id
            val storedPairing = prefs.persistentPairingFlow.first()
            // Automatically bind this device permanently to the signed-in Gmail account on first auth
            if (storedPairing.autoReconnectEnabled && (!storedPairing.permanentlyPaired || storedPairing.pairedOwnerUid != currentUserId)) {
                prefs.markPermanentlyPaired(currentUserId, ownerEmail)
            }
            prefs.operatingModeFlow.collect { stored ->
                if (_selectedMode.value == null && stored != null) {
                    val role = DeviceRole.fromRaw(stored)
                    _selectedMode.value = role
                    if (role == DeviceRole.MANAGED && prefs.monitoringNotificationsEnabledFlow.first()) {
                        GuardLinkForegroundService.startMonitor(appContext, "DevicePulse Managed Device Active")
                    }
                    val latestPairing = prefs.persistentPairingFlow.first()
                    if (latestPairing.autoReconnectEnabled && networkMonitor.currentStatus().connected) {
                        val now = System.currentTimeMillis()
                        if (now - lastAutoSyncAtMs >= AUTO_SYNC_DEBOUNCE_MS) {
                            lastAutoSyncAtMs = now
                            syncCurrentDeviceTelemetry(
                                includeLocation = false,
                                silent = true,
                                ensureGmailPairing = true
                            )
                        }
                    }
                }
            }
        }
        // Auto-pair & auto-reconnect whenever Wi-Fi or Mobile Data connects or switches transport
        viewModelScope.launch {
            networkStatus.collect { net ->
                val transportChanged = vmWasConnected && net.connected && vmLastNetworkKind != net.kind
                val recoveredFromOffline = !vmWasConnected && net.connected
                vmWasConnected = net.connected
                vmLastNetworkKind = net.kind

                if (!net.connected) return@collect
                if (transportChanged) {
                    repository.resetNetworkChannel()
                } else if (recoveredFromOffline) {
                    repository.ensureNetworkEnabled()
                }
                val stored = prefs.persistentPairingFlow.first()
                if (!stored.autoReconnectEnabled) return@collect
                val now = System.currentTimeMillis()
                if (now - lastAutoSyncAtMs < AUTO_SYNC_DEBOUNCE_MS && !transportChanged && !recoveredFromOffline) return@collect
                if (_selectedMode.value != null) {
                    lastAutoSyncAtMs = now
                    syncCurrentDeviceTelemetry(
                        includeLocation = false,
                        silent = true,
                        ensureGmailPairing = true
                    )
                }
            }
        }
        viewModelScope.launch {
            commandsState.collect { state ->
                if (state is UiState.Success && _selectedMode.value == DeviceRole.MANAGED) {
                    val myId = _localDeviceId.value
                    val nextPending = state.data.firstOrNull { cmd ->
                        cmd.targetDeviceId == myId &&
                            cmd.id !in handledCommandIds &&
                            !GuardLinkForegroundService.isCommandClaimed(cmd.id) &&
                            (cmd.status == "PENDING" || cmd.status == "AWAITING_CONSENT")
                    }
                    if (nextPending != null) {
                        val trusted = prefs.trustedCommandTypesFlow.first()
                        val folderAlreadyGranted = (nextPending.type == CommandType.FILE_LIST_REQUEST.name ||
                            nextPending.type == CommandType.FILE_TRANSFER.name) &&
                            prefs.sharedFoldersFlow.first().isNotEmpty()
                        if (nextPending.type in trusted || folderAlreadyGranted) {
                            if (GuardLinkForegroundService.claimCommand(nextPending.id)) {
                                acceptIncomingCommand(
                                    context = appContext,
                                    command = nextPending,
                                    rememberAlways = false,
                                    autoApproved = true
                                )
                            }
                        } else {
                            _activeIncomingCommand.value = nextPending
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            GuardLinkForegroundService.notificationStopEvents.collect {
                val deviceId = _localDeviceId.value
                val hadCamera = _remoteCameraRequestFacing.value != null
                _remoteCameraRequestFacing.value = null
                _remoteScreenShareRequest.value = false
                if (deviceId.isNotBlank()) {
                    if (hadCamera) {
                        repository.stopCameraSessionDoc(deviceId)
                    }
                    repository.stopScreenSessionDoc(deviceId)
                    repository.updateDeviceFlags(
                        deviceId = deviceId,
                        deviceName = android.os.Build.MODEL,
                        updates = mapOf(
                            "cameraActive" to false,
                            "screenSharingActive" to false
                        ),
                        auditAction = "SESSION_STOPPED_FROM_NOTIFICATION",
                        auditDetails = "Active session stopped via status bar notification",
                        severity = "INFO"
                    )
                }
                _events.tryEmit("Active session stopped from notification")
            }
        }
    }

    private suspend fun handleStreamError(
        tag: String,
        error: Throwable,
        emitter: suspend (UiState.Error) -> Unit
    ) {
        val fsError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsError == null && error is CancellationException) throw error
        val root = fsError ?: error
        Log.w(TAG, "Stream error on $tag", root)
        emitter(UiState.Error(root.message ?: "Unable to sync $tag"))
    }

    fun selectMode(role: DeviceRole) {
        viewModelScope.launch {
            _selectedMode.value = role
            prefs.setOperatingMode(role.name)
            prefs.markPermanentlyPaired(currentUserId, ownerEmail)
            if (role == DeviceRole.MANAGED && prefs.monitoringNotificationsEnabledFlow.first()) {
                GuardLinkForegroundService.startMonitor(appContext, "DevicePulse Managed Device Active")
            } else if (role == DeviceRole.ADMIN) {
                GuardLinkForegroundService.stopIfIdleMonitor(appContext)
            }
            repository.ensureUserProfile(role)
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to save profile mode") }
            syncCurrentDeviceTelemetry(includeLocation = false, silent = false, ensureGmailPairing = true)
        }
    }

    fun toggleAutoReconnect(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoReconnectEnabled(enabled)
            if (enabled) {
                prefs.markPermanentlyPaired(currentUserId, ownerEmail)
                syncCurrentDeviceTelemetry(includeLocation = false, silent = false, ensureGmailPairing = true)
                _events.tryEmit("Auto-reconnect enabled for Wi-Fi & Mobile Data")
            } else {
                _events.tryEmit("Auto-reconnect paused")
            }
        }
    }

    fun toggleMonitoringNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setMonitoringNotificationsEnabled(enabled)
            if (enabled) {
                val active = GuardLinkForegroundService.sessionState.value
                if (!active.cameraActive && !active.screenSharingActive) {
                    GuardLinkForegroundService.startMonitor(appContext, "DevicePulse Managed Device Active")
                }
                _events.tryEmit("Monitoring notifications turned ON")
            } else {
                GuardLinkForegroundService.stopIfIdleMonitor(appContext)
                _events.tryEmit("Monitoring notifications turned OFF (active camera/screen notices stay on)")
            }
        }
    }

    fun switchMode() {
        viewModelScope.launch {
            _selectedMode.value = null
            _isAdminPinUnlocked.value = false
            GuardLinkForegroundService.stopIfIdleMonitor(appContext)
            prefs.clearOperatingMode()
        }
    }

    fun unlockAdminWithPin(pin: String, profile: UserProfile?): Boolean {
        if (profile == null || !profile.twoFactorEnabled) {
            _isAdminPinUnlocked.value = true
            return true
        }
        val ok = CryptoManager.verifyPin(pin, profile.twoFactorSalt, profile.twoFactorPinHash)
        if (ok) _isAdminPinUnlocked.value = true
        return ok
    }

    fun toggleDarkTheme(enabled: Boolean) {
        viewModelScope.launch { prefs.setDarkTheme(enabled) }
    }

    fun syncCurrentDeviceTelemetry(
        includeLocation: Boolean = false,
        cameraActive: Boolean? = null,
        screenSharingActive: Boolean? = null,
        silent: Boolean = false,
        ensureGmailPairing: Boolean = true
    ) {
        viewModelScope.launch {
            val deviceId = _localDeviceId.value.ifBlank { prefs.getOrCreateDeviceId().also { _localDeviceId.value = it } }
            if (!silent) _isSyncing.value = true
            val coords = if (includeLocation) telemetryCollector.fetchCurrentLocationOrNull() else null
            val snapshot = telemetryCollector.collect(
                includeLocation = coords != null,
                lat = coords?.first,
                lng = coords?.second
            )
            if (ensureGmailPairing) {
                prefs.markPermanentlyPaired(currentUserId, ownerEmail)
            }
            val result = repository.upsertCurrentDevice(
                deviceId = deviceId,
                telemetry = snapshot,
                paired = true,
                status = DeviceStatus.ONLINE,
                locationConsent = if (coords != null) true else null,
                cameraActive = cameraActive,
                screenSharingActive = screenSharingActive
            )
            if (!silent) _isSyncing.value = false
            if (!silent) {
                result.onSuccess {
                    _events.tryEmit("Synced via ${snapshot.networkType.name} • ${snapshot.batteryPercent}% battery")
                }.onFailure {
                    _events.tryEmit(it.localizedMessage ?: "Telemetry sync failed")
                }
            }
        }
    }

    fun updateConsentFlag(field: String, enabled: Boolean) {
        viewModelScope.launch {
            val deviceId = _localDeviceId.value.ifBlank { return@launch }
            val name = android.os.Build.MODEL
            repository.updateDeviceFlags(
                deviceId = deviceId,
                deviceName = name,
                updates = mapOf(field to enabled),
                auditAction = if (enabled) "CONSENT_GRANTED_${field.uppercase()}" else "CONSENT_REVOKED_${field.uppercase()}",
                auditDetails = "${field} set to $enabled by device user",
                severity = if (enabled) "INFO" else "WARNING"
            ).onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to update consent") }
        }
    }

    fun disconnectDevice(context: Context, device: ManagedDevice) {
        viewModelScope.launch {
            if (device.id == _localDeviceId.value) {
                prefs.clearPairingOnManualDisconnect()
            }
            GuardLinkForegroundService.stop(context)
            RemoteActionExecutor.stopAlertSound()
            _isAlertSoundPlaying.value = false
            repository.updateDeviceFlags(
                deviceId = device.id,
                deviceName = device.deviceName,
                updates = mapOf(
                    "status" to DeviceStatus.DISCONNECTED.name,
                    "paired" to false,
                    "cameraActive" to false,
                    "screenSharingActive" to false
                ),
                auditAction = "DEVICE_DISCONNECTED",
                auditDetails = "Device disconnected and auto-reconnect paused by user",
                severity = "CRITICAL"
            ).onSuccess {
                _events.tryEmit("${device.displayName()} disconnected")
            }.onFailure {
                _events.tryEmit(it.localizedMessage ?: "Disconnect failed")
            }
        }
    }

    fun reconnectCurrentDevice() {
        syncCurrentDeviceTelemetry(includeLocation = false)
    }

    fun createPairingCode(deviceName: String, deviceModel: String) {
        viewModelScope.launch {
            repository.createPairingCode(deviceName, deviceModel)
                .onSuccess { code -> _events.tryEmit("Pairing code generated: $code") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to create pairing code") }
        }
    }

    fun updatePairingStatus(pairing: PairingRequest, newStatus: String) {
        viewModelScope.launch {
            repository.updatePairingStatus(pairing, newStatus)
                .onSuccess { _events.tryEmit("Pairing ${newStatus.lowercase()}") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Update failed") }
        }
    }

    fun clearPairingFeedback() {
        _pairingFeedback.value = null
    }

    fun verifyPairingCodeOnManagedDevice(code: String) {
        if (_pairingBusy.value) return
        viewModelScope.launch {
            _pairingBusy.value = true
            _pairingFeedback.value = null
            try {
                val deviceId = _localDeviceId.value.ifBlank { prefs.getOrCreateDeviceId().also { _localDeviceId.value = it } }
                val snap = telemetryCollector.collect()
                val pairResult = repository.verifyAndApprovePairingCode(code, deviceId, snap.deviceName, snap.model)
                pairResult.onSuccess {
                    prefs.markPermanentlyPaired(currentUserId, ownerEmail)
                    val enrollResult = repository.upsertCurrentDevice(
                        deviceId = deviceId,
                        telemetry = snap,
                        paired = true,
                        status = DeviceStatus.ONLINE
                    )
                    if (prefs.monitoringNotificationsEnabledFlow.first()) {
                        GuardLinkForegroundService.startMonitor(appContext, "DevicePulse Managed Device Active")
                    }
                    enrollResult.onSuccess {
                        _pairingFeedback.value = true to "Paired with Admin Panel (${snap.deviceName})"
                        _events.tryEmit("Device paired with Admin Panel")
                    }.onFailure { enrollErr ->
                        val msg = enrollErr.localizedMessage ?: "Code approved, but device sync failed. Tap Sync Now."
                        _pairingFeedback.value = false to msg
                        _events.tryEmit(msg)
                    }
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "Pairing failed"
                    _pairingFeedback.value = false to msg
                    _events.tryEmit(msg)
                }
            } finally {
                _pairingBusy.value = false
            }
        }
    }

    fun dispatchCommand(
        targetDevice: ManagedDevice,
        type: CommandType,
        payload: String,
        encrypt: Boolean = true
    ) {
        val friendlyName = targetDevice.displayName()
        val isSelfAdminTarget = targetDevice.id == _localDeviceId.value && _selectedMode.value == DeviceRole.ADMIN
        viewModelScope.launch {
            repository.dispatchCommand(
                targetDeviceId = targetDevice.id,
                targetDeviceName = friendlyName,
                type = type,
                plaintextPayload = payload,
                encrypt = encrypt
            ).onSuccess {
                val msg = if (isSelfAdminTarget) {
                    "${type.label} queued for this device. Pair a second phone in Managed Mode to trigger it remotely."
                } else {
                    "${type.label} sent to $friendlyName"
                }
                _events.tryEmit(msg)
            }.onFailure {
                _events.tryEmit(it.localizedMessage ?: "Failed to send command")
            }
        }
    }

    fun decryptCommandPayload(command: RemoteCommand): String {
        return if (command.encrypted && command.iv.isNotBlank()) {
            CryptoManager.decryptForSession(command.payload, command.iv, currentUserId)
        } else {
            command.payload
        }
    }

    fun acceptIncomingCommand(
        context: Context,
        command: RemoteCommand,
        rememberAlways: Boolean = false,
        autoApproved: Boolean = false
    ) {
        handledCommandIds.add(command.id)
        if (_activeIncomingCommand.value?.id == command.id) {
            _activeIncomingCommand.value = null
        }
        val type = CommandType.fromRaw(command.type)
        val payload = decryptCommandPayload(command)
        viewModelScope.launch {
            if (rememberAlways) {
                prefs.trustCommandType(command.type)
            }
            val message = when (type) {
                CommandType.ALERT_SOUND -> {
                    val ok = RemoteActionExecutor.playAlertSound(context)
                    _isAlertSoundPlaying.value = ok
                    if (ok) "Alert sound triggered" else "Could not play sound"
                }
                CommandType.NOTIFICATION -> {
                    RemoteActionExecutor.showRemoteNotification(context, "DevicePulse Admin Alert", payload.ifBlank { "Ping from Admin Panel" })
                    "Notification displayed"
                }
                CommandType.TEXT_TRANSFER -> {
                    RemoteActionExecutor.showRemoteNotification(context, "Secure Message Received", payload)
                    "Message received: ${payload.take(60)}"
                }
                CommandType.CLIPBOARD_SHARE -> {
                    if (payload.isNotBlank()) {
                        RemoteActionExecutor.writeClipboard(context, payload)
                        "Clipboard updated from Admin"
                    } else {
                        val text = RemoteActionExecutor.readClipboardIfPermitted(context)
                        "Clipboard shared (${text?.length ?: 0} chars)"
                    }
                }
                CommandType.OPEN_SETTINGS -> {
                    val opened = RemoteActionExecutor.openDeviceSettings(context, payload)
                    if (opened) "Opened $payload settings" else "Failed to open settings"
                }
                CommandType.REFRESH_TELEMETRY -> {
                    syncCurrentDeviceTelemetry(includeLocation = false, silent = true)
                    "Telemetry refreshed"
                }
                CommandType.LOCK_GUIDE -> {
                    if (RemoteActionExecutor.lockDeviceIfAdmin(context)) {
                        "Device locked via DevicePolicyManager"
                    } else {
                        RemoteActionExecutor.openDeviceSettings(context, "SECURITY")
                        "Opened Security Settings (Device Admin not enabled)"
                    }
                }
                CommandType.DISCONNECT -> {
                    GuardLinkForegroundService.stop(context)
                    RemoteActionExecutor.stopAlertSound()
                    _isAlertSoundPlaying.value = false
                    repository.updateDeviceFlags(
                        deviceId = _localDeviceId.value,
                        deviceName = android.os.Build.MODEL,
                        updates = mapOf("status" to DeviceStatus.DISCONNECTED.name, "paired" to false, "cameraActive" to false, "screenSharingActive" to false)
                    )
                    "Disconnected by owner"
                }
                CommandType.CAMERA_REQUEST -> {
                    val requestedFacing = if (payload.equals("FRONT", ignoreCase = true)) "FRONT" else "BACK"
                    _remoteCameraRequestFacing.value = requestedFacing
                    val myId = _localDeviceId.value
                    if (myId.isNotBlank()) {
                        repository.upsertActiveCameraSession(myId, requestedFacing)
                        val hasCamPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.CAMERA
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasCamPerm) {
                            GuardLinkForegroundService.startCameraStream(context, currentUserId, myId, requestedFacing)
                            repository.updateDeviceFlags(
                                deviceId = myId,
                                deviceName = android.os.Build.MODEL,
                                updates = mapOf("cameraActive" to true, "cameraConsent" to true)
                            )
                        }
                    }
                    "Live $requestedFacing camera stream started"
                }
                CommandType.CAMERA_STOP -> {
                    _remoteCameraRequestFacing.value = null
                    GuardLinkForegroundService.stopCameraStream(context)
                    val myId = _localDeviceId.value
                    if (myId.isNotBlank()) {
                        repository.stopCameraSessionDoc(myId)
                    }
                    repository.updateDeviceFlags(
                        deviceId = myId,
                        deviceName = android.os.Build.MODEL,
                        updates = mapOf("cameraActive" to false)
                    )
                    "Camera stream stopped"
                }
                CommandType.SCREEN_SHARE_REQUEST -> {
                    val alreadyLive = GuardLinkForegroundService.sessionState.value.screenSharingActive
                    val myId = _localDeviceId.value
                    if (myId.isNotBlank()) {
                        repository.updateDeviceFlags(
                            deviceId = myId,
                            deviceName = android.os.Build.MODEL,
                            updates = mapOf("screenConsent" to true)
                        )
                    }
                    if (alreadyLive) {
                        "Screen sharing is already live"
                    } else {
                        _remoteScreenShareRequest.value = true
                        "Approved — accepting Android screen capture prompt"
                    }
                }
                CommandType.SCREEN_SHARE_STOP -> {
                    _remoteScreenShareRequest.value = false
                    GuardLinkForegroundService.stopScreenCapture(context)
                    val myId = _localDeviceId.value
                    if (myId.isNotBlank()) {
                        repository.stopScreenSessionDoc(myId)
                        repository.updateDeviceFlags(
                            deviceId = myId,
                            deviceName = android.os.Build.MODEL,
                            updates = mapOf("screenSharingActive" to false)
                        )
                    }
                    "Screen share stopped"
                }
                CommandType.FILE_LIST_REQUEST -> {
                    syncAuthorizedFolderFromPayload(context, payload)
                }
                CommandType.FILE_TRANSFER -> {
                    val myId = _localDeviceId.value.ifBlank { prefs.getOrCreateDeviceId() }
                    RemoteFileTransferHelper.handleCommand(
                        context = context,
                        prefs = prefs,
                        repository = repository,
                        ownerUid = currentUserId,
                        deviceId = myId,
                        payload = payload
                    )
                }
                else -> "Approved — open Managed Console for Android OS Screen prompt"
            }
            val auditResponse = if (autoApproved) "$message (auto-allowed)" else message
            repository.respondToCommand(command, "EXECUTED", auditResponse)
            val toast = when {
                rememberAlways -> "$message • Auto-allow saved"
                autoApproved -> "$message (auto-allowed)"
                else -> message
            }
            _events.tryEmit(toast)
        }
    }

    fun consumeRemoteScreenShareRequest() {
        _remoteScreenShareRequest.value = false
    }

    fun toggleScreenShareAutoAllow(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                prefs.trustCommandType(CommandType.SCREEN_SHARE_REQUEST.name)
                updateConsentFlag("screenConsent", true)
                _events.tryEmit("Screen Share auto-allow enabled (Android still asks OS confirmation when starting a new capture)")
            } else {
                prefs.revokeTrustedCommandType(CommandType.SCREEN_SHARE_REQUEST.name)
                updateConsentFlag("screenConsent", false)
                _events.tryEmit("Screen Share auto-allow turned OFF")
            }
        }
    }

    fun revokeTrustedCommandType(commandType: String) {
        viewModelScope.launch {
            prefs.revokeTrustedCommandType(commandType)
            _events.tryEmit("Auto-allow removed for ${CommandType.fromRaw(commandType).label}")
        }
    }

    fun clearAllTrustedCommandTypes() {
        viewModelScope.launch {
            prefs.clearTrustedCommandTypes()
            _events.tryEmit("All auto-allow approvals reset")
        }
    }

    fun saveSharedFolderAccess(uriString: String, displayName: String) {
        viewModelScope.launch {
            prefs.addSharedFolder(uriString, displayName)
            val resultMsg = syncAuthorizedFolderFromPayload(appContext, "")
            _events.tryEmit("Folder added: $displayName • $resultMsg")
        }
    }

    fun removeSharedFolderAccess(uriString: String) {
        viewModelScope.launch {
            try {
                appContext.contentResolver.releasePersistableUriPermission(
                    android.net.Uri.parse(uriString),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            prefs.removeSharedFolder(uriString)
            _events.tryEmit("Folder access removed")
        }
    }

    fun revokeSharedFolderAccess() {
        viewModelScope.launch {
            val all = prefs.sharedFoldersFlow.first()
            all.forEach { folder ->
                try {
                    appContext.contentResolver.releasePersistableUriPermission(
                        android.net.Uri.parse(folder.uri),
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
            }
            prefs.clearSharedFolder()
            _events.tryEmit("All folder access revoked")
        }
    }

    fun saveRemoteTextEdit(
        targetDevice: ManagedDevice,
        packedRef: String,
        folderPath: String,
        newText: String
    ) {
        viewModelScope.launch {
            val rawBytes = newText.toByteArray(Charsets.UTF_8)
            if (rawBytes.size > 450_000) {
                _events.tryEmit("Text too large to save (max 450 KB)")
                return@launch
            }
            val packed = withContext(Dispatchers.Default) {
                CryptoManager.encryptBytesToPacked(rawBytes, currentUserId)
            }
            val seq = System.currentTimeMillis()
            val upsertRes = repository.upsertFileTransferSession(
                sessionId = "write_${targetDevice.id}",
                deviceId = targetDevice.id,
                metaOffer = "WRITE|${rawBytes.size}",
                encryptedBytesPacked = packed,
                seq = seq,
                state = "ACTIVE"
            )
            upsertRes.onSuccess {
                repository.dispatchCommand(
                    targetDeviceId = targetDevice.id,
                    targetDeviceName = targetDevice.displayName(),
                    type = CommandType.FILE_TRANSFER,
                    plaintextPayload = "WRITE_FROM_SESSION|${folderPath.replace("|", "_")}|$packedRef",
                    encrypt = true
                ).onSuccess {
                    _events.tryEmit("Saving edited file to ${targetDevice.displayName()}…")
                }.onFailure { err ->
                    _events.tryEmit(err.localizedMessage ?: "Failed to queue file save")
                }
            }.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Failed to upload file edit")
            }
        }
    }

    private suspend fun syncAuthorizedFolderFromPayload(context: Context, payload: String): String {
        val myId = _localDeviceId.value.ifBlank { prefs.getOrCreateDeviceId() }
        return SafFolderSyncHelper.syncAuthorizedFolders(
            context = context,
            prefs = prefs,
            repository = repository,
            deviceId = myId,
            payload = payload
        )
    }

    fun declineIncomingCommand(command: RemoteCommand) {
        handledCommandIds.add(command.id)
        _activeIncomingCommand.value = null
        viewModelScope.launch {
            repository.respondToCommand(command, "DECLINED", "Declined by device user")
            _events.tryEmit("Command declined")
        }
    }

    fun stopAlertSound() {
        RemoteActionExecutor.stopAlertSound()
        _isAlertSoundPlaying.value = false
    }

    // --- File Manager ---

    fun shareAuthorizedFile(
        name: String,
        mimeType: String,
        sizeBytes: Long,
        folderPath: String = "/Shared",
        localUri: String = "",
        notes: String = "",
        encrypted: Boolean = false
    ) {
        viewModelScope.launch {
            val deviceId = _localDeviceId.value.ifBlank { prefs.getOrCreateDeviceId() }
            repository.registerSharedFile(deviceId, name, mimeType, sizeBytes, folderPath, localUri, notes, encrypted)
                .onSuccess { _events.tryEmit("Shared $name securely") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "File share failed") }
        }
    }

    fun renameFile(file: SharedFile, newName: String) {
        viewModelScope.launch {
            repository.updateFileMetadata(file, newName = newName, status = "RENAMED")
                .onSuccess { _events.tryEmit("Renamed to $newName") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Rename failed") }
        }
    }

    fun moveFile(file: SharedFile, newFolder: String) {
        viewModelScope.launch {
            repository.updateFileMetadata(file, newFolder = newFolder, status = "MOVED")
                .onSuccess { _events.tryEmit("Moved to $newFolder") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Move failed") }
        }
    }

    fun copyFileRecord(file: SharedFile) {
        viewModelScope.launch {
            repository.registerSharedFile(
                deviceId = file.deviceId,
                name = "Copy of ${file.name}",
                mimeType = file.mimeType,
                sizeBytes = file.sizeBytes,
                folderPath = file.folderPath,
                localUri = file.localUri,
                notes = file.notes,
                encrypted = file.encrypted
            ).onSuccess { _events.tryEmit("Copied ${file.name}") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Copy failed") }
        }
    }

    fun deleteFile(file: SharedFile) {
        viewModelScope.launch {
            repository.deleteSharedFile(file)
                .onSuccess { _events.tryEmit("Deleted ${file.name}") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Delete failed") }
        }
    }

    // --- Sessions (Camera / Screen Signaling) ---

    fun startCameraSession(context: Context, facing: String) {
        viewModelScope.launch {
            val deviceId = _localDeviceId.value.ifBlank { return@launch }
            _remoteCameraRequestFacing.value = facing
            GuardLinkForegroundService.startCameraStream(context, currentUserId, deviceId, facing)
            repository.upsertActiveCameraSession(deviceId, facing)
            repository.updateDeviceFlags(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                updates = mapOf("cameraActive" to true, "cameraConsent" to true),
                auditAction = "CAMERA_PREVIEW_STARTED",
                auditDetails = "Consented $facing camera live stream active in background service with status notification",
                severity = "WARNING"
            )
            _events.tryEmit("Camera live stream active ($facing) — notification shown")
        }
    }

    fun publishLiveFrame(facing: String, jpegBytes: ByteArray, seq: Long) {
        val deviceId = _localDeviceId.value.ifBlank { return }
        if (!isUploadingFrame.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val packed = withContext(Dispatchers.Default) {
                    CryptoManager.encryptBytesToPacked(jpegBytes, currentUserId)
                }
                repository.publishLiveCameraFrame(deviceId, facing, packed, seq)
            } finally {
                isUploadingFrame.set(false)
            }
        }
    }

    fun stopCameraSession(context: Context) {
        viewModelScope.launch {
            _remoteCameraRequestFacing.value = null
            val deviceId = _localDeviceId.value.ifBlank { return@launch }
            GuardLinkForegroundService.stopCameraStream(context)
            repository.stopCameraSessionDoc(deviceId)
            repository.updateDeviceFlags(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                updates = mapOf("cameraActive" to false),
                auditAction = "CAMERA_PREVIEW_STOPPED",
                auditDetails = "Camera live stream stopped by user",
                severity = "INFO"
            )
            _events.tryEmit("Camera live stream stopped")
        }
    }

    fun startScreenShareSession(context: Context, resultCode: Int, data: android.content.Intent) {
        viewModelScope.launch {
            val deviceId = _localDeviceId.value.ifBlank { return@launch }
            _remoteScreenShareRequest.value = false
            GuardLinkForegroundService.startScreenCapture(
                context = context,
                resultCode = resultCode,
                data = data,
                ownerUid = currentUserId,
                deviceId = deviceId
            )
            repository.upsertActiveScreenSession(deviceId)
            repository.updateDeviceFlags(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                updates = mapOf("screenSharingActive" to true, "screenConsent" to true),
                auditAction = "SCREEN_SHARE_STARTED",
                auditDetails = "Consented MediaProjection live screen sharing started with visible notification",
                severity = "WARNING"
            )
            _events.tryEmit("Screen sharing live — tap notification Stop anytime")
        }
    }

    fun stopScreenShareSession(context: Context) {
        viewModelScope.launch {
            _remoteScreenShareRequest.value = false
            val deviceId = _localDeviceId.value.ifBlank { return@launch }
            GuardLinkForegroundService.stopScreenCapture(context)
            repository.stopScreenSessionDoc(deviceId)
            repository.updateDeviceFlags(
                deviceId = deviceId,
                deviceName = android.os.Build.MODEL,
                updates = mapOf("screenSharingActive" to false),
                auditAction = "SCREEN_SHARE_STOPPED",
                auditDetails = "Screen sharing stopped by user",
                severity = "INFO"
            )
            _events.tryEmit("Screen sharing stopped")
        }
    }

    fun setTwoFactorPin(enabled: Boolean, pin: String?) {
        viewModelScope.launch {
            repository.configureTwoFactorPin(enabled, pin)
                .onSuccess {
                    if (enabled) _isAdminPinUnlocked.value = true
                    _events.tryEmit(if (enabled) "Admin 2FA PIN enabled" else "Admin 2FA PIN disabled")
                }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to update 2FA") }
        }
    }

    companion object {
        private const val TAG = "GuardLinkVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L
        private const val AUTO_SYNC_DEBOUNCE_MS = 15_000L
    }
}
