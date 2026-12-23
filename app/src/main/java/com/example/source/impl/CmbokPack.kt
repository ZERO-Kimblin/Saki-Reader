package com.example.source.impl

import android.content.Context
import com.example.i18n.tr
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Cmbok 漫画源导入器（{ "version":1, "sources":[ {"type":"config","config":{...}} ] }）。
 *
 * - 明文 JSON：直接解析注册为 [CmbokComicSource]；
 * - `CMS1` 加密源包（用户提供的 base-encrypt.json 即此类）：解密密钥在 Cmbok 的
 *   libapp.so 内部派生，目前没有公开的逆算法，因此这里在无法解密时给出明确提示，
 *   并允许用户导入同格式的明文 cmbok 配置；
 * - 注册后的源持久化在 `cmbok_sources/` 目录，启动时由 [load] 自动恢复。
 */
object CmbokImport {

    private const val DIR = "cmbok_sources"
    private const val MAX_BYTES = 4 * 1024 * 1024

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** 是否是 Cmbok 配置（明文或 CMS1 加密包，明文可能被外层包装成 JSON 字符串）。 */
    fun isCmbokPayload(text: String): Boolean {
        val t = text.trim()
        if (t.startsWith("CMS1") || t.startsWith("Q01T")) return true
        return t.contains("\"sources\"") && (t.contains("\"type\":\"config\"") || t.contains("\"type\": \"config\"") ||
            t.contains("\"engine\"") || t.contains("comic_name_dom") || t.contains("chapter_list_dom") ||
            t.contains("img_dom") || t.contains("chapter_link_dom"))
    }

    /** 解析一轮输入，返回（已注册源，跳过原因列表）。 */
    suspend fun importText(context: Context, text: String): Pair<List<CmbokComicSource>, List<String>> = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext emptyList<CmbokComicSource>() to listOf(tr("内容为空"))
        if (trimmed.startsWith("CMS1")) {
            return@withContext emptyList<CmbokComicSource>() to listOf(
                tr("这是 Cmbok 的 CMS1 加密源包，密钥在 Cmbok 客户端内部派生，当前无法离线解密；请导入同格式的明文 cmbok 配置 JSON")
            )
        }
        if (trimmed.startsWith("Q01T")) {
            return@withContext emptyList<CmbokComicSource>() to listOf(
                tr("这是 Cmbok 的加密源包（Q01T…），无法离线解密；请导入同格式的明文 cmbok 配置 JSON")
            )
        }
        val root = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: return@withContext emptyList<CmbokComicSource>() to listOf(tr("不是有效的 JSON"))
        val sources = root.optJSONArray("sources") ?: return@withContext emptyList<CmbokComicSource>() to listOf(tr("缺少 sources 数组"))
        val out = ArrayList<CmbokComicSource>()
        val skipped = ArrayList<String>()
        for (i in 0 until sources.length()) {
            val obj = sources.optJSONObject(i) ?: continue
            val type = obj.optString("type").lowercase()
            val config = obj.optJSONObject("config") ?: continue
            if (type != "config") {
                skipped.add("${config.optString("name", obj.optString("engine", "源"))}（${tr("API 引擎源暂不支持")}）")
                continue
            }
            val name = config.optString("name").trim()
            if (name.isBlank() || config.optString("url").isBlank()) {
                skipped.add("${name.ifBlank { "未命名" }}（${tr("缺少 name / url")}）")
                continue
            }
            val source = CmbokComicSource(context.applicationContext, config.toString())
            save(context, source.id, config.toString())
            out.add(source)
        }
        out to skipped
    }

    fun load(context: Context): List<CmbokComicSource> {
        val dir = dir(context)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { file ->
                runCatching { CmbokComicSource(context.applicationContext, file.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    private fun save(context: Context, id: String, json: String) {
        val safe = id.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        val file = File(dir(context), "$safe.json")
        val tmp = File(dir(context), "$safe.json.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    /** 给 CmbokImport 之外的工具：读取文本文件路径。 */
    fun readFile(path: String): String? = runCatching { File(path).readText(Charsets.UTF_8) }.getOrNull()
}
