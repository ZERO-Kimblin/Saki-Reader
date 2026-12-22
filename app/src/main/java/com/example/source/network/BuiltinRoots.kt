package com.example.source.network

import android.content.Context
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Saki Reader：随安装包内置的公共根证书。
 *
 * - ISRG Root X2：Let's Encrypt 的 ECDSA 根，用于兼容旧系统根库。
 * - ISRG Root YR：Let's Encrypt 2025/2026 新中间证书链（YR2 → Root YR）的交叉签名根。
 *   部分 Android 设备的系统根库尚未包含 Root YR，会导致 lightnovel.life（API 与图床）
 *   握手失败、封面无法显示、书源无法连接；将其作为附加信任锚即可正常校验证书链。
 */
object BuiltinRoots {
    private const val ASSET_DIR = "certificates"
    private val ASSET_NAMES = listOf("isrg-root-x2.pem", "isrg-root-yr.pem")

    @Volatile
    private var roots: List<X509Certificate> = emptyList()

    fun initialize(context: Context) {
        val app = context.applicationContext
        roots = ASSET_NAMES.mapNotNull { name ->
            runCatching {
                app.assets.open("$ASSET_DIR/$name").use { stream ->
                    CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
                }
            }.getOrNull()
        }
    }

    fun all(): List<X509Certificate> = roots
}
