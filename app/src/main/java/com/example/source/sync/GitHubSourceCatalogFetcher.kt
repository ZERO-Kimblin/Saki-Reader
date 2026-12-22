package com.example.source.sync

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

fun interface SourceCatalogFetcher {
    @Throws(IOException::class)
    fun fetch(): ByteArray
}

/** Fixed public first-party publication channel. No app cookies, reusable headers, or auth. */
class GitHubSourceCatalogFetcher internal constructor(
    private val client: Call.Factory?,
    private val urls: List<String>,
    private val raceMirrors: Boolean = false,
) : SourceCatalogFetcher {
    internal constructor(client: Call.Factory, url: String = CATALOG_URL) : this(client, listOf(url))

    constructor() : this(listOf(CATALOG_URL), raceMirrors = true)

    internal constructor(runtime: Boolean) : this(
        if (runtime) RUNTIME_CATALOG_MIRROR_URLS else listOf(CATALOG_URL),
        raceMirrors = runtime,
    )

    private constructor(urls: List<String>, raceMirrors: Boolean) : this(null, urls, raceMirrors)

    private fun httpClient(): Call.Factory = client ?: sharedClient

    override fun fetch(): ByteArray {
        if (!raceMirrors || urls.size <= 1) return fetchSequential()
        return fetchFastestMirror()
    }

    private fun fetchSequential(): ByteArray {
        var lastError: SourceCatalogRejected? = null
        for (url in urls) {
            try {
                return fetchOne(url)
            } catch (e: SourceCatalogRejected) {
                if (e.reason == SourceCatalogRejectReason.TOO_LARGE) throw e
                lastError = e
            } catch (error: IOException) {
                lastError = SourceCatalogRejected(SourceCatalogRejectReason.NETWORK, cause = error)
            }
        }
        throw lastError ?: SourceCatalogRejected(SourceCatalogRejectReason.NETWORK)
    }

    /** 并发请求全部镜像，谁先返回有效目录就用谁；避免某个被墙/超时的镜像拖慢或阻断同步。 */
    private fun fetchFastestMirror(): ByteArray {
        val pool = Executors.newFixedThreadPool(minOf(urls.size, 6)) { runnable ->
            Thread(runnable, "saki-catalog-fetch").apply { isDaemon = true }
        }
        val results = LinkedBlockingQueue<Result<ByteArray>>()
        urls.forEach { url ->
            pool.execute {
                val outcome = runCatching { fetchOne(url) }
                results.offer(outcome)
            }
        }
        var lastError: SourceCatalogRejected? = null
        try {
            repeat(urls.size) {
                val outcome = results.take()
                outcome.onSuccess { bytes ->
                    pool.shutdownNow()
                    return bytes
                }
                val error = outcome.exceptionOrNull()
                val rejected = when (error) {
                    is SourceCatalogRejected -> error
                    is IOException -> SourceCatalogRejected(SourceCatalogRejectReason.NETWORK, cause = error)
                    else -> SourceCatalogRejected(SourceCatalogRejectReason.NETWORK, cause = error)
                }
                if (rejected.reason == SourceCatalogRejectReason.TOO_LARGE) {
                    pool.shutdownNow()
                    throw rejected
                }
                if (lastError == null) lastError = rejected
            }
        } finally {
            pool.shutdownNow()
        }
        throw lastError ?: SourceCatalogRejected(SourceCatalogRejectReason.NETWORK)
    }

    private fun fetchOne(url: String): ByteArray {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json, text/plain")
            .header("Cache-Control", "no-cache")
            .get().build()
        return httpClient().newCall(request).execute().use { response ->
            if (response.code != 200) {
                throw SourceCatalogRejected(SourceCatalogRejectReason.HTTP_STATUS, response.code)
            }
            val body = response.body ?: reject(SourceCatalogRejectReason.NETWORK)
            if (body.contentLength() > SourceCatalogLimits.PAYLOAD) {
                reject(SourceCatalogRejectReason.TOO_LARGE)
            }
            body.byteStream().use { it.readCatalogBounded(SourceCatalogLimits.PAYLOAD) }
        }
    }

    companion object {
        private val sharedClient: Call.Factory by lazy {
            OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build()
        }

        internal const val RUNTIME_CATALOG_URL =
            "https://cdn.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json"
        // 官方源目录：优先用户镜像仓库，未同步成功/被限流时回退到 jsDelivr 上的上游目录，保证"官方源"始终可连接。
        internal val RUNTIME_CATALOG_MIRROR_URLS = listOf(
            // jsDelivr 国内可用的中转域优先；所有镜像并发竞速，谁先成功用谁。
            "https://jsd.onmicrosoft.cn/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json",
            "https://fastly.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json",
            "https://cdn.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json",
            "https://gcore.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json",
            "https://testingcf.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/runtime-v5/catalog.json",
            "https://raw.githubusercontent.com/ZERO-Kimblin/Saki-Reader-Sources/refs/heads/main/runtime-v5/catalog.json",
            "https://gh-proxy.com/https://raw.githubusercontent.com/ZERO-Kimblin/Saki-Reader-Sources/main/runtime-v5/catalog.json",
            // 上游公开目录兜底（与 Saki 清单同构）
            "https://cdn.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://gcore.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://testingcf.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
        )
        const val CATALOG_URL =
            "https://cdn.jsdelivr.net/gh/ZERO-Kimblin/Saki-Reader-Sources@main/channel/public/catalog.json"
}
}
