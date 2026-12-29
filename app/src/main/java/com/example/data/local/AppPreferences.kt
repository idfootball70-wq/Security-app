package com.example.data.local

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest

private val Context.guardLinkDataStore by preferencesDataStore(name = "devicepulse_prefs")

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
    private val keySharedFolderEntries = stringSetPreferencesKey("shared_folder_entries")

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
        val multi = decodeFolders(prefs[keySharedFolderEntries], prefs[keySharedFolderUri], prefs[keySharedFolderName])
        multi.firstOrNull() ?: SharedFolderAccess()
    }

    val sharedFoldersFlow: Flow<List<SharedFolderAccess>> = context.guardLinkDataStore.data.map { prefs ->
        decodeFolders(prefs[keySharedFolderEntries], prefs[keySharedFolderUri], prefs[keySharedFolderName])
    }

    @SuppressLint("HardwareIds")
    suspend fun getOrCreateDeviceId(): String {
        val stableId = computeStableDeviceId()
        val current = context.guardLinkDataStore.data.first()[keyDeviceId]
        if (current != stableId) {
            context.guardLinkDataStore.edit { it[keyDeviceId] = stableId }
        }
        return stableId
    }

    @SuppressLint("HardwareIds")
    private fun computeStableDeviceId(): String {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "9774d56d682e549c" }
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
        val rawFingerprint = listOf(
            Build.MANUFACTURER.trim().lowercase(),
            Build.BRAND.trim().lowercase(),
            Build.MODEL.trim().lowercase(),
            Build.DEVICE.trim().lowercase(),
            Build.HARDWARE.trim().lowercase(),
            androidId.lowercase()
        ).joinToString("|").ifBlank { "android_device" }

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rawFingerprint.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(12)
        return "dev_$hex"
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
        addSharedFolder(uri, displayName)
    }

    suspend fun addSharedFolder(uri: String, displayName: String) {
        val cleanName = displayName.replace("\t", " ").trim().ifBlank { "Folder" }
        val cleanUri = uri.trim()
        if (cleanUri.isBlank()) return
        context.guardLinkDataStore.edit { prefs ->
            val current = decodeFolders(prefs[keySharedFolderEntries], prefs[keySharedFolderUri], prefs[keySharedFolderName])
                .filterNot { it.uri == cleanUri }
            val updated = (current + SharedFolderAccess(uri = cleanUri, displayName = cleanName))
                .map { "${it.displayName}\t${it.uri}" }
                .toSet()
            prefs[keySharedFolderEntries] = updated
            prefs[keySharedFolderUri] = cleanUri
            prefs[keySharedFolderName] = cleanName
        }
    }

    suspend fun removeSharedFolder(uri: String) {
        context.guardLinkDataStore.edit { prefs ->
            val remaining = decodeFolders(prefs[keySharedFolderEntries], prefs[keySharedFolderUri], prefs[keySharedFolderName])
                .filterNot { it.uri == uri }
            prefs[keySharedFolderEntries] = remaining.map { "${it.displayName}\t${it.uri}" }.toSet()
            val first = remaining.firstOrNull()
            if (first != null) {
                prefs[keySharedFolderUri] = first.uri
                prefs[keySharedFolderName] = first.displayName
            } else {
                prefs.remove(keySharedFolderUri)
                prefs.remove(keySharedFolderName)
            }
        }
    }

    suspend fun clearSharedFolder() {
        context.guardLinkDataStore.edit { prefs ->
            prefs.remove(keySharedFolderEntries)
            prefs.remove(keySharedFolderUri)
            prefs.remove(keySharedFolderName)
        }
    }

    private fun decodeFolders(
        entries: Set<String>?,
        legacyUri: String?,
        legacyName: String?
    ): List<SharedFolderAccess> {
        val result = mutableListOf<SharedFolderAccess>()
        entries.orEmpty().forEach { raw ->
            val parts = raw.split("\t", limit = 2)
            if (parts.size == 2 && parts[1].isNotBlank()) {
                result.add(SharedFolderAccess(uri = parts[1], displayName = parts[0].ifBlank { "Folder" }))
            }
        }
        if (!legacyUri.isNullOrBlank() && result.none { it.uri == legacyUri }) {
            result.add(SharedFolderAccess(uri = legacyUri, displayName = legacyName.orEmpty().ifBlank { "Folder" }))
        }
        return result.sortedBy { it.displayName.lowercase() }
    }
}
