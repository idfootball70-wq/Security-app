package com.example.device

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.example.data.model.NetworkKind
import com.example.data.model.formatFriendlyDeviceName
import com.example.security.CryptoManager
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class DeviceTelemetrySnapshot(
    val deviceName: String,
    val model: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdkInt: Long,
    val batteryPercent: Long,
    val charging: Boolean,
    val batteryTempC: Double,
    val storageAvailableMb: Long,
    val storageTotalMb: Long,
    val ramAvailableMb: Long,
    val ramTotalMb: Long,
    val networkType: NetworkKind,
    val networkDetail: String,
    val healthScore: Long,
    val keyFingerprint: String,
    val installedAppsCount: Long,
    val installedAppsSummary: List<String>,
    val latitude: Double? = null,
    val longitude: Double? = null
)

class DeviceTelemetryCollector(private val context: Context) {

    fun collect(includeLocation: Boolean = false, lat: Double? = null, lng: Double? = null): DeviceTelemetrySnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100).toLong() else 0L
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = (tempTenths / 10.0).coerceIn(-20.0, 120.0)

        val stat = StatFs(Environment.getDataDirectory().path)
        val storageTotalMb = (stat.totalBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val storageAvailableMb = (stat.availableBytes / (1024L * 1024L)).coerceAtLeast(0L)

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)
        val ramTotalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L)
        val ramAvailableMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)

        val (networkType, networkDetail) = readNetworkInfo()
        val (appsCount, appsSummary) = readLauncherAppsSummary()

        val storageFreeRatio = if (storageTotalMb > 0) storageAvailableMb.toDouble() / storageTotalMb else 1.0
        val ramFreeRatio = if (ramTotalMb > 0) ramAvailableMb.toDouble() / ramTotalMb else 1.0
        var health = 100
        if (batteryPercent < 20 && !charging) health -= 20
        if (tempC > 43.0) health -= 15
        if (storageFreeRatio < 0.10) health -= 20
        else if (storageFreeRatio < 0.20) health -= 8
        if (ramFreeRatio < 0.12) health -= 15
        if (networkType == NetworkKind.OFFLINE) health -= 10
        val healthScore = health.coerceIn(15, 100).toLong()

        val manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL
        val friendlyName = formatFriendlyDeviceName(manufacturer, model)

        return DeviceTelemetrySnapshot(
            deviceName = friendlyName.take(100),
            model = model.take(100),
            manufacturer = manufacturer.take(100),
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT.toLong(),
            batteryPercent = batteryPercent,
            charging = charging,
            batteryTempC = tempC,
            storageAvailableMb = storageAvailableMb,
            storageTotalMb = storageTotalMb,
            ramAvailableMb = ramAvailableMb,
            ramTotalMb = ramTotalMb,
            networkType = networkType,
            networkDetail = networkDetail.take(120),
            healthScore = healthScore,
            keyFingerprint = CryptoManager.getOrCreateDeviceKeyFingerprint(),
            installedAppsCount = appsCount.toLong(),
            installedAppsSummary = appsSummary,
            latitude = if (includeLocation) lat else null,
            longitude = if (includeLocation) lng else null
        )
    }

    private fun readNetworkInfo(): Pair<NetworkKind, String> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkKind.UNKNOWN to "Unavailable"
        val activeNetwork = cm.activeNetwork ?: return NetworkKind.OFFLINE to "No active connection"
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkKind.OFFLINE to "Offline"
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                NetworkKind.WIFI to if (validated) "Wi-Fi • Validated" else "Wi-Fi • Limited"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                NetworkKind.CELLULAR to if (validated) "Cellular • Validated" else "Cellular • Limited"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkKind.ETHERNET to "Ethernet • Connected"
            else -> NetworkKind.UNKNOWN to "Connected"
        }
    }

    private fun readLauncherAppsSummary(): Pair<Int, List<String>> {
        return try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            val labels = apps.mapNotNull { info ->
                info.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }.distinct().sorted()
            labels.size to labels.take(30)
        } catch (_: Exception) {
            0 to emptyList()
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocationOrNull(): Pair<Double, Double>? {
        if (!hasLocationPermission()) return null
        return suspendCancellableCoroutine { cont ->
            try {
                val client = LocationServices.getFusedLocationProviderClient(context)
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                    .addOnSuccessListener { location ->
                        if (cont.isActive) {
                            cont.resume(location?.let { it.latitude to it.longitude })
                        }
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}
