package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.guardLinkDataStore by preferencesDataStore(name = "guardlink_prefs")

data class PersistentPairingState(
    val pairedOwnerUid: String = "",
    val pairedOwnerEmail: String = "",
    val permanentlyPaired: Boolean = false,
    val autoReconnectEnabled: Boolean = true
)

data class SharedFolderAccess(
    val uri: String = "",
    val displayName: String = ""
) {
    val isGranted: Boolean get() = uri.isNotBlank()
}

class AppPreferences(private val context: Context) {
    private val keyDeviceId = stringPreferencesKey("local_device_id")
    private val keyOperatingMode = stringPreferencesKey("operating_mode")
    private val keyModeSelected = booleanPreferencesKey("mode_selected")
    private val keyDarkTheme = booleanPreferencesKey("dark_theme")
    private val keyPairedOwnerUid = stringPreferencesKey("paired_owner_uid")
    private val keyPairedOwnerEmail = stringPreferencesKey("paired_owner_email")
    private val keyPermanentlyPaired = booleanPreferencesKey("permanently_paired")
    private val keyAutoReconnect = booleanPreferencesKey("auto_reconnect_enabled")
    private val keyTrustedCommands = stringSetPreferencesKey("trusted_command_types")
    private val keyMonitoringNotifications = booleanPreferencesKey("monitoring_notifications_enabled")
    private val keySharedFolderUri = stringPreferencesKey("shared_folder_uri")
    private val keySharedFolderName = stringPreferencesKey("shared_folder_name")

    val darkThemeFlow: Flow<Boolean> = context.guardLinkDataStore.data.map { prefs ->
        prefs[keyDarkTheme] ?: true
    }

    val operatingModeFlow: Flow<String?> = context.guardLinkDataStore.data.map { prefs ->
        if (prefs[keyModeSelected] == true) prefs[keyOperatingMode] else null
    }

    val persistentPairingFlow: Flow<PersistentPairingState> = context.guardLinkDataStore.data.map { prefs ->
        PersistentPairingState(
            pairedOwnerUid = prefs[keyPairedOwnerUid].orEmpty(),
            pairedOwnerEmail = prefs[keyPairedOwnerEmail].orEmpty(),
            permanentlyPaired = prefs[keyPermanentlyPaired] ?: false,
            autoReconnectEnabled = prefs[keyAutoReconnect] ?: true
        )
    }

    val trustedCommandTypesFlow: Flow<Set<String>> = context.guardLinkDataStore.data.map { prefs ->
        prefs[keyTrustedCommands] ?: emptySet()
    }

    val monitoringNotificationsEnabledFlow: Flow<Boolean> = context.guardLinkDataStore.data.map { prefs ->
        prefs[keyMonitoringNotifications] ?: true
    }

    val sharedFolderFlow: Flow<SharedFolderAccess> = context.guardLinkDataStore.data.map { prefs ->
        SharedFolderAccess(
            uri = prefs[keySharedFolderUri].orEmpty(),
            displayName = prefs[keySharedFolderName].orEmpty()
        )
    }

    suspend fun getOrCreateDeviceId(): String {
        val current = context.guardLinkDataStore.data.first()[keyDeviceId]
        if (!current.isNullOrBlank()) return current
        val generated = "dev_" + UUID.randomUUID().toString().replace("-", "").take(12)
        context.guardLinkDataStore.edit { it[keyDeviceId] = generated }
        return generated
    }

    suspend fun setOperatingMode(mode: String) {
        context.guardLinkDataStore.edit {
            it[keyOperatingMode] = mode
            it[keyModeSelected] = true
        }
    }

    suspend fun clearOperatingMode() {
        context.guardLinkDataStore.edit {
            it[keyModeSelected] = false
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.guardLinkDataStore.edit {
            it[keyDarkTheme] = enabled
        }
    }

    suspend fun markPermanentlyPaired(ownerUid: String, ownerEmail: String) {
        context.guardLinkDataStore.edit {
            it[keyPairedOwnerUid] = ownerUid
            it[keyPairedOwnerEmail] = ownerEmail
            it[keyPermanentlyPaired] = true
            it[keyAutoReconnect] = true
        }
    }

    suspend fun setAutoReconnectEnabled(enabled: Boolean) {
        context.guardLinkDataStore.edit {
            it[keyAutoReconnect] = enabled
        }
    }

    suspend fun clearPairingOnManualDisconnect() {
        context.guardLinkDataStore.edit {
            it[keyPermanentlyPaired] = false
            it[keyAutoReconnect] = false
        }
    }

    suspend fun trustCommandType(commandType: String) {
        context.guardLinkDataStore.edit { prefs ->
            val updated = (prefs[keyTrustedCommands] ?: emptySet()) + commandType
            prefs[keyTrustedCommands] = updated
        }
    }

    suspend fun revokeTrustedCommandType(commandType: String) {
        context.guardLinkDataStore.edit { prefs ->
            val updated = (prefs[keyTrustedCommands] ?: emptySet()) - commandType
            prefs[keyTrustedCommands] = updated
        }
    }

    suspend fun clearTrustedCommandTypes() {
        context.guardLinkDataStore.edit { prefs ->
            prefs[keyTrustedCommands] = emptySet()
        }
    }

    suspend fun setMonitoringNotificationsEnabled(enabled: Boolean) {
        context.guardLinkDataStore.edit { prefs ->
            prefs[keyMonitoringNotifications] = enabled
        }
    }

    suspend fun saveSharedFolder(uri: String, displayName: String) {
        context.guardLinkDataStore.edit { prefs ->
            prefs[keySharedFolderUri] = uri
            prefs[keySharedFolderName] = displayName
        }
    }

    suspend fun clearSharedFolder() {
        context.guardLinkDataStore.edit { prefs ->
            prefs.remove(keySharedFolderUri)
            prefs.remove(keySharedFolderName)
        }
    }
}
