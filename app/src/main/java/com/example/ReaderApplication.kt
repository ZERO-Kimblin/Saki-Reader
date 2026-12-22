package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.data.StartupDiagnostics
import com.example.source.SharedHttpTransport
import com.example.source.network.BuiltinRoots
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.NetworkSettingsStore
import java.util.concurrent.TimeUnit

class ReaderApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        StartupDiagnostics.install(this)
        BuiltinRoots.initialize(this)
        GlobalNetworkPolicy.initialize(this, NetworkSettingsStore.get(this))
        com.example.source.network.DirectCronetTransport.init(this)
    }

    /**
     * 全局 Coil 图片加载器：走应用统一的网络策略（代理模式 / DoH / IPv4 偏好 / 内置根证书），
     * 否则封面、插图会绕过用户网络设置导致无法打开。
     */
    private val imageHttpClient by lazy {
        SharedHttpTransport.builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient { imageHttpClient }
            .crossfade(false)
            .build()
}
