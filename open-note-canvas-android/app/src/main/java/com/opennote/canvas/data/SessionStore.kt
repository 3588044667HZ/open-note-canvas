package com.opennote.canvas.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.opennote.canvas.core.newId

/**
 * Persistent pairing session. Tokens are kept in EncryptedSharedPreferences when the
 * Android Keystore is usable; otherwise a private SharedPreferences file is used.
 */
class SessionStore(private val context: Context) {

    private val prefs: SharedPreferences = openPrefs()

    private fun openPrefs(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "canvas_session_enc",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (_: Throwable) {
            context.getSharedPreferences("canvas_session", Context.MODE_PRIVATE)
        }
    }

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL
        set(value) {
            prefs.edit().putString(KEY_BASE_URL, value).apply()
        }

    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null) ?: ""
        set(value) {
            prefs.edit().putString(KEY_DEVICE_NAME, value).apply()
        }

    val token: String
        get() = prefs.getString(KEY_TOKEN, "") ?: ""

    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, "") ?: ""

    val paired: Boolean
        get() = prefs.getBoolean(KEY_PAIRED, false) && token.isNotBlank()

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_SYNC, value).apply()
        }

    /** Stable client-generated id used when asking the server for a device token. */
    val localDeviceId: String
        get() {
            val current = prefs.getString(KEY_LOCAL_DEVICE_ID, null)
            if (!current.isNullOrBlank()) return current
            val id = newId()
            prefs.edit().putString(KEY_LOCAL_DEVICE_ID, id).apply()
            return id
        }

    fun savePair(baseUrl: String, token: String, deviceId: String, name: String) {
        prefs.edit()
            .putString(KEY_BASE_URL, baseUrl)
            .putString(KEY_TOKEN, token)
            .putString(KEY_DEVICE_ID, deviceId)
            .putString(KEY_DEVICE_NAME, name)
            .putBoolean(KEY_PAIRED, true)
            .apply()
    }

    fun clearPair() {
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_DEVICE_ID)
            .putBoolean(KEY_PAIRED, false)
            .apply()
    }

    fun uploadedAssets(): Set<String> =
        prefs.getStringSet(KEY_UPLOADED_ASSETS, emptySet())?.toSet() ?: emptySet()

    fun markAssetUploaded(sha: String) {
        val next = uploadedAssets().toMutableSet()
        if (next.add(sha)) prefs.edit().putStringSet(KEY_UPLOADED_ASSETS, next).apply()
    }

    companion object {
        const val DEFAULT_BASE_URL = "http://10.0.2.2:5000"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_TOKEN = "token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_LOCAL_DEVICE_ID = "local_device_id"
        private const val KEY_PAIRED = "paired"
        private const val KEY_LAST_SYNC = "last_sync_at"
        private const val KEY_UPLOADED_ASSETS = "uploaded_assets"
    }
}
