package com.example.cloudsync.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 云端账号凭据存储：用 Android 系统密钥库加密保存禁漫/拷贝的登录凭据。
 *
 * 与 Saki 既有 [com.example.data.EncryptedSecretStore] 采用同一套方案
 * （MasterKey AES256_GCM + EncryptedSharedPreferences），但使用独立的
 * SharedPreferences 文件，避免与原应用密钥互相污染。
 *
 * 凭据以 JSON 字符串保存，字段随源而异：
 * - 禁漫：{ "username", "password", "jwttoken", "userInfo" }
 * - 拷贝：{ "username", "password", "token" }
 */
class CloudCredentialStore(context: Context) {
    private val app = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        runCatching {
            val master = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                "saki_cloud_credentials",
                master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            // 极端情况下密钥库不可用：降级为普通 SharedPreferences，但仍不写明文日志。
            app.getSharedPreferences("saki_cloud_credentials_fallback", Context.MODE_PRIVATE)
        }
    }

    /** key 形如 "jm.credentials" / "copymanga.credentials" */
    fun read(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()

    fun write(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        fun keyFor(source: String): String = "$source.credentials"

        @Volatile
        private var INSTANCE: CloudCredentialStore? = null

        fun get(context: Context): CloudCredentialStore =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: CloudCredentialStore(context).also { INSTANCE = it }
            }
    }
}
