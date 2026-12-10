package com.mint.scan.data.local

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.privacyDataStore by preferencesDataStore(name = "mintscan_privacy_prefs")

data class PrivacySettings(
    val flagSecureEnabled: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val defaultWatermarkEnabled: Boolean = false,
    val defaultWatermarkText: String = "仅限办理相关业务使用，他用无效",
    val autoShutterEnabled: Boolean = false
)

class PrivacyPreferencesRepository(private val context: Context) {

    private object Keys {
        val FLAG_SECURE = booleanPreferencesKey("flag_secure_enabled")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        val DEFAULT_WATERMARK_ENABLED = booleanPreferencesKey("default_watermark_enabled")
        val DEFAULT_WATERMARK_TEXT = stringPreferencesKey("default_watermark_text")
        val AUTO_SHUTTER = booleanPreferencesKey("auto_shutter_enabled")
    }

    val settingsFlow: Flow<PrivacySettings> = context.privacyDataStore.data.map { prefs ->
        PrivacySettings(
            flagSecureEnabled = prefs[Keys.FLAG_SECURE] ?: false,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            defaultWatermarkEnabled = prefs[Keys.DEFAULT_WATERMARK_ENABLED] ?: false,
            defaultWatermarkText = prefs[Keys.DEFAULT_WATERMARK_TEXT]
                ?: "仅限办理相关业务使用，他用无效",
            autoShutterEnabled = prefs[Keys.AUTO_SHUTTER] ?: false
        )
    }

    suspend fun setFlagSecure(enabled: Boolean) {
        context.privacyDataStore.edit { it[Keys.FLAG_SECURE] = enabled }
    }

    suspend fun setBiometricLock(enabled: Boolean) {
        context.privacyDataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setDefaultWatermark(enabled: Boolean, text: String) {
        context.privacyDataStore.edit {
            it[Keys.DEFAULT_WATERMARK_ENABLED] = enabled
            it[Keys.DEFAULT_WATERMARK_TEXT] = text
        }
    }

    suspend fun setAutoShutter(enabled: Boolean) {
        context.privacyDataStore.edit { it[Keys.AUTO_SHUTTER] = enabled }
    }
}

data class PrivacyAuditReport(
    val declaredPermissions: List<String>,
    val hasInternetPermission: Boolean,
    val hasStorageReadPermission: Boolean,
    val hasPackageQueryPermission: Boolean,
    val passedAllChecks: Boolean
)

object PrivacyAuditChecker {
    fun inspect(context: Context): PrivacyAuditReport {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val perms = pkgInfo.requestedPermissions?.toList().orEmpty()
        val hasInternet = perms.any {
            it == "android.permission.INTERNET" || it == "android.permission.ACCESS_NETWORK_STATE"
        }
        val hasStorage = perms.any {
            it == "android.permission.READ_EXTERNAL_STORAGE" ||
                it == "android.permission.WRITE_EXTERNAL_STORAGE" ||
                it == "android.permission.READ_MEDIA_IMAGES" ||
                it == "android.permission.MANAGE_EXTERNAL_STORAGE"
        }
        val hasQueryAll = perms.any { it == "android.permission.QUERY_ALL_PACKAGES" }
        return PrivacyAuditReport(
            declaredPermissions = perms,
            hasInternetPermission = hasInternet,
            hasStorageReadPermission = hasStorage,
            hasPackageQueryPermission = hasQueryAll,
            passedAllChecks = !hasStorage && !hasQueryAll
        )
    }
}
