package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.AppPreferences
import com.example.data.model.DeviceRole
import com.example.data.model.UiState
import com.example.data.repository.GuardLinkRepository
import com.example.device.DeviceTelemetryCollector
import com.example.device.NetworkMonitor
import com.example.ui.GuardLinkViewModel
import com.example.ui.admin.AdminScaffold
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutSafely
import com.example.ui.components.AdminPinLockDialog
import com.example.ui.components.CreatePairingDialog
import com.example.ui.components.IncomingCommandConsentDialog
import com.example.ui.managed.ManagedDeviceScreen
import com.example.ui.mode.ModeSelectionScreen
import com.example.ui.theme.GuardLinkTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GuardLinkRoot()
        }
    }
}

@Composable
private fun GuardLinkRoot() {
    val auth = remember { Firebase.auth }
    var currentUser by remember { mutableStateOf(auth.currentUser) }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        GuardLinkTheme(darkTheme = true) {
            AuthScreen(onAuthSuccess = { currentUser = auth.currentUser })
        }
    } else {
        key(user.uid) {
            AuthenticatedGuardLinkApp(
                currentUserId = user.uid,
                ownerEmail = user.email.orEmpty()
            )
        }
    }
}

@Composable
private fun AuthenticatedGuardLinkApp(
    currentUserId: String,
    ownerEmail: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: GuardLinkViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) { "APPLICATION_KEY missing" }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId).apply {
                    try {
                        firestoreSettings = firestoreSettings {
                            setLocalCacheSettings(persistentCacheSettings {})
                        }
                    } catch (_: Exception) {
                        // Already initialized
                    }
                }
                GuardLinkViewModel(
                    appContext = app.applicationContext,
                    repository = GuardLinkRepository(db),
                    prefs = AppPreferences(app),
                    telemetryCollector = DeviceTelemetryCollector(app),
                    networkMonitor = NetworkMonitor(app),
                    currentUserId = currentUserId,
                    ownerEmail = ownerEmail
                )
            }
        }
    )

    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val pairingState by viewModel.pairingState.collectAsStateWithLifecycle()
    val liveNetworkStatus by viewModel.networkStatus.collectAsStateWithLifecycle()
    val trustedCommandTypes by viewModel.trustedCommandTypes.collectAsStateWithLifecycle()
    val monitoringNotificationsEnabled by viewModel.monitoringNotificationsEnabled.collectAsStateWithLifecycle()
    val sharedFolders by viewModel.sharedFolders.collectAsStateWithLifecycle()
    val selectedMode by viewModel.selectedMode.collectAsStateWithLifecycle()
    val localDeviceId by viewModel.localDeviceId.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val isAdminPinUnlocked by viewModel.isAdminPinUnlocked.collectAsStateWithLifecycle()
    val isAlertSoundPlaying by viewModel.isAlertSoundPlaying.collectAsStateWithLifecycle()
    val remoteCameraRequestFacing by viewModel.remoteCameraRequestFacing.collectAsStateWithLifecycle()
    val remoteScreenShareRequest by viewModel.remoteScreenShareRequest.collectAsStateWithLifecycle()
    val pairingBusy by viewModel.pairingBusy.collectAsStateWithLifecycle()
    val pairingFeedback by viewModel.pairingFeedback.collectAsStateWithLifecycle()
    val activeIncomingCommand by viewModel.activeIncomingCommand.collectAsStateWithLifecycle()

    val profileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val devicesState by viewModel.devicesState.collectAsStateWithLifecycle()
    val pairingsState by viewModel.pairingsState.collectAsStateWithLifecycle()
    val commandsState by viewModel.commandsState.collectAsStateWithLifecycle()
    val filesState by viewModel.filesState.collectAsStateWithLifecycle()
    val sessionsState by viewModel.sessionsState.collectAsStateWithLifecycle()
    val logsState by viewModel.auditLogsState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showCreatePairingDialog by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val signOutAction: () -> Unit = {
        com.example.service.GuardLinkForegroundService.stop(context)
        signOutSafely(credentialManager = credentialManager, scope = scope)
    }

    GuardLinkTheme(darkTheme = darkTheme) {
        val profile = (profileState as? UiState.Success)?.data
        val requirePin = selectedMode == DeviceRole.ADMIN &&
            profile?.twoFactorEnabled == true &&
            !isAdminPinUnlocked

        when (selectedMode) {
            null -> {
                ModeSelectionScreen(
                    ownerEmail = ownerEmail,
                    onSelectMode = { viewModel.selectMode(it) },
                    onSignOut = signOutAction
                )
            }
            DeviceRole.ADMIN -> {
                AdminScaffold(
                    ownerUid = currentUserId,
                    ownerEmail = ownerEmail,
                    liveNetworkStatus = liveNetworkStatus,
                    localDeviceId = localDeviceId,
                    darkTheme = darkTheme,
                    isSyncing = isSyncing,
                    snackbarHostState = snackbarHostState,
                    profileState = profileState,
                    devicesState = devicesState,
                    pairingsState = pairingsState,
                    commandsState = commandsState,
                    filesState = filesState,
                    sessionsState = sessionsState,
                    logsState = logsState,
                    onSyncSelf = { viewModel.syncCurrentDeviceTelemetry(includeLocation = false) },
                    onOpenPairDialog = { showCreatePairingDialog = true },
                    onApprovePairing = { viewModel.updatePairingStatus(it, "APPROVED") },
                    onRejectPairing = { viewModel.updatePairingStatus(it, "REJECTED") },
                    onDispatchCommand = { dev, type, payload, enc ->
                        viewModel.dispatchCommand(dev, type, payload, enc)
                    },
                    onDisconnectDevice = { viewModel.disconnectDevice(context, it) },
                    onShareFile = { name, mime, size, folder, uri ->
                        viewModel.shareAuthorizedFile(name, mime, size, folder, uri)
                    },
                    onSaveRemoteTextEdit = { dev, file, newText ->
                        viewModel.saveRemoteTextEdit(dev, file.localUri, file.folderPath, newText)
                    },
                    onRenameFile = { file, newName -> viewModel.renameFile(file, newName) },
                    onMoveFile = { file, newFolder -> viewModel.moveFile(file, newFolder) },
                    onCopyFile = { viewModel.copyFileRecord(it) },
                    onDeleteFile = { viewModel.deleteFile(it) },
                    onToggleDarkTheme = { viewModel.toggleDarkTheme(it) },
                    onConfigureTwoFactor = { enabled, pin -> viewModel.setTwoFactorPin(enabled, pin) },
                    onSwitchMode = { viewModel.switchMode() },
                    onSignOut = signOutAction
                )

                if (requirePin) {
                    AdminPinLockDialog(
                        onVerify = { pin -> viewModel.unlockAdminWithPin(pin, profile) },
                        onSwitchRole = { viewModel.switchMode() }
                    )
                }

                if (showCreatePairingDialog) {
                    CreatePairingDialog(
                        onDismiss = { showCreatePairingDialog = false },
                        onCreate = { name, model -> viewModel.createPairingCode(name, model) }
                    )
                }
            }
            DeviceRole.MANAGED -> {
                ManagedDeviceScreen(
                    ownerEmail = ownerEmail,
                    pairingState = pairingState,
                    liveNetworkStatus = liveNetworkStatus,
                    trustedCommandTypes = trustedCommandTypes,
                    monitoringNotificationsEnabled = monitoringNotificationsEnabled,
                    sharedFolders = sharedFolders,
                    localDeviceId = localDeviceId,
                    devicesState = devicesState,
                    snackbarHostState = snackbarHostState,
                    isAlertSoundPlaying = isAlertSoundPlaying,
                    isSyncing = isSyncing,
                    remoteCameraRequestFacing = remoteCameraRequestFacing,
                    remoteScreenShareRequest = remoteScreenShareRequest,
                    onConsumeScreenShareRequest = { viewModel.consumeRemoteScreenShareRequest() },
                    onSyncTelemetry = { includeLoc -> viewModel.syncCurrentDeviceTelemetry(includeLoc) },
                    onToggleAutoReconnect = { viewModel.toggleAutoReconnect(it) },
                    onToggleMonitoringNotifications = { viewModel.toggleMonitoringNotifications(it) },
                    onToggleScreenShareAutoAllow = { viewModel.toggleScreenShareAutoAllow(it) },
                    onSaveSharedFolder = { uri, name -> viewModel.saveSharedFolderAccess(uri, name) },
                    onRemoveSharedFolder = { uri -> viewModel.removeSharedFolderAccess(uri) },
                    onRevokeSharedFolder = { viewModel.revokeSharedFolderAccess() },
                    onRevokeTrustedCommand = { viewModel.revokeTrustedCommandType(it) },
                    onClearAllTrustedCommands = { viewModel.clearAllTrustedCommandTypes() },
                    pairingBusy = pairingBusy,
                    pairingFeedback = pairingFeedback,
                    onClearPairingFeedback = { viewModel.clearPairingFeedback() },
                    onVerifyPairingCode = { viewModel.verifyPairingCodeOnManagedDevice(it) },
                    onUpdateConsent = { field, enabled -> viewModel.updateConsentFlag(field, enabled) },
                    onStartCameraSession = { facing -> viewModel.startCameraSession(context, facing) },
                    onLiveFrame = { facing, bytes, seq -> viewModel.publishLiveFrame(facing, bytes, seq) },
                    onStopCameraSession = { viewModel.stopCameraSession(context) },
                    onStartScreenShareSession = { resultCode, data ->
                        viewModel.startScreenShareSession(context, resultCode, data)
                    },
                    onStopScreenShareSession = { viewModel.stopScreenShareSession(context) },
                    onPhotoCaptured = { name, size, path ->
                        viewModel.shareAuthorizedFile(name, "image/jpeg", size, "/Shared/Camera", path)
                    },
                    onStopAlertSound = { viewModel.stopAlertSound() },
                    onDisconnect = { viewModel.disconnectDevice(context, it) },
                    onSwitchMode = { viewModel.switchMode() },
                    onSignOut = signOutAction
                )

                activeIncomingCommand?.let { cmd ->
                    IncomingCommandConsentDialog(
                        command = cmd,
                        decryptedPayload = viewModel.decryptCommandPayload(cmd),
                        onApprove = { rememberAlways -> viewModel.acceptIncomingCommand(context, cmd, rememberAlways) },
                        onDecline = { viewModel.declineIncomingCommand(cmd) }
                    )
                }
            }
        }
    }
}
