package com.example.ui.admin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HistoryEdu
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.model.AuditLog
import com.example.data.model.CommandType
import com.example.data.model.ManagedDevice
import com.example.data.model.PairingRequest
import com.example.data.model.RemoteCommand
import com.example.data.model.RemoteSession
import com.example.data.model.SharedFile
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.device.LiveNetworkStatus
import com.example.ui.components.StatusBadge

object AdminRoutes {
    const val DEVICES = "admin_devices"
    const val ACTIONS = "admin_actions"
    const val FILES = "admin_files"
    const val AUDIT = "admin_audit"
    const val SECURITY = "admin_security"
}

private data class AdminTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

private val adminTabs = listOf(
    AdminTab(AdminRoutes.DEVICES, R.string.nav_overview, Icons.Rounded.Devices, Icons.Outlined.Devices, "tab_devices"),
    AdminTab(AdminRoutes.ACTIONS, R.string.nav_commands, Icons.Rounded.Tune, Icons.Outlined.Tune, "tab_actions"),
    AdminTab(AdminRoutes.FILES, R.string.nav_files, Icons.Rounded.Folder, Icons.Outlined.Folder, "tab_files"),
    AdminTab(AdminRoutes.AUDIT, R.string.nav_audit, Icons.Rounded.HistoryEdu, Icons.Outlined.HistoryEdu, "tab_audit"),
    AdminTab(AdminRoutes.SECURITY, R.string.nav_security, Icons.Rounded.Security, Icons.Outlined.Security, "tab_security")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScaffold(
    ownerUid: String,
    ownerEmail: String,
    liveNetworkStatus: LiveNetworkStatus,
    localDeviceId: String,
    darkTheme: Boolean,
    isSyncing: Boolean,
    snackbarHostState: SnackbarHostState,
    profileState: UiState<UserProfile?>,
    devicesState: UiState<List<ManagedDevice>>,
    pairingsState: UiState<List<PairingRequest>>,
    commandsState: UiState<List<RemoteCommand>>,
    filesState: UiState<List<SharedFile>>,
    sessionsState: UiState<List<RemoteSession>>,
    logsState: UiState<List<AuditLog>>,
    onSyncSelf: () -> Unit,
    onOpenPairDialog: () -> Unit,
    onApprovePairing: (PairingRequest) -> Unit,
    onRejectPairing: (PairingRequest) -> Unit,
    onDispatchCommand: (ManagedDevice, CommandType, String, Boolean) -> Unit,
    onDisconnectDevice: (ManagedDevice) -> Unit,
    onShareFile: (String, String, Long, String, String) -> Unit,
    onSaveRemoteTextEdit: (ManagedDevice, SharedFile, String) -> Unit,
    onRenameFile: (SharedFile, String) -> Unit,
    onMoveFile: (SharedFile, String) -> Unit,
    onCopyFile: (SharedFile) -> Unit,
    onDeleteFile: (SharedFile) -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onConfigureTwoFactor: (Boolean, String?) -> Unit,
    onSwitchMode: () -> Unit,
    onSignOut: () -> Unit
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: AdminRoutes.DEVICES
    var activeLiveCamera by remember { mutableStateOf<Pair<ManagedDevice, String>?>(null) }
    var activeLiveScreen by remember { mutableStateOf<ManagedDevice?>(null) }

    val dispatchWithViewer: (ManagedDevice, CommandType, String, Boolean) -> Unit = { dev, type, payload, enc ->
        onDispatchCommand(dev, type, payload, enc)
        when (type) {
            CommandType.CAMERA_REQUEST -> {
                val facing = if (payload.equals("FRONT", ignoreCase = true)) "FRONT" else "BACK"
                activeLiveCamera = dev to facing
            }
            CommandType.SCREEN_SHARE_REQUEST -> {
                activeLiveScreen = dev
            }
            else -> Unit
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    ),
                    navigationIcon = {
                        Box(modifier = Modifier.padding(start = 12.dp, end = 6.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    title = { Text("DevicePulse Admin", style = MaterialTheme.typography.titleLarge) },
                    actions = {
                        StatusBadge(
                            label = "E2EE",
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                )
            },
            floatingActionButton = {
                if (currentRoute == AdminRoutes.DEVICES) {
                    FloatingActionButton(
                        onClick = onOpenPairDialog,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_pair_device")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Pair new device")
                    }
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        adminTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes), maxLines = 1) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                    ) {
                        adminTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AdminRoutes.DEVICES,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(AdminRoutes.DEVICES) {
                        AdminDevicesScreen(
                            ownerEmail = ownerEmail,
                            liveNetworkStatus = liveNetworkStatus,
                            devicesState = devicesState,
                            pairingsState = pairingsState,
                            localDeviceId = localDeviceId,
                            isSyncing = isSyncing,
                            onSyncSelf = onSyncSelf,
                            onOpenPairDialog = onOpenPairDialog,
                            onApprovePairing = onApprovePairing,
                            onRejectPairing = onRejectPairing,
                            onQuickCommand = { dev, type, payload -> dispatchWithViewer(dev, type, payload, true) },
                            onDisconnectDevice = onDisconnectDevice
                        )
                    }
                    composable(AdminRoutes.ACTIONS) {
                        AdminActionsScreen(
                            localDeviceId = localDeviceId,
                            devicesState = devicesState,
                            commandsState = commandsState,
                            onDispatchCommand = dispatchWithViewer
                        )
                    }
                    composable(AdminRoutes.FILES) {
                        SharedFilesScreen(
                            ownerUid = ownerUid,
                            localDeviceId = localDeviceId,
                            devicesState = devicesState,
                            filesState = filesState,
                            sessionsState = sessionsState,
                            onRequestFolderList = { dev, payload ->
                                onDispatchCommand(dev, CommandType.FILE_LIST_REQUEST, payload, true)
                            },
                            onReadRemoteFile = { dev, file ->
                                val safeName = file.name.replace("|", "_")
                                val safeMime = file.mimeType.ifBlank { "application/octet-stream" }.replace("|", "_")
                                onDispatchCommand(
                                    dev,
                                    CommandType.FILE_TRANSFER,
                                    "READ|$safeName|$safeMime|${file.localUri}",
                                    true
                                )
                            },
                            onSaveRemoteTextEdit = onSaveRemoteTextEdit,
                            onRenameRemoteFile = { dev, file, newName ->
                                val safeNewName = newName.trim().replace("|", "_")
                                val safeFolder = file.folderPath.replace("|", "_")
                                onDispatchCommand(
                                    dev,
                                    CommandType.FILE_TRANSFER,
                                    "RENAME|$safeNewName|$safeFolder|${file.localUri}",
                                    true
                                )
                            },
                            onDeleteRemoteFile = { dev, file ->
                                val safeFolder = file.folderPath.replace("|", "_")
                                onDispatchCommand(
                                    dev,
                                    CommandType.FILE_TRANSFER,
                                    "DELETE|$safeFolder|${file.localUri}",
                                    true
                                )
                            },
                            onShareFile = onShareFile,
                            onRenameFile = onRenameFile,
                            onMoveFile = onMoveFile,
                            onCopyFile = onCopyFile,
                            onDeleteFile = onDeleteFile
                        )
                    }
                    composable(AdminRoutes.AUDIT) {
                        AuditLogScreen(
                            logsState = logsState,
                            sessionsState = sessionsState
                        )
                    }
                    composable(AdminRoutes.SECURITY) {
                        SecuritySettingsScreen(
                            ownerEmail = ownerEmail,
                            profileState = profileState,
                            darkTheme = darkTheme,
                            onToggleDarkTheme = onToggleDarkTheme,
                            onConfigureTwoFactor = onConfigureTwoFactor,
                            onSwitchMode = onSwitchMode,
                            onSignOut = onSignOut
                        )
                    }
                }
            }
        }

        activeLiveCamera?.let { (targetDevice, initialFacing) ->
            val allSessions = (sessionsState as? UiState.Success)?.data.orEmpty()
            val liveSession = allSessions.firstOrNull { it.id == "cam_${targetDevice.id}" }
                ?: allSessions.firstOrNull { it.deviceId == targetDevice.id && it.kind == "CAMERA" }
            LiveCameraViewerDialog(
                targetDevice = targetDevice,
                initialFacing = initialFacing,
                ownerUid = ownerUid,
                session = liveSession,
                onSwitchLens = { nextFacing ->
                    onDispatchCommand(targetDevice, CommandType.CAMERA_REQUEST, nextFacing, true)
                },
                onStopRemoteCamera = {
                    onDispatchCommand(targetDevice, CommandType.CAMERA_STOP, "Stop", true)
                },
                onDismiss = { activeLiveCamera = null }
            )
        }

        activeLiveScreen?.let { targetDevice ->
            val allSessions = (sessionsState as? UiState.Success)?.data.orEmpty()
            val screenSession = allSessions.firstOrNull { it.id == "screen_${targetDevice.id}" }
                ?: allSessions.firstOrNull { it.deviceId == targetDevice.id && it.kind == "SCREEN" }
            LiveScreenViewerDialog(
                targetDevice = targetDevice,
                ownerUid = ownerUid,
                session = screenSession,
                onRequestAgain = {
                    onDispatchCommand(targetDevice, CommandType.SCREEN_SHARE_REQUEST, "Request live screen share", true)
                },
                onStopRemoteScreen = {
                    onDispatchCommand(targetDevice, CommandType.SCREEN_SHARE_STOP, "Stop", true)
                },
                onDismiss = { activeLiveScreen = null }
            )
        }
    }
}
