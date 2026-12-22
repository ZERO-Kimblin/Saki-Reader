package com.example.source.parser

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import com.example.source.SharedHttpTransport
import com.example.source.SourceNetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Legado（开源阅读）`@js:` 规则求值器。
 *
 * 社区书源（Yiove / XIU2 等）里绝大多数搜索、目录、正文字段都写成 `@js:` 脚本，
 * 旧版导入器与 [LegadoRule] 直接整源拒绝，导致「一大堆导不进去」以及导入后空白。
 * 这里用工程内已有的 QuickJS 引擎，在受限沙箱里求值这类表达式：
 *  - 注入 `result` / `baseUrl` / `key` / `page` 与精简的 `java.*` 帮助函数；
 *  - `java.ajax` 走共享动态代理链路并做私网地址校验，避免 SSRF；
 *  - 单条规则 15 秒超时 + 内存/栈上限，防止社区规则卡死阅读器。
 */
object LegadoJsRule {
    private val quickJs = QuickJs.create(Dispatchers.IO).apply {
        memoryLimit = 24L * 1024 * 1024
        maxStackSize = 512L * 1024
    }
    private val mutex = Mutex()
    private val http = SharedHttpTransport.builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var bootstrapped = false

    private suspend fun bootstrap() {
        if (bootstrapped) return
        // java.ajax 必须是同步桥（Legado 规则里直接 `java.ajax(url)` 取值），
        // QuickJS 的 function 绑定在求值线程同步回调，这里用阻塞 OkHttp 调用实现。
        quickJs.function("__sakiAjax") { args ->
            val raw = args.firstOrNull()?.toString().orEmpty()
            val url = raw.toHttpUrlOrNull() ?: return@function ""
            SourceNetworkPolicy.check(url, null)
            try {
                val request = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119 Mobile Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                    .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) "" else response.body?.string().orEmpty()
                }
            } catch (_: Exception) {
                ""
            }
        }
        quickJs.function("__sakiAjaxPost") { args ->
            val raw = args.firstOrNull()?.toString().orEmpty()
            val body = args.getOrNull(1)?.toString().orEmpty()
            val url = raw.toHttpUrlOrNull() ?: return@function ""
            SourceNetworkPolicy.check(url, null)
            try {
                val media = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
                val request = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119 Mobile Safari/537.36")
                    .post(body.toRequestBody(media)).build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) "" else response.body?.string().orEmpty()
                }
            } catch (_: Exception) {
                ""
            }
        }
        quickJs.evaluate<Any?>(
            """
            (function () {
              var java = {
                ajax: function (u) { return __sakiAjax(String(u)); },
                get: function (u) { return __sakiAjax(String(u)); },
                post: function (u, b) { return __sakiAjaxPost(String(u), String(b == null ? '' : b)); },
                log: function () {},
                base64Decode: function (s) {
                  try { return decodeURIComponent(escape(atob(String(s)))); } catch (e) { return ''; }
                },
                base64Encode: function (s) {
                  try { return btoa(unescape(encodeURIComponent(String(s)))); } catch (e) { return ''; }
                }
              };
              Object.defineProperty(globalThis, 'java', { value: java, writable: false, configurable: false });
            })();
            """.trimIndent(),
            filename = "legado_java_bridge.js"
        )
        bootstrapped = true
    }

    private fun jsonLiteral(value: Any?): String = when (value) {
        null -> "null"
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        is JSONArray, is JSONObject -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    /** 求值一条 `@js:` 表达式，返回 JS 值的 JSON 文本（字符串/数组/对象），失败返回 null。 */
    private suspend fun evaluate(
        jsExpr: String,
        result: Any?,
        baseUrl: String,
        key: String,
        page: Int,
        jsLib: String = ""
    ): String? =
        mutex.withLock {
            withTimeout(15_000) {
                bootstrap()
                ensureJsLib(jsLib)
                // 用直接 eval 执行规则：既支持 `(function(){...})()` / 表达式，
                // 也支持 `var s=...; s` 这类多语句脚本（返回最后一条语句的值）。
                val code = """
                    (function () {
                      var result = ${jsonLiteral(result)};
                      var baseUrl = ${JSONObject.quote(baseUrl)};
                      var key = ${JSONObject.quote(key)};
                      var page = $page;
                      try {
                        var __v = eval(${JSONObject.quote(jsExpr)});
                        return JSON.stringify({ ok: true, v: __v === undefined ? null : __v });
                      } catch (e) {
                        return JSON.stringify({ ok: false, e: String(e && e.message ? e.message : e) });
                      }
                    })();
                """.trimIndent()
                val raw = quickJs.evaluate<String?>(code, filename = "legado_rule.js") ?: return@withTimeout null
                val wrapper = runCatching { JSONObject(raw) }.getOrNull() ?: return@withTimeout null
                if (!wrapper.optBoolean("ok")) null else when (val v = wrapper.opt("v")) {
                    JSONObject.NULL -> null
                    is String -> v
                    is JSONArray, is JSONObject -> v.toString()
                    else -> v?.toString()
                }
            }
        }

    /** 记录当前已注入的 jsLib，避免同一书源每条规则都重复执行公共脚本。 */
    private var loadedJsLibHash: Int? = null

    private suspend fun ensureJsLib(jsLib: String) {
        val code = jsLib.trim()
        if (code.isEmpty()) return
        val hash = code.hashCode()
        if (hash == loadedJsLibHash) return
        // jsLib 里通常是 `var HB = {...}` 这类全局工具库，直接按脚本执行即可。
        // 切换书源时重新执行会覆盖同名全局，避免不同源的 HB 互相污染。
        quickJs.evaluate<Any?>(code, filename = "legado_js_lib.js")
        loadedJsLibHash = hash
    }

    /** 取第一个值：字符串直接返回；数组取首个元素；对象的 name/url 字段兜底。 */
    suspend fun evalFirst(
        rule: String,
        result: Any?,
        baseUrl: String,
        key: String,
        page: Int = 1,
        jsLib: String = ""
    ): String? {
        val expr = rule.removePrefix("@js:").trim()
        if (expr.isBlank()) return null
        val value = try {
            evaluate(expr, result, baseUrl, key, page, jsLib)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        return firstFrom(value)
    }

    /** 取列表值：数组逐项转字符串（JSON 对象保留 JSON 文本，交给字段选择器）；单值作单项。 */
    suspend fun evalList(
        rule: String,
        result: Any?,
        baseUrl: String,
        key: String,
        page: Int = 1,
        jsLib: String = ""
    ): List<String> {
        val expr = rule.removePrefix("@js:").trim()
        if (expr.isBlank()) return emptyList()
        val value = try {
            evaluate(expr, result, baseUrl, key, page, jsLib)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return listFrom(value)
    }

    fun isJsRule(rule: String?): Boolean = rule?.trim()?.startsWith("@js:") == true

    internal fun firstFrom(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return value
            if (arr.length() == 0) return null
            return objectOrString(arr.opt(0))?.takeIf { it.isNotBlank() }
        }
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return value
            return objectField(obj)
        }
        return value.takeIf { it.isNotBlank() }
    }

    internal fun listFrom(value: String): List<String> {
        val trimmed = value.trim()
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return listOf(value)
            return (0 until arr.length()).mapNotNull { i ->
                when (val v = arr.opt(i)) {
                    null, JSONObject.NULL -> null
                    // 保留 JSON 文本而不是压成「标题\t链接」，让 $.name / $.author 等字段选择器
                    // 仍能取到完整字段（PO18 等源依赖这种形态）。
                    is JSONObject, is JSONArray -> v.toString()
                    else -> v.toString().takeIf(String::isNotBlank)
                }
            }
        }
        return listOf(value).filter(String::isNotBlank)
    }

    private fun objectOrString(value: Any?): String? = when (value) {
        is JSONObject -> objectField(value)
        null -> null
        else -> value.toString().takeIf(String::isNotBlank)
    }

    private fun objectField(obj: JSONObject): String? {
        val name = listOf("name", "chapterName", "title", "bookName")
            .firstNotNullOfOrNull { obj.opt(it)?.toString()?.takeIf(String::isNotBlank) }
        val url = listOf("url", "chapterUrl", "bookUrl", "href", "link")
            .firstNotNullOfOrNull { obj.opt(it)?.toString()?.takeIf(String::isNotBlank) }
        return when {
            !name.isNullOrBlank() && !url.isNullOrBlank() -> "$name\t$url"
            !name.isNullOrBlank() -> name
            !url.isNullOrBlank() -> url
            else -> null
        }
    }
}
