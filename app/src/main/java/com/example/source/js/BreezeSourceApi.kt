package com.example.source.js

import android.content.Context
import com.example.data.readImportBytes
import com.example.source.SourceManager
import com.example.source.network.GlobalNetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Breeze 源仓库接入层。
 *
 * 参考 Breeze 主程序 `plugin_cloud_download_utils.dart` 与 `plugin_registry_service.dart`：
 * 1) 云端插件清单从 Breeze-plugin-list 的 plugins_data.json 拉取，带 API 与多 CDN 镜像降级；
 * 2) 单个源支持独立下载（安装/更新兼容的 Venera JS 脚本）、删除（移除导入脚本 + 清除源配置/缓存/登录态），
 *    语义对应 Breeze 的 `deletePlugin(uuid)`；
 * 3) Breeze 插件运行在其自有 Dart/QuickJS 插件框架上，不能直接当 Venera 脚本执行，
 *    因此下载动作获取的是同源站点的兼容书源脚本（远端 venera-configs 优先，本地移植脚本兜底）。
 */
object BreezeSourceApi {

    data class BreezeCloudPlugin(
        val uuid: String,
        val name: String,
        val describe: String,
        val version: String,
        val repo: String,
        val iconUrl: String?,
        val updateUrl: String?,
        val haveCloudFavorite: Boolean,
    )

    /** 与 Breeze `plugin_cloud_download_utils.dart` 一致的清单降级链。 */
    private val PLUGIN_LIST_URLS = listOf(
        "https://api.windy-78.site/plugin-list",
        "https://jsdelivr.topthink.com/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://cdn.jsdmirror.com/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://cdn.jsdmirror.cn/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://www.webcache.cn/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://jsd.onmicrosoft.cn/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://cdn.jsdelivr.net/gh/breeze-project-org/Breeze-plugin-list@main/plugins_data.json",
        "https://raw.githubusercontent.com/breeze-project-org/Breeze-plugin-list/main/plugins_data.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/breeze-project-org/Breeze-plugin-list/main/plugins_data.json",
    )

    private val client: OkHttpClient = GlobalNetworkPolicy.apply(OkHttpClient.Builder())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private suspend fun fetchText(url: String, maxBytes: Int = 2 * 1024 * 1024): String? = withContext(Dispatchers.IO) {
        try {
            val response = client.newCall(Request.Builder().url(url).header("Accept", "*/*").build()).execute()
            if (!response.isSuccessful) return@withContext null
            val bytes = response.body?.byteStream()?.use { it.readImportBytes(maxBytes + 1) } ?: return@withContext null
            if (bytes.size > maxBytes) return@withContext null
            val text = String(bytes, Charsets.UTF_8)
            if (text.isBlank() || text.looksLikeHtml()) null else text
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun String.looksLikeHtml(): Boolean {
        val t = trimStart()
        return t.startsWith("<!DOCTYPE", ignoreCase = true) || t.startsWith("<html", ignoreCase = true) || t.startsWith("<head", ignoreCase = true)
    }

    /** 拉取 Breeze 官方插件目录（与 Breeze 插件商店同源）。 */
    suspend fun fetchPlugins(): Result<List<BreezeCloudPlugin>> = withContext(Dispatchers.IO) {
        runCatching {
            var payload: String? = null
            for (url in PLUGIN_LIST_URLS) {
                val candidate = fetchText(url) ?: continue
                if (candidate.contains("\"uuid\"")) {
                    payload = candidate
                    break
                }
            }
            val text = payload ?: throw IllegalStateException("无法连接 Breeze 插件目录")
            val root = runCatching { JSONArray(text) }.getOrElse { JSONObject(text).optJSONArray("plugins") }
                ?: throw IllegalStateException("Breeze 插件目录格式无效")
            val out = ArrayList<BreezeCloudPlugin>()
            for (i in 0 until root.length()) {
                val item = root.optJSONObject(i) ?: continue
                val m = item.optJSONObject("manifest") ?: continue
                val uuid = m.optString("uuid")
                if (uuid.isBlank()) continue
                out += BreezeCloudPlugin(
                    uuid = uuid,
                    name = m.optString("name").ifBlank { uuid },
                    describe = m.optString("describe").ifBlank { m.optString("description") },
                    version = m.optString("version"),
                    repo = item.optString("repo"),
                    iconUrl = m.optString("iconUrl").takeIf { it.isNotBlank() },
                    updateUrl = m.optString("updateUrl").takeIf { it.isNotBlank() },
                    haveCloudFavorite = m.optBoolean("haveCloudFavorite"),
                )
            }
            out
        }
    }

    /** 按仓库名或显示名把本地 Breeze 条目匹配到官方插件清单。 */
    fun matchPlugin(plugins: List<BreezeCloudPlugin>, repoHint: String, nameHint: String): BreezeCloudPlugin? =
        plugins.firstOrNull { it.repo.equals(repoHint, ignoreCase = true) }
            ?: plugins.firstOrNull { it.name.equals(nameHint, ignoreCase = true) }

    private fun scriptUrls(key: String): List<String> = listOf(
        "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/$key.js",
        "https://cdn.jsdmirror.com/gh/venera-app/venera-configs@main/$key.js",
        "https://jsdelivr.topthink.com/gh/venera-app/venera-configs@main/$key.js",
        "https://raw.githubusercontent.com/venera-app/venera-configs/main/$key.js",
        "https://gh-proxy.com/https://raw.githubusercontent.com/venera-app/venera-configs/main/$key.js",
    )

    private fun validScript(text: String): Boolean =
        text.length in 200..(512 * 1024) &&
            Regex("""class\s+\w+\s+extends\s+(ComicSource|NovelSource)\b""").containsMatchIn(text)

    /**
     * 获取某个 Breeze 条目的兼容 JS 脚本：远端多镜像优先，失败时回退到随 App 分发的移植脚本。
     * 这样即使 CDN 全挂，内置源依然能被独立下载/恢复安装。
     */
    suspend fun downloadScript(context: Context, key: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            for (url in scriptUrls(key)) {
                val text = fetchText(url, 512 * 1024) ?: continue
                if (validScript(text)) return@runCatching text
            }
            val local = runCatching {
                context.assets.open("js_extra/$key.js").bufferedReader().use { it.readText() }
            }.getOrNull()
            if (local != null && validScript(local)) return@runCatching local
            throw IllegalStateException("未找到 $key 的可用书源脚本（远端与内置均不可用）")
        }
    }

    /** 下载并安装/更新单个 Breeze 源（作为用户导入源，优先级高于内置缓存，重启后仍保留）。 */
    suspend fun install(
        context: Context,
        key: String,
        sourceManager: SourceManager,
        onStatus: (String) -> Unit = {},
    ): Result<JsComicSource> = runCatching {
        onStatus("正在下载 $key 源脚本…")
        val raw = downloadScript(context, key).getOrThrow()
        val patched = JsSourceRepo.patchScript(key, raw)
        onStatus("正在校验 $key 源…")
        val definition = ImportedComicSources.inspectScript(context, patched).copy(pinnedKey = key)
        val source = ImportedComicSources.install(context, definition, replace = true)
            ?: throw IllegalStateException("安装失败：$key")
        sourceManager.registerSource(source)
        source
    }

    fun isDownloaded(context: Context, key: String): Boolean =
        ImportedComicSources.records(context).any { it.pinnedKey == key || it.key == key }

    /**
     * 删除单个 Breeze 源：移除下载脚本、注销书源，并清理该源的登录态/配置/数据，
     * 对应 Breeze `PluginRegistryService.deletePlugin(uuid)` 的清理语义。
     */
    suspend fun delete(
        context: Context,
        key: String,
        sourceManager: SourceManager,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val id = "js_$key"
            val installed = ImportedComicSources.records(context)
                .firstOrNull { it.pinnedKey == key || it.id == id }
            if (installed != null) ImportedComicSources.remove(context, installed.id)
            sourceManager.unregisterSource(id)
            // 清理内置共享 prefs 中属于该源的 data / setting / logged 项
            val shared = context.getSharedPreferences("js_source_data", Context.MODE_PRIVATE)
            val prefix = setOf("data_${key}_", "setting_${key}_", "logged_$key")
            val editor = shared.edit()
            shared.all.keys.forEach { k ->
                if (prefix.any { p -> k.startsWith(p) }) editor.remove(k)
            }
            editor.apply()
            // 清理用户导入源的独立数据文件
            context.getSharedPreferences("js_source_data_$key", Context.MODE_PRIVATE).edit().clear().apply()
            Unit
        }
    }
}
