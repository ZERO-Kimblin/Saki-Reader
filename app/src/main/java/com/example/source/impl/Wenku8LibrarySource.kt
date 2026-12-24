package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.data.readImportBytes
import com.example.source.*
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Public Chinese EPUB catalogue. EPUB chapters are parsed for online reading without adding a local book. */
class Wenku8LibrarySource(
    context: Context,
    private val baseUrl: HttpUrl = "https://wenku8.ywy.moe/".toHttpUrl(),
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {
    override val id = "wenku8_library"
    override val name = "Wenku8 Library"
    override suspend fun getShareUrl(bookId: String): String {
        bookUrl(bookId)
        return baseUrl.newBuilder().addPathSegment("books").addPathSegment(bookId).build().toString()
    }
    override suspend fun getCoverHeaders(url: String) = mapOf("Referer" to baseUrl.toString())
    override val capabilities = SourceCapabilities(supportEbook = true, supportOnlineText = true)
    override val supportsInlineArtwork = true
    private val appContext = context.applicationContext
    private val http = client ?: JsSourceProxy.failoverClient(appContext,
        SharedHttpTransport.builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build())
    private val nativeHttp by lazy { ManagedNativeNovelTransport(setOf(baseUrl.host), client) }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)

    private data class OnlineChapter(val id: String, val title: String, val href: String, val volume: String?, val order: Int)
    private data class OnlineEpub(val file: File, val modified: Long, val opfDir: String, val chapters: List<OnlineChapter>)
    private interface EpubZip {
        suspend fun has(name: String): Boolean
        suspend fun readText(name: String): String
    }
    private inner class FileEpubZip(private val zip: ZipFile) : EpubZip {
        override suspend fun has(name: String) = zip.getEntry(name) != null
        override suspend fun readText(name: String): String {
            val entry = zip.getEntry(name) ?: throw IOException("EPUB 缺少条目：$name")
            return readZipText(zip, entry)
        }
    }
    private val epubDir = File(appContext.cacheDir, "wenku8-online")
    private val epubCache = LruCache<String, OnlineEpub>(4)
    private val epubLocks = HashMap<String, Mutex>()
    private fun epubLock(bookId: String): Mutex = synchronized(epubLocks) { epubLocks.getOrPut(bookId) { Mutex() } }
    private data class CacheKey(val id: String, val rules: ManagedNativeNovel?)
    private data class Cached(val at: Long, val json: JSONObject)
    private val cache = LruCache<CacheKey, Cached>(16)
    private val mutex = Mutex()

    private fun bookUrl(bookId: String, rules: ManagedNativeNovel? = null): HttpUrl {
        require(bookId.matches(Regex("[1-9][0-9]{0,8}"))) { tr("无效的文库书籍标识") }
        return baseUrl.newBuilder().addPathSegments("api/books").useNativePath(rules, "detailPath").addPathSegment(bookId).build()
    }
    private suspend fun json(url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("Referer", baseUrl.toString()).build()
        return guestNovelIoRetry { http.newCall(request).executeCancellable().use { response ->
            if (!response.isSuccessful) throw SourceException.NetworkError("中文文库返回 HTTP ${response.code}")
            SourceResponse.jsonObject(response.readSourceText())
        } }
    }
    private suspend fun json(url: HttpUrl, rules: ManagedNativeNovel?) =
        if (rules == null || rules.keepsWenku8FixedMetadataRequest) json(url) else nativeHttp.json(url)

    private fun book(data: JSONObject, rules: ManagedNativeNovel? = null, discovered: Boolean = false): SearchBook {
        val bookId = data.optLong("id").toString()
        bookUrl(bookId)
        val discoverTitle = if (discovered) rules?.get("discoverTitleKey")?.let { data.opt(it) as? String } else null
        val title = discoverTitle?.takeIf(String::isNotBlank)
            ?: (data.opt(rules?.get("titleKey") ?: "title") as? String).orEmpty()
        require(title.isNotBlank()) { tr("文库书名为空") }
        val volumes = data.optInt("volumeCount")
        val updated = (data.opt("updatedAt") as? String).orEmpty()
        val intro = (data.opt(rules?.get("detailSynopsisKey") ?: "synopsis") as? String).orEmpty()
        return SearchBook(bookId, id, title, (data.opt(rules?.get("authorKey") ?: "author") as? String).orEmpty(),
            cover = if (rules != null && !rules.keepsWenku8FixedMetadataRequest) null
                else (data.opt("coverUrl") as? String)?.takeIf(String::isNotBlank)?.let { baseUrl.resolve(it)?.toString() },
            format = "epub", language = "中文", size = data.optLong("epubBytes").takeIf { it > 0 },
            description = tr("中文轻小说文库版 EPUB，含插图，下载入书架后阅读。译本信息以书内注明为准。\n") +
                "文库收录 $volumes 卷 · 更新 $updated；可能晚于原版发行。\n\n" + org.jsoup.Jsoup.parse(intro).text(),
            novelInfo = NovelInfo(synopsis = org.jsoup.Jsoup.parse(intro).text(),
                status = when (data.optString("status")) { "completed" -> tr("已完结"); "ongoing" -> tr("连载中"); else -> null },
                updatedAt = updated.takeIf(String::isNotBlank), volumeCount = volumes.takeIf { it > 0 },
                chapterCount = data.optInt("chapterCount").takeIf { it > 0 },
                wordCount = data.optLong("wordCount").takeIf { it > 0 }?.let { "%,d 字".format(it) },
                publisher = data.optString("publisher").takeIf(String::isNotBlank),
                tags = data.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty(),
                translation = "中文译本 · 文库版", notice = "含插图；译者以书内标注为准，收录可能晚于原版发行。"))
    }
    private suspend fun detail(bookId: String, fresh: Boolean = false, rules: ManagedNativeNovel? = rules()): JSONObject =
        mutex.withLock {
            val key = CacheKey(bookId, rules)
            cache[key]?.takeIf { !fresh && SystemClock.elapsedRealtime() - it.at < 60_000 }?.json
                ?: json(bookUrl(bookId, rules), rules).also { cache.put(key, Cached(SystemClock.elapsedRealtime(), it)) }
        }
    private suspend fun <T> result(action: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(action()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(tr("中文文库连接失败，请稍后重试"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "中文文库数据格式异常")) }
    }
    override suspend fun search(keyword: String) = result {
        if (keyword.isBlank()) return@result emptyList<SearchBook>()
        val rules = rules()
        val url = baseUrl.newBuilder().addPathSegments("api/books").useNativePath(rules, "searchPath")
            .addQueryParameter(rules?.get("searchParam") ?: "q", keyword.trim())
            .addQueryParameter("page", "1").addQueryParameter("limit", "24").build()
        require(url.queryParameterNames.none { url.queryParameterValues(it).size > 1 }) { "Duplicate source search parameter" }
        val items = json(url, rules).optJSONArray(rules?.get("searchListKey") ?: "items") ?: throw SourceException.ParseError(tr("未返回文库书籍列表"))
        (0 until items.length()).mapNotNull { i -> items.optJSONObject(i)?.let { data ->
            book(data, rules).also { cache.put(CacheKey(it.id, rules), Cached(SystemClock.elapsedRealtime(), data)) }
        } }.distinctBy { it.id }
    }
    private val discoveryContext = context.applicationContext
    private val discovery by lazy { Wenku8Discovery(baseUrl,
        java.io.File(discoveryContext.cacheDir, "wenku8-discover-${baseUrl.toString().hashCode()}.json"),
        ::json, { row -> book(row) }, managedJson = { nativeHttp.json(it) },
        fixedMetadataBook = { row, profile -> book(row, profile, discovered = true) }) }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = result { discovery.catalog(rules()?.forOperation("discover")) }
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result { discovery.discover(query, rules()?.forOperation("discover")) }
    override suspend fun getDetail(bookId: String) = result {
        val rules = rules()
        book(detail(bookId, rules = rules), rules)
    }
    override suspend fun refreshNovelDetail(bookId: String) = result {
        val rules = rules()
        book(detail(bookId, fresh = true, rules = rules), rules)
    }
    override suspend fun getDownloadInfo(bookId: String) = result {
        val rules = rules()
        val linkKey = rules?.get("downloadLinkKey")
        // A search result is metadata, not proof that this exact book has an authorized file URL.
        val data = detail(bookId, fresh = linkKey != null, rules = rules)
        val title = book(data, rules).title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (linkKey == null) {
            DownloadInfo(bookUrl(bookId).newBuilder().addPathSegment("download").build().toString(),
                "$title.epub", "epub", referer = baseUrl.toString())
        } else {
            require(data.optLong("id").toString() == bookId) { "Book detail changed identity before EPUB download" }
            val raw = data.opt(linkKey) as? String ?: error("Authorized direct EPUB link is unavailable")
            val link = wenkuManagedEpubLink(baseUrl, bookId, raw)
            DownloadInfo(ManagedPublicTransfer.bookUrl(link, "epub"), "$title.epub", "epub")
        }
    }
    // ── 在线阅读：EPUB → 章节目录 / 正文 / 插图（不写入书架） ──────────────
    private suspend fun ensureEpub(bookId: String): File = withContext(Dispatchers.IO) {
        if (!epubDir.exists() && !epubDir.mkdirs()) throw IOException("无法创建文库在线缓存目录")
        val target = File(epubDir, "book-$bookId.epub")
        val age = System.currentTimeMillis() - target.lastModified()
        if (target.exists() && target.length() > 1024 && age in 0..(7 * 24 * 60 * 60 * 1000L)) return@withContext target
        val partial = File(epubDir, "book-$bookId.epub.part")
        try {
            val url = bookUrl(bookId).newBuilder().addPathSegment("download").build()
            val request = Request.Builder().url(url).header("Referer", baseUrl.toString())
                .header("Accept", "application/octet-stream").build()
            http.newCall(request).executeCancellable().use { response ->
                if (!response.isSuccessful) throw SourceException.NetworkError(tr("中文文库在线阅读下载失败 HTTP ${response.code}"))
                val body = response.body ?: throw IOException("文库 EPUB 响应为空")
                var total = 0L
                body.byteStream().use { input -> FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > 300L * 1024 * 1024) throw IOException("文库 EPUB 超过 300MB，已中止")
                        output.write(buffer, 0, read)
                    }
                } }
                if (total < 1024) throw IOException("文库 EPUB 内容过短")
            }
            if (target.exists() && !target.delete()) throw IOException("无法覆盖文库在线缓存")
            if (!partial.renameTo(target)) throw IOException("无法写入文库在线缓存")
            target
        } catch (e: CancellationException) {
            partial.delete()
            throw e
        } catch (e: Exception) {
            partial.delete()
            throw e
        }
    }

    private fun normalizeEntry(base: String, href: String): String {
        val raw = try {
            URLDecoder.decode(href.substringBefore('#').substringBefore('?'), "UTF-8")
        } catch (_: Exception) { href.substringBefore('#').substringBefore('?') }
        val combined = if (base.isBlank() || raw.startsWith("/")) raw.trimStart('/') else "$base/$raw"
        val parts = java.util.ArrayDeque<String>()
        combined.split('/').forEach { part -> when (part) {
            "", "." -> Unit
            ".." -> parts.pollLast()
            else -> parts.addLast(part)
        } }
        return parts.joinToString("/")
    }

    private fun readZipText(zip: ZipFile, entry: ZipEntry): String {
        val bytes = zip.getInputStream(entry).use { it.readBytes() }
        val utf8 = String(bytes, Charsets.UTF_8)
        if ('\uFFFD' !in utf8) return utf8
        return try { String(bytes, Charset.forName("GB18030")) } catch (_: Exception) { utf8 }
    }

    private fun parseNcx(doc: Document, opfDir: String, titles: MutableMap<String, String>, volumes: MutableMap<String, String>) {
        fun walk(parent: Element, parentTitle: String?) {
            parent.children().filter { it.tagName().equals("navPoint", ignoreCase = true) }.forEach { point ->
                val label = point.selectFirst("navLabel > text")?.text()?.trim().orEmpty()
                val src = point.selectFirst("content")?.attr("src").orEmpty()
                val key = normalizeEntry(opfDir, src)
                if (key.isNotBlank() && label.isNotBlank()) {
                    titles.putIfAbsent(key, label)
                    if (!parentTitle.isNullOrBlank() && parentTitle != label) volumes.putIfAbsent(key, parentTitle)
                }
                if (point.children().any { it.tagName().equals("navPoint", ignoreCase = true) }) walk(point, label)
            }
        }
        doc.selectFirst("navMap")?.let { walk(it, null) }
    }

    private fun parseNav(doc: Document, opfDir: String, titles: MutableMap<String, String>) {
        doc.select("nav a[href]").forEach { a ->
            val key = normalizeEntry(opfDir, a.attr("href"))
            val label = a.text().trim()
            if (key.isNotBlank() && label.isNotBlank()) titles.putIfAbsent(key, label)
        }
    }

    private suspend fun parseEpubZip(zip: EpubZip, bookId: String): Triple<String, List<OnlineChapter>, Boolean> {
        if (!zip.has("META-INF/container.xml")) throw SourceException.ParseError("文库 EPUB 缺少 container.xml")
        val containerDoc = Jsoup.parse(zip.readText("META-INF/container.xml"), "", Parser.xmlParser())
        val opfPath = containerDoc.selectFirst("rootfile")?.attr("full-path")?.takeIf(String::isNotBlank)
            ?: throw SourceException.ParseError("文库 EPUB 缺少 OPF 路径")
        if (!zip.has(opfPath)) throw SourceException.ParseError("文库 EPUB 缺少 OPF 文件")
        val opfDir = opfPath.substringBeforeLast('/', "")
        val opfDoc = Jsoup.parse(zip.readText(opfPath), "", Parser.xmlParser())
        val manifest = HashMap<String, String>()
        opfDoc.select("manifest > item").forEach { item ->
            manifest[item.attr("id")] = item.attr("href")
        }
        val titles = LinkedHashMap<String, String>()
        val volumes = HashMap<String, String>()
        val navHref = opfDoc.selectFirst("manifest > item[properties~=(^| )nav( |$)]")?.attr("href")
            ?: opfDoc.selectFirst("manifest > item[media-type=application/x-dtbncx+xml]")?.attr("href")
        if (!navHref.isNullOrBlank()) {
            val navName = normalizeEntry(opfDir, navHref)
            if (zip.has(navName)) {
                val navDoc = Jsoup.parse(zip.readText(navName), "", Parser.xmlParser())
                if (navName.endsWith(".ncx", ignoreCase = true)) parseNcx(navDoc, opfDir, titles, volumes)
                else parseNav(navDoc, opfDir, titles)
            }
        }
        val chapters = ArrayList<OnlineChapter>()
        var needsBodyFallback = false
        opfDoc.select("spine > itemref").forEach { ref ->
            val href = manifest[ref.attr("idref")] ?: return@forEach
            val entryName = normalizeEntry(opfDir, href)
            if (!zip.has(entryName)) return@forEach
            val title = titles[entryName]?.takeIf(String::isNotBlank)
                ?: if (zip is RemoteZipReaderAdapter) {
                    needsBodyFallback = true
                    return@forEach
                } else Jsoup.parse(zip.readText(entryName), "", Parser.xmlParser())
                    .selectFirst("title")?.text()?.trim()
                ?: return@forEach
            chapters.add(OnlineChapter("$bookId/${chapters.size}", title, entryName, volumes[entryName], chapters.size))
        }
        if (chapters.isEmpty()) throw SourceException.ParseError("文库 EPUB 未解析出章节")
        return Triple(opfDir, chapters, needsBodyFallback)
    }

    private suspend fun parseEpub(file: File, bookId: String): OnlineEpub = ZipFile(file).use { zip ->
        val (opfDir, chapters, _) = parseEpubZip(FileEpubZip(zip), bookId)
        OnlineEpub(file, file.lastModified(), opfDir, chapters)
    }

    /** 通过 Range 读取远端 ZIP 目录与导航 XML，避免为列目录整本下载 EPUB。 */
    private suspend fun remoteChapters(bookId: String): List<OnlineChapter> {
        val cached = File(epubDir, "book-$bookId.epub")
        if (cached.exists() && cached.length() > 1024 &&
            System.currentTimeMillis() - cached.lastModified() in 0..(7 * 24 * 60 * 60 * 1000L)
        ) {
            return epubIndex(bookId).chapters
        }
        val downloadUrl = bookUrl(bookId).newBuilder().addPathSegment("download").build()
        return withContext(Dispatchers.IO) {
            val rangeFetch: suspend (String, Long, Long) -> Pair<String?, ByteArray> = { range, from, to ->
                val request = Request.Builder().url(downloadUrl)
                    .header("Referer", baseUrl.toString())
                    .header("Range", "bytes=$range")
                    .build()
                http.newCall(request).executeCancellable().use { response ->
                    if (response.code != 206 && response.code != 200) {
                        throw SourceException.NetworkError("中文文库目录请求失败 HTTP ${response.code}")
                    }
                    if (response.code == 200 && from > 0) throw IOException("文库服务器不支持 Range 请求")
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    (response.header("Content-Range") to bytes)
                }
            }
            val fetchRange: suspend (Long, Long) -> ByteArray = { from, to ->
                rangeFetch("$from-$to", from, to).second
            }
            runCatching {
                val (rangeHeader, tailBytes) = rangeFetch("-65536", -1, -1)
                if (rangeHeader.isNullOrBlank()) throw IOException("文库服务器未返回 Content-Range")
                val reader = RemoteZipReader.open(tailBytes, rangeHeader, fetchRange)
                    ?: throw IOException("文库 EPUB 中央目录不可用")
                val adapter = RemoteZipReaderAdapter(reader)
                val (_, chapters, needsBodyFallback) = parseEpubZip(adapter, bookId)
                if (needsBodyFallback) throw IOException("文库 EPUB 导航信息不完整")
                chapters
            }.getOrElse { epubIndex(bookId).chapters }
        }
    }

    private inner class RemoteZipReaderAdapter(private val reader: RemoteZipReader) : EpubZip {
        override suspend fun has(name: String): Boolean = reader.has(name)
        override suspend fun readText(name: String): String {
            val bytes = reader.readBytes(name)
            val utf8 = String(bytes, Charsets.UTF_8)
            return if ('\uFFFD' !in utf8) utf8
            else try { String(bytes, Charset.forName("GB18030")) } catch (_: Exception) { utf8 }
        }
    }

    private suspend fun epubIndex(bookId: String): OnlineEpub = withContext(Dispatchers.IO) {
        val file = ensureEpub(bookId)
        epubCache.get(bookId)?.takeIf { it.file == file && it.modified == file.lastModified() }?.let { return@withContext it }
        epubLock(bookId).withLock {
            epubCache.get(bookId)?.takeIf { it.file == file && it.modified == file.lastModified() }?.let { return@withContext it }
            parseEpub(file, bookId).also { epubCache.put(bookId, it) }
        }
    }

    private fun extractImage(zip: ZipFile, entryName: String, chapterHref: String): File? {
        val base = chapterHref.substringBeforeLast('/', "")
        val name = normalizeEntry(base, entryName)
        val entry = zip.getEntry(name) ?: zip.getEntry(entryName) ?: return null
        if (!epubDir.exists() && !epubDir.mkdirs()) return null
        val imageDir = File(epubDir, "images")
        if (!imageDir.exists() && !imageDir.mkdirs()) return null
        val ext = entryName.substringAfterLast('.', "jpg").lowercase().takeIf { it.length in 3..5 } ?: "jpg"
        val digest = MessageDigest.getInstance("MD5").digest(name.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val out = File(imageDir, "$digest.$ext")
        if (out.exists() && out.length() == entry.size) return out
        zip.getInputStream(entry).use { input -> FileOutputStream(out).use { output -> input.copyTo(output, 64 * 1024) } }
        return out
    }

    private fun chapterContent(index: OnlineEpub, chapter: OnlineChapter): NovelChapterContent = ZipFile(index.file).use { zip ->
        val entry = zip.getEntry(chapter.href) ?: throw SourceException.ParseError("文库章节文件缺失")
        val doc = Jsoup.parse(readZipText(zip, entry), "", Parser.xmlParser())
        val body = doc.selectFirst("body") ?: doc
        val blocks = ArrayList<NovelChapterBlock>()
        val pending = StringBuilder()
        fun flush(heading: Boolean = false) {
            val text = pending.toString().replace('\u3000', ' ').replace(Regex("\\s+"), " ").trim()
            pending.setLength(0)
            if (text.isBlank()) return
            val last = blocks.lastIndex
            if (heading && last >= 0 && blocks[last].imageUrl == null) {
                blocks[last] = blocks[last].copy(isHeading = true)
            } else {
                blocks.add(NovelChapterBlock(text = text, isHeading = heading))
            }
        }
        val skipTags = setOf<String>("script", "style", "head")
        val boundaryTags = setOf<String>("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "br", "section", "article")
        val headingTags = setOf<String>("h1", "h2", "h3", "h4", "h5", "h6")
        fun walk(node: Node) {
            when (node) {
                is TextNode -> pending.append(node.text())
                is Element -> {
                    val tag = node.tagName().lowercase()
                    if (tag in skipTags) return
                    if (tag == "img") {
                        flush()
                        val src = node.attr("src").ifBlank { node.attr("data-src") }
                        if (src.isNotBlank()) {
                            extractImage(zip, src, chapter.href)?.let { file ->
                                blocks.add(NovelChapterBlock(imageUrl = file.toURI().toString()))
                            }
                        }
                        return
                    }
                    node.childNodes().forEach(::walk)
                    if (tag in boundaryTags) flush(tag in headingTags)
                }
                else -> node.childNodes().forEach(::walk)
            }
        }
        walk(body)
        flush()
        if (blocks.isEmpty()) throw SourceException.ParseError("文库章节正文为空")
        if (blocks.firstOrNull()?.text != chapter.title) {
            blocks.add(0, NovelChapterBlock(text = chapter.title, isHeading = true))
        }
        NovelChapterContent(blocks.joinToString("\n\n") { it.text }, blocks)
    }

    override suspend fun getChapters(bookId: String) = result {
        remoteChapters(bookId).map { ComicChapter(it.id, it.title, it.volume, it.order.toFloat()) }
    }

    override suspend fun getChapterImages(chapterId: String) = result { emptyList<String>() }

    override suspend fun getChapterContent(chapterId: String) = result {
        val bookId = chapterId.substringBefore('/')
        val position = chapterId.substringAfter('/').toIntOrNull()
            ?: throw SourceException.ParseError(tr("无效的文库章节标识"))
        val index = epubIndex(bookId)
        val chapter = index.chapters.getOrNull(position)
            ?: throw SourceException.ParseError(tr("文库章节不存在"))
        chapterContent(index, chapter)
    }

    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true
}
