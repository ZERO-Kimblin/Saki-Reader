package com.example.source.network

import android.content.Context
import com.example.source.zlibrary.network.ZLibraryDns
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * App-wide network policy.
 *
 * Clients are built once and cached for the whole process (sources, Coil image loaders, downloads),
 * so the proxy and DNS must be resolved dynamically on every connection instead of being frozen
 * into the builder. Changing proxy mode / DoH / IPv4 preference in settings therefore takes effect
 * immediately for every existing client, including covers and online reading.
 */
object GlobalNetworkPolicy {
    @Volatile private var current = NetworkSettings()
    @Volatile private var appContext: Context? = null

    fun initialize(context: Context, store: NetworkSettingsStore) {
        appContext = context.applicationContext
        current = store.settings.value
    }

    fun update(settings: NetworkSettings) {
        current = settings
        clearCaches()
    }

    fun settings(): NetworkSettings = current

    fun apply(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        builder.dns(NetworkDns.dynamicDns())
        // Never pin a concrete Proxy: an explicit proxy set at build time would survive setting
        // changes. A dynamic ProxySelector is consulted for every single route.
        builder.proxy(null)
        builder.proxySelector(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> =
                listOf(resolveProxy(appContext) ?: Proxy.NO_PROXY)

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        })
        builder.proxyAuthenticator(Authenticator { _, response ->
            val settings = current
            if (settings.proxyUsername.isNotBlank() &&
                (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5)) {
                val credential = Credentials.basic(settings.proxyUsername, settings.proxyPassword)
                response.request.newBuilder().header("Proxy-Authorization", credential).build()
            } else null
        })
        return builder
    }

    /** Null means no proxy is available. Explicit DIRECT returns NO_PROXY. */
    fun resolveProxy(context: Context?): Proxy? = when (current.proxyMode) {
        ProxyMode.DIRECT -> Proxy.NO_PROXY
        ProxyMode.SYSTEM -> context?.let(::resolveSystemProxy)
        ProxyMode.HTTP, ProxyMode.SOCKS5 -> {
            val host = current.proxyHost.trim()
            if (host.isEmpty() || current.proxyPort !in 1..65535) null else Proxy(
                if (current.proxyMode == ProxyMode.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress(host, current.proxyPort),
            )
        }
    }

    fun isExplicitProxy(): Boolean = current.proxyMode == ProxyMode.HTTP || current.proxyMode == ProxyMode.SOCKS5

    internal fun activeSystemProxy(): Proxy? = appContext?.let(::resolveSystemProxy)

    fun clearCaches() {
        NetworkDns.clearCaches()
        com.example.source.js.SourceDns.clearCaches()
        ZLibraryDns.INSTANCE.clearCaches()
        // Drop pooled connections so new proxy/DNS settings apply to the next request.
        com.example.source.SharedHttpTransport.resetConnections()
    }

    private fun resolveSystemProxy(context: Context): Proxy? =
        com.example.source.zlibrary.network.SystemProxyResolver.resolveSystem(context)
}
