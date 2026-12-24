package com.example.source.parser

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.net.URLEncoder

/**
 * Legado（开源阅读 / AzukiReader）书源规则求值器。
 *
 * 语义移植自 AzukiReader 的 `AnalyzeRule` / `AnalyzeByJSoup` / `AnalyzeByJSonPath` /
 * `AnalyzeUrl`：把社区书源里常见的规则写法统一成「规则链 → 列表 / 首个值」。
 *
 * 支持：
 * - 默认规则段：`class.x.0` / `tag.a.1` / `id.x` / `text.关键词` / `children` / `all`，
 *   位置索引 `0`、`-1`、`!0` 排除、`[0,1]`、`[1:5]`、`[-1:0]` 反向；`-` 前缀倒序
 * - 内容段：`text` / `ownText` / `textNodes` / `html` / `all` / `href` / `src` / 任意属性
 * - `@css:选择器@属性`、`@xpath:` / `/` 开头 XPath、`@json:` / `$.` / `$[` JSONPath
 * - 连接符：`||` 取第一个有值、`&&` 合并、`%%` 交替合并
 * - 正则：`##正则##替换`、`###` 只替换第一个
 * - 脚本：`@js:` 与 `<js>...</js>`（交给 [LegadoJsRule] / QuickJS 求值）
 * - URL 模板：`{{key}}`、`{{page}}`、`{{searchKey}}`、`{{searchPage}}`、
 *   `{{java.base64Encode(key)}}`、`{{java.encodeURI(key)}}`、`{{(page-1)*20}}` 等，
 *   以及 `,{ "method":"POST","body":"...","charset":"gbk","headers":{...} }` 选项
 */
object LegadoAnalyzer {

    private const val MAX_ITEMS = 1500
    private const val MAX_VALUE = 1_500_000

    /** 对整页响应求值（列表规则 / 单值规则共用）。 */
    suspend fun evalList(
        rule: String,
        raw: String,
        baseUrl: String,
        key: String = "",
        page: Int = 1,
        jsLib: String = "",
    ): List<String> {
        val r = rule.trim()
        if (r.isEmpty() || raw.isEmpty()) return emptyList()
        return evalChain(r, Subject.Raw(raw), baseUrl, key, page, jsLib).take(MAX_ITEMS)
    }

    /** 取第一个非空值（字段规则使用）。 */
    suspend fun evalFirst(
        rule: String,
        raw: String,
        baseUrl: String,
        key: String = "",
        page: Int = 1,
        jsLib: String = "",
    ): String? = evalList(rule, raw, baseUrl, key, page, jsLib).firstOrNull { it.isNotBlank() }

    // ───────────────────────────── 规则链 ─────────────────────────────

    private sealed interface Subject {
        data class Raw(val text: String) : Subject
        data class Elem(val element: Element) : Subject
    }

    private data class Part(val text: String, val isJs: Boolean)

    private fun subjectText(subject: Subject): String = when (subject) {
        is Subject.Raw -> subject.text
        is Subject.Elem -> subject.element.outerHtml()
    }

    /**
     * 把规则拆成「普通规则段 + @js:/<js> 脚本段」。
     * 与 Legado 一致：`&&` / `||` 组内的 `@js:` 属于该分支（先取左侧 HTML 再交给 JS），
     * 只有在顶层（不在 [] 括号内）遇到 `@js:` / `<js>` 才拆成前后两段。
     */
    private fun splitJs(rule: String): List<Part> {
        val parts = ArrayList<Part>()
        var start = 0
        var depth = 0
        var i = 0
        while (i < rule.length) {
            val c = rule[i]
            when (c) {
                '[', '(' -> depth++
                ']', ')' -> if (depth > 0) depth--
            }
            if (depth == 0) {
                val jsIdx = if (rule.regionMatches(i, "@js:", 0, 4, ignoreCase = true)) i else -1
                val tagIdx = if (rule.regionMatches(i, "<js>", 0, 4, ignoreCase = true)) i else -1
                if (jsIdx == i) {
                    if (i > start) parts.add(Part(rule.substring(start, i), false))
                    parts.add(Part(rule.substring(i + 4), true))
                    start = rule.length
                    break
                }
                if (tagIdx == i) {
                    val close = rule.indexOf("</js>", i + 4, ignoreCase = true)
                    if (i > start) parts.add(Part(rule.substring(start, i), false))
                    if (close < 0) {
                        parts.add(Part(rule.substring(i + 4), true))
                        start = rule.length
                        break
                    }
                    parts.add(Part(rule.substring(i + 4, close), true))
                    start = close + 5
                    i = start
                    continue
                }
            }
            i++
        }
        if (start < rule.length) parts.add(Part(rule.substring(start), false))
        return parts.filter { it.isJs || it.text.isNotBlank() }
    }

    private suspend fun evalChain(
        rule: String,
        subject: Subject,
        baseUrl: String,
        key: String,
        page: Int,
        jsLib: String,
    ): List<String> {
        val parts = splitJs(rule)
        if (parts.isEmpty()) return emptyList()
        var current: List<String> = emptyList()
        var first = true
        for (part in parts) {
            if (part.isJs) {
                val input: Any? = when {
                    first -> subjectText(subject)
                    current.size == 1 -> current[0]
                    current.isEmpty() -> null
                    else -> JSONArray(current).toString()
                }
                val js = part.text.trim()
                current = if (first) {
                    LegadoJsRule.evalList("@js:$js", input, baseUrl, key, page, jsLib)
                } else {
                    val single = LegadoJsRule.evalFirst("@js:$js", input, baseUrl, key, page, jsLib)
                    if (single != null) listOf(single) else emptyList()
                }
                first = false
            } else {
                val text = part.text.trim()
                if (text.isEmpty()) continue
                current = if (first) {
                    evalSelector(text, subject, baseUrl, key, page, jsLib)
                } else {
                    current.flatMap { value ->
                        evalSelector(text, Subject.Raw(value), baseUrl, key, page, jsLib)
                    }
                }
                first = false
            }
        }
        return current.filter { it.isNotBlank() }.map { it.trim().take(MAX_VALUE) }
    }

    /** 普通规则段（可能含 && / || / %% 与 ## 正则）。 */
    private suspend fun evalSelector(
        rule: String,
        subject: Subject,
        baseUrl: String,
        key: String,
        page: Int,
        jsLib: String,
    ): List<String> {
        val branches = splitBranches(rule)
        val results = ArrayList<List<String>>()
        for (branch in branches.parts) {
            val value = evalBranch(branch, subject, baseUrl, key, page, jsLib)
            if (value.isNotEmpty()) {
                results.add(value)
                if (branches.type == "||") break
            }
        }
        if (results.isEmpty()) return emptyList()
        return when (branches.type) {
            "%%" -> {
                val out = ArrayList<String>()
                val max = results.maxOf { it.size }
                for (i in 0 until max) results.forEach { if (i < it.size) out.add(it[i]) }
                out
            }
            else -> results.flatten()
        }
    }

    private data class Branches(val parts: List<String>, val type: String)

    /** 与 Legado RuleAnalyzer.splitRule 一致：括号内的连接符不拆分。 */
    private fun splitBranches(rule: String): Branches {
        val parts = ArrayList<String>()
        var bracket = 0
        var paren = 0
        var start = 0
        var type = "&&"
        var i = 0
        while (i < rule.length) {
            val c = rule[i]
            when (c) {
                '[', '(', '{' -> bracket++
                ']', ')', '}' -> if (bracket > 0) bracket--
                '&', '|', '%' -> if (bracket == 0 && paren == 0 && i + 1 < rule.length && rule[i + 1] == c) {
                    val sep = rule.substring(i, i + 2)
                    if (sep == "&&" || sep == "||" || sep == "%%") {
                        val piece = rule.substring(start, i).trim()
                        if (piece.isNotEmpty()) parts.add(piece)
                        if (sep == "||") type = "||"
                        else if (sep == "%%" && type != "||") type = "%%"
                        i += 2
                        start = i
                        continue
                    }
                }
            }
            i++
        }
        val tail = rule.substring(start).trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return Branches(parts, type)
    }

    private suspend fun evalBranch(
        branch: String,
        subject: Subject,
        baseUrl: String,
        key: String,
        page: Int,
        jsLib: String,
    ): List<String> {
        var rulePart = branch
        var regex: String? = null
        var replacement = ""
        var replaceFirst = false
        if (rulePart.contains("##")) {
            val pieces = rulePart.split("##")
            rulePart = pieces[0].trim()
            if (pieces.size > 1) regex = pieces[1]
            if (pieces.size > 2) replacement = pieces[2]
            if (pieces.size > 3) replaceFirst = true
        }
        if (rulePart.isEmpty()) return emptyList()
        val raw = if (rulePart.contains("@js:", ignoreCase = true) || rulePart.contains("<js>", ignoreCase = true)) {
            evalInlineJs(rulePart, subject, baseUrl, key, page, jsLib)
        } else evalCore(rulePart, subject, baseUrl, key, page, jsLib)
        if (regex.isNullOrEmpty()) return raw
        val compiled = try {
            Regex(regex)
        } catch (_: Exception) {
            return raw
        }
        return raw.map { value ->
            try {
                if (replaceFirst) compiled.replaceFirst(value, replacement) else compiled.replace(value, replacement)
            } catch (_: Exception) {
                value
            }
        }
    }

    /** 分支内的 `前缀@js:脚本`：先对前缀求值，再把结果作为 result 交给 JS。 */
    private suspend fun evalInlineJs(rule: String, subject: Subject, baseUrl: String, key: String, page: Int, jsLib: String): List<String> {
        val idx = rule.indexOf("@js:", ignoreCase = true)
        if (idx < 0) {
            // <js>...</js> 形式
            val start = rule.indexOf("<js>", ignoreCase = true)
            val end = rule.indexOf("</js>", start + 4, ignoreCase = true).takeIf { it > 0 } ?: rule.length
            val prefix = rule.substring(0, start).trim()
            val js = rule.substring(start + 4, end).trim()
            val seed = if (prefix.isEmpty()) subjectText(subject) else evalCore(prefix, subject, baseUrl, key, page, jsLib).joinToString("\n")
            return LegadoJsRule.evalList("@js:$js", if (prefix.isEmpty()) subjectText(subject) else seed, baseUrl, key, page, jsLib)
        }
        val prefix = rule.substring(0, idx).trim()
        val js = rule.substring(idx + 4).trim()
        return if (prefix.isEmpty()) {
            LegadoJsRule.evalList("@js:$js", subjectText(subject), baseUrl, key, page, jsLib)
        } else {
            val left = evalCore(prefix, subject, baseUrl, key, page, jsLib)
            val input: Any? = when (left.size) {
                0 -> null
                1 -> left[0]
                else -> JSONArray(left).toString()
            }
            val single = LegadoJsRule.evalFirst("@js:$js", input, baseUrl, key, page, jsLib)
            if (single != null) listOf(single) else emptyList()
        }
    }

    private suspend fun evalCore(
        rule: String,
        subject: Subject,
        baseUrl: String,
        key: String,
        page: Int,
        jsLib: String,
    ): List<String> {
        // XPath（Legado 支持 /text()、/@href、/@src 这类后缀内容提取）
        if (rule.startsWith("@xpath:", true) || rule.startsWith("/")) {
            val raw0 = if (rule.startsWith("@xpath:", true)) rule.substring(7).trim() else rule
            var content: String? = null
            var xpath = raw0
            if (raw0.endsWith("/text()")) { content = "text"; xpath = raw0.removeSuffix("/text()") }
            else if (raw0.contains("/@")) { content = raw0.substringAfterLast("/@"); xpath = raw0.substringBeforeLast("/@") }
            if (xpath.isBlank()) xpath = "/"
            val root = when (subject) {
                is Subject.Elem -> subject.element
                is Subject.Raw -> Jsoup.parse(subject.text)
            }
            // 先解析常见简单 XPath（selectXpath 依赖版本且部分表达式不可用）
            runCatching { evalSimpleXpath(root, xpath, content) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
            try {
                val elements = root.selectXpath(xpath).mapNotNull { it as? Element }
                val out = if (content != null) elements.mapNotNull { el ->
                    if (content == "text") el.wholeText().trim().ifBlank { null } else extractContent(el, content)
                } else elements.map { it.outerHtml() }
                if (out.isNotEmpty()) return out
            } catch (_: Exception) {
            }
            return evalSimpleXpath(root, xpath, content)
        }
        // JSONPath
        val textSubject = when (subject) {
            is Subject.Raw -> subject.text
            is Subject.Elem -> null
        }
        if (rule.startsWith("@json:", true) || (textSubject != null && rule.startsWith("$"))) {
            val path = if (rule.startsWith("@json:", true)) rule.substring(6).trim() else rule
            if (textSubject == null) return emptyList()
            return evalJsonPath(textSubject, path)
        }
        // 纯 JSON 对象 + 纯字段名（JS 列表项上常见）
        if (textSubject != null && textSubject.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
            val obj = runCatching { JSONObject(textSubject.trim()) }.getOrNull()
            if (obj != null && rule.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                return listOfNotNull(obj.opt(rule)?.takeUnless { it == JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() })
            }
        }
        // 纯属性/内容（作用于当前元素）
        if (subject is Subject.Elem && !rule.contains('@') && isContentKeyword(rule)) {
            return listOfNotNull(extractContent(subject.element, rule))
        }
        // CSS：与 Legado 一致，列表/选择器规则未显式写 @内容 时保留整个元素 HTML，
        // 否则下游的 name/bookUrl 等字段规则无法从纯文本里再解析链接与标题。
        if (rule.startsWith("@css:", true)) {
            val cssRule = rule.substring(5).trim()
            val at = cssRule.lastIndexOf('@')
            val css = if (at > 0) cssRule.substring(0, at).trim() else cssRule
            val content = if (at > 0) cssRule.substring(at + 1).trim() else "all"
            val root: Element = when (subject) {
                is Subject.Elem -> subject.element
                is Subject.Raw -> Jsoup.parse(subject.text)
            }
            return try {
                root.select(css).mapNotNull { extractContent(it, content) }
            } catch (_: Exception) {
                emptyList()
            }
        }
        // 默认 HTML 规则
        val root: Element = when (subject) {
            is Subject.Elem -> subject.element
            is Subject.Raw -> Jsoup.parse(subject.text)
        }
        return evalHtml(rule, root)
    }

    private val selectorPrefixes = setOf("class", "tag", "id", "text", "children", "all")
    private val plainTags = setOf("a", "img", "p", "span", "div", "li", "ul", "ol", "dd", "dt", "dl", "h1", "h2", "h3", "h4", "h5", "h6", "em", "b", "i", "strong", "tr", "td", "th", "table", "section", "article", "button")

    private fun isContentKeyword(rule: String): Boolean {
        val r = rule.trim()
        if (r in setOf("text", "textNodes", "ownText", "html", "all")) return true
        if (r.contains('.') || r.contains(' ') || r.contains('#') || r.contains('>') || r.contains('[')) return false
        if (r.lowercase() in plainTags) return false
        return r.matches(Regex("[A-Za-z_:][A-Za-z0-9_:\\-]*"))
    }

    /** 兜底：支持最常见的 `//tag[@attr='value']/child/text()`、`//tag/@attr`、`//tag[@attr='v']/a/@href` 形式。 */
    private fun evalSimpleXpath(root: Element, xpath: String, content: String?): List<String> {
        val m = Regex("""^//([A-Za-z][\w-]*)(?:\[@([\w-]+)=['"]([^'"]*)['"]])?(?:/([A-Za-z][\w-]*|@[\w-]+))?$""").find(xpath.trim()) ?: return emptyList()
        val tag = m.groupValues[1]
        val attrName = m.groupValues[2]
        val attrValue = m.groupValues[3]
        val childRaw = m.groupValues[4]
        val childTag = if (childRaw.startsWith("@")) "" else childRaw
        val attrContent = if (childRaw.startsWith("@")) childRaw.removePrefix("@") else ""
        val effectiveContent = if (attrContent.isNotEmpty()) attrContent else content
        val bases = root.getElementsByTag(tag).filter { attrName.isEmpty() || it.attr(attrName) == attrValue }
        val targets = if (childTag.isNotEmpty()) bases.flatMap { it.getElementsByTag(childTag) } else bases
        return when (effectiveContent) {
            "" -> targets.map { it.outerHtml() }
            "text" -> targets.mapNotNull { it.text().trim().ifBlank { null } }
            else -> targets.mapNotNull { extractContent(it, effectiveContent.orEmpty()) }
        }
    }

    private fun evalJsonPath(raw: String, path: String): List<String> {
        val trimmed = raw.trim()
        val p = path.trim()
        val v2 = runCatching { evalJsonPathV2(trimmed, p) }.getOrDefault(emptyList()).filter { it.isNotBlank() }
        if (v2.isNotEmpty()) return v2
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                when (val v = arr.opt(i)) {
                    null, JSONObject.NULL -> {}
                    is JSONObject, is JSONArray -> {
                        val one = runCatching { JsonPathResolver.resolveStringArray(v.toString(), p) }.getOrDefault(emptyList())
                        if (one.isNotEmpty()) out.addAll(one) else out.add(v.toString())
                    }
                    else -> out.add(v.toString())
                }
            }
            return out.filter { it.isNotBlank() }
        }
        return runCatching { JsonPathResolver.resolveStringArray(trimmed, p) }
            .getOrDefault(emptyList()).filter { it.isNotBlank() }
    }

    // ───────────────────────────── HTML 规则 ─────────────────────────────

    private fun evalHtml(rule: String, element: Element): List<String> {
        val parts = rule.split("@").map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isEmpty()) return emptyList()
        // 末段是内容关键字（text/href/src/html…）时是内容段；否则是选择器段，
        // 与 Legado 一致默认返回每个元素的 outerHtml 供后续字段规则继续提取。
        val lastRule = parts[parts.lastIndex]
        val content = lastRule.takeIf { isContentKeyword(it) }
        val selectorParts = if (content == null) parts else parts.dropLast(1)
        var elements = Elements(element)
        for (part in selectorParts) {
            val next = Elements()
            for (el in elements) next.addAll(selectSegment(el, part))
            elements = next
            if (elements.isEmpty()) return emptyList()
        }
        return extractContentList(elements, content ?: "all")
    }

    private fun selectSegment(temp: Element, segment: String): Elements {
        val rule = segment.trim()
        if (rule.isEmpty()) return Elements()
        var reverse = false
        var r = rule
        if (r.startsWith("-") && r.length > 1) {
            reverse = true
            r = r.substring(1).trim()
        }
        val parsed = parseSegment(r)
        var elements: Elements = if (parsed.beforeRule.isEmpty()) {
            temp.children()
        } else {
            val before = parsed.beforeRule
            when {
                before == "children" -> temp.children()
                before.startsWith("class.") && !before.contains(' ') ->
                    temp.getElementsByClass(before.removePrefix("class.").trim())
                before.startsWith("tag.") && !before.contains(' ') ->
                    temp.getElementsByTag(before.removePrefix("tag.").trim())
                before.startsWith("id.") && !before.contains(' ') ->
                    temp.getElementById(before.removePrefix("id.").trim())?.let { Elements(it) } ?: Elements()
                before.startsWith("text.") && !before.contains(' ') ->
                    temp.getElementsContainingOwnText(before.removePrefix("text.").trim())
                before == "all" -> temp.allElements
                before.startsWith("class.") || before.startsWith("tag.") || before.startsWith("id.") || before.startsWith("text.") -> {
                    // 带空格的复合写法：class.a b → CSS .a.b（Legado 兼容写法）
                    val converted = convertLooseSelector(before)
                    try { temp.select(converted) } catch (_: Exception) { Elements() }
                }
                else -> try { temp.select(before) } catch (_: Exception) { Elements() }
            }
        }
        if (parsed.mode != ' ' && parsed.indices.isNotEmpty()) {
            elements = applyIndices(elements, parsed.mode, parsed.indices)
        }
        if (reverse) {
            val list = elements.toMutableList().asReversed()
            val out = Elements()
            list.forEach { out.add(it) }
            elements = out
        }
        return elements
    }

    private fun convertLooseSelector(rule: String): String {
        // class.view-main readForm -> .view-main.readForm
        val tokens = rule.split(Regex("\\s+")).filter { it.isNotBlank() }
        return tokens.joinToString("") { token ->
            when {
                token.startsWith("class.") -> "." + token.removePrefix("class.")
                token.startsWith("tag.") -> token.removePrefix("tag.")
                token.startsWith("id.") -> "#" + token.removePrefix("id.")
                else -> token
            }
        }
    }

    private data class Segment(val beforeRule: String, val mode: Char, val indices: List<Any>)

    private fun parseSegment(segment: String): Segment {
        var s = segment.trim()
        // [..] 索引写法
        val open = s.lastIndexOf('[')
        if (open > 0 && s.endsWith("]")) {
            val spec = s.substring(open + 1, s.length - 1).trim()
            if (spec.isNotEmpty() && spec.all { it.isDigit() || it == '-' || it == ',' || it == ':' || it == '!' || it == ' ' }) {
                var body = spec
                var mode = '.'
                if (body.startsWith("!")) { mode = '!'; body = body.substring(1) }
                val indices = parseIndexList(body)
                if (indices.isNotEmpty()) return Segment(s.substring(0, open).trim(), mode, indices)
            }
        }
        // 尾部 .N / !N / :N 连写
        val m = Regex("^(.*?)((?:[.!:]-?\\d+)+)$").find(s)
        if (m != null) {
            val head = m.groupValues[1]
            val tail = m.groupValues[2]
            val mode = if (tail.contains('!')) '!' else '.'
            val nums = Regex("-?\\d+").findAll(tail).mapNotNull { it.value.toIntOrNull() }.toList()
            if (nums.isNotEmpty() && (head.isNotEmpty() || tail.startsWith(".") || tail.startsWith("!") || tail.startsWith(":"))) {
                return Segment(head.trim(), mode, nums)
            }
        }
        return Segment(s, ' ', emptyList())
    }

    private fun parseIndexList(spec: String): List<Any> {
        val out = ArrayList<Any>()
        for (piece in spec.split(',')) {
            val p = piece.trim()
            if (p.isEmpty()) continue
            if (p.contains(':')) {
                val segs = p.split(':').map { it.trim() }
                val start = segs.getOrNull(0)?.toIntOrNull()
                val end = segs.getOrNull(1)?.toIntOrNull()
                val step = segs.getOrNull(2)?.toIntOrNull() ?: 1
                out.add(Triple(start, end, step))
            } else {
                p.toIntOrNull()?.let { out.add(it) }
            }
        }
        return out
    }

    private fun applyIndices(elements: Elements, mode: Char, indices: List<Any>): Elements {
        val len = elements.size
        if (len == 0) return elements
        val picked = LinkedHashSet<Int>()
        fun normalize(v: Int): Int? = when {
            v in 0 until len -> v
            v < 0 && len >= -v -> v + len
            else -> null
        }
        for (item in indices) {
            when (item) {
                is Int -> normalize(item)?.let { picked.add(it) }
                is Triple<*, *, *> -> {
                    var start = (item.first as? Int) ?: 0
                    var end = (item.second as? Int) ?: (len - 1)
                    var step = (item.third as? Int) ?: 1
                    if (start < 0) start += len
                    if (end < 0) end += len
                    if (start >= len) start = len - 1
                    if (start < 0) start = 0
                    if (end >= len) end = len - 1
                    if (end < 0) end = 0
                    if (step == 0) step = 1
                    if (start == end || kotlin.math.abs(step) >= len) {
                        picked.add(start)
                    } else {
                        val actualStep = if (step > 0) step else if (-step < len) step + len else 1
                        if (end > start) {
                            var k = start
                            while (k <= end) { picked.add(k); k += actualStep }
                        } else {
                            var k = start
                            while (k >= end) { picked.add(k); k -= actualStep }
                        }
                    }
                }
            }
        }
        val out = Elements()
        if (mode == '!') {
            for (k in 0 until len) if (k !in picked) out.add(elements[k])
        } else {
            for (k in picked) if (k in 0 until len) out.add(elements[k])
        }
        return out
    }

    private fun evalJsonPathV2(jsonStr: String, path: String): List<String> {
        val root: Any = if (jsonStr.trimStart().startsWith("[")) JSONArray(jsonStr) else JSONObject(jsonStr)
        var current: List<Any?> = listOf(root)
        var p = path.trim().removePrefix("$")
        if (p.startsWith("..")) { /* keep recursive-descent marker */ } else p = p.removePrefix(".")
        if (p.isEmpty()) return emptyList()
        var i = 0
        while (i < p.length) {
            when {
                p.startsWith("..", i) -> {
                    i += 2
                    val m = Regex("[A-Za-z0-9_\\-\\u4e00-\\u9fff]+").find(p, i) ?: break
                    val key = m.value
                    i = m.range.last + 1
                    val next = ArrayList<Any?>()
                    fun walk(o: Any?) {
                        when (o) {
                            is JSONObject -> {
                                if (o.has(key)) next.add(o.opt(key))
                                for (k in o.keys()) walk(o.opt(k))
                            }
                            is JSONArray -> for (j in 0 until o.length()) walk(o.opt(j))
                        }
                    }
                    current.forEach { walk(it) }
                    current = next
                }
                p.startsWith("[*]", i) -> {
                    i += 3
                    val next = ArrayList<Any?>()
                    current.forEach { o -> if (o is JSONArray) for (j in 0 until o.length()) next.add(o.opt(j)) }
                        .also { if (current.any { it is JSONObject }) current.filterIsInstance<JSONObject>().forEach { o -> for (k in o.keys()) if (o.opt(k) is JSONArray) for (j in 0 until (o.opt(k) as JSONArray).length()) next.add((o.opt(k) as JSONArray).opt(j)) } }
                    current = next
                }
                p.startsWith("[", i) -> {
                    val close = p.indexOf(']', i)
                    if (close < 0) break
                    val idx = p.substring(i + 1, close).trim().toIntOrNull()
                    i = close + 1
                    if (idx == null) continue
                    val next = ArrayList<Any?>()
                    current.forEach { o -> if (o is JSONArray) next.add(o.opt(idx)) }
                    current = next
                }
                p[i] == '.' -> i++
                else -> {
                    val m = Regex("[A-Za-z0-9_\\-\\u4e00-\\u9fff]+").find(p, i) ?: break
                    val key = m.value
                    i = m.range.last + 1
                    val next = ArrayList<Any?>()
                    current.forEach { o ->
                        when (o) {
                            is JSONObject -> if (o.has(key)) next.add(o.opt(key))
                            is JSONArray -> for (j in 0 until o.length()) (o.opt(j) as? JSONObject)?.let { if (it.has(key)) next.add(it.opt(key)) }
                        }
                    }
                    current = next
                }
            }
            current = current.filter { it != null && it != JSONObject.NULL }
        }
        val out = ArrayList<String>()
        current.forEach { v ->
            when (v) {
                is JSONObject, is JSONArray -> out.add(v.toString())
                else -> out.add(v.toString())
            }
        }
        return out
    }

    private fun extractContentList(elements: Elements, lastRule: String): List<String> {
        val out = ArrayList<String>()
        when (lastRule) {
            "text" -> elements.forEach { el -> el.text().trim().takeIf { it.isNotEmpty() }?.let(out::add) }
            "textNodes" -> elements.forEach { el ->
                val nodes = el.textNodes().map { it.text().trim() }.filter { it.isNotEmpty() }
                if (nodes.isNotEmpty()) out.add(nodes.joinToString("\n"))
            }
            "ownText" -> elements.forEach { el -> el.ownText().trim().takeIf { it.isNotEmpty() }?.let(out::add) }
            "html" -> elements.forEach { el ->
                val copy = el.clone()
                copy.select("script, style").remove()
                val html = copy.outerHtml()
                if (html.isNotBlank()) out.add(html)
            }
            "all" -> elements.forEach { el ->
                val html = el.outerHtml()
                if (html.isNotBlank()) out.add(html)
            }
            else -> elements.forEach { el ->
                val v = el.attr(lastRule)
                if (v.isNotBlank() && !out.contains(v)) out.add(v)
            }
        }
        return out
    }

    private fun extractContent(element: Element, content: String): String? {
        val c = content.trim()
        val value = when (c) {
            "text" -> element.text()
            "textNodes" -> element.textNodes().joinToString("\n") { it.text().trim() }.trim()
            "ownText" -> element.ownText()
            "html" -> element.html()
            "all" -> element.outerHtml()
            else -> element.attr(c)
        }
        return value.trim().ifBlank { null }
    }

    // ───────────────────────────── URL 模板 ─────────────────────────────

    data class Request(
        val url: String,
        val method: String = "GET",
        val body: String? = null,
        val charset: String? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    /** 解析 Legado 搜索地址（多行取第一条可用线路）。 */
    fun buildSearchRequest(searchUrl: String, baseUrl: String, key: String, page: Int): Request? {
        val lines = searchUrl.lines().map { it.trim() }.filter { it.isNotBlank() }
        for (line in lines) {
            buildRequest(line, baseUrl, key, page)?.let { return it }
        }
        return null
    }

    fun buildRequest(raw: String, baseUrl: String, key: String, page: Int): Request? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("<js>", true) || text.startsWith("@js:", true)) return null
        var options: JSONObject? = null
        val optIdx = text.indexOf(",{")
        if (optIdx > 0) {
            val candidate = text.substring(optIdx + 1).trim()
            if (candidate.startsWith("{")) {
                val opt = runCatching { JSONObject(candidate) }.getOrNull()
                if (opt != null) {
                    options = opt
                    text = text.substring(0, optIdx).trim()
                }
            }
        }
        val charset = options?.optString("charset", "")?.ifBlank { null }
        val method = options?.optString("method", "GET")?.ifBlank { "GET" }?.uppercase() ?: "GET"
        val headers = parseHeaders(options?.optString("headers", "").orEmpty())
        val enc = charset ?: "UTF-8"
        val filledUrl = fillTemplates(text, key, page, encode = true, charset = enc) ?: return null
        if (filledUrl.contains("{{")) return null
        val bodyRaw = options?.optString("body", "")?.takeIf { it.isNotBlank() }
        val filledBody = bodyRaw?.let { fillTemplates(it, key, page, encode = false, charset = enc) ?: return null }
        val url = resolveUrl(baseUrl, filledUrl)
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
        return Request(url, method, filledBody, charset, headers)
    }

    /** 替换 `{{...}}` 模板；遇到不支持的表达式返回 null。 */
    fun fillTemplates(template: String, key: String, page: Int, encode: Boolean, charset: String): String? {
        val regex = Regex("\\{\\{([\\s\\S]*?)\\}\\}")
        var failed = false
        val out = regex.replace(template) { m ->
            val value = evalTemplateExpr(m.groupValues[1].trim(), key, page, encode, charset)
            if (value == null) failed = true
            value ?: ""
        }
        return if (failed) null else out
    }

    private fun encodeKey(key: String, charset: String): String = try {
        URLEncoder.encode(key, charset)
    } catch (_: Exception) {
        URLEncoder.encode(key, "UTF-8")
    }

    private fun evalTemplateExpr(expr: String, key: String, page: Int, encode: Boolean, charset: String): String? {
        val e = expr.trim()
        return when {
            e == "key" || e == "searchKey" -> if (encode) encodeKey(key, charset) else key
            e == "page" || e == "searchPage" -> page.toString()
            e == "String(page)" -> page.toString()
            e.matches(Regex("java\\.base64Encode\\(\\s*key\\s*\\)")) -> android.util.Base64.encodeToString(
                key.toByteArray(charsetOf(charset)), android.util.Base64.NO_WRAP
            )
            e.matches(Regex("java\\.base64Encode\\(\\s*key\\s*,\\s*[\"']?[\\w-]+[\"']?\\s*\\)")) -> android.util.Base64.encodeToString(
                key.toByteArray(charsetOf(charset)), android.util.Base64.NO_WRAP
            )
            e.matches(Regex("java\\.encodeURI(Component)?\\(\\s*key\\s*\\)")) ||
                e.matches(Regex("encodeURI(Component)?\\(\\s*key\\s*\\)")) -> encodeKey(key, charset)
            e.matches(Regex("java\\.encodeURI(Component)?\\(\\s*key\\s*,\\s*[\"']?[\\w-]+[\"']?\\s*\\)")) -> encodeKey(key, charset)
            else -> evalArithmetic(e, page)?.toString()
        }
    }

    private fun charsetOf(name: String): java.nio.charset.Charset = try {
        java.nio.charset.Charset.forName(name)
    } catch (_: Exception) {
        Charsets.UTF_8
    }

    /** 只支持 + - * / % 与括号、page 标识符的整数运算，避免任意代码执行。 */
    private fun evalArithmetic(expr: String, page: Int): Long? {
        val clean = expr.replace(" ", "")
        val tokens = Regex("\\d+|page|[()+\\-*/%]").findAll(clean).map { it.value }.toList()
        if (tokens.isEmpty() || tokens.joinToString("") != clean) return null
        val parser = ArithParser(tokens, page.toLong())
        val result = parser.parseExpr() ?: return null
        return if (parser.atEnd()) result else null
    }

    private class ArithParser(private val tokens: List<String>, private val page: Long) {
        private var pos = 0
        fun atEnd(): Boolean = pos == tokens.size
        fun parseExpr(): Long? {
            var value = parseTerm() ?: return null
            while (pos < tokens.size && (tokens[pos] == "+" || tokens[pos] == "-")) {
                val op = tokens[pos++]
                val rhs = parseTerm() ?: return null
                value = if (op == "+") value + rhs else value - rhs
            }
            return value
        }
        private fun parseTerm(): Long? {
            var value = parseFactor() ?: return null
            while (pos < tokens.size && (tokens[pos] == "*" || tokens[pos] == "/" || tokens[pos] == "%")) {
                val op = tokens[pos++]
                val rhs = parseFactor() ?: return null
                if ((op == "/" || op == "%") && rhs == 0L) return null
                value = when (op) {
                    "*" -> value * rhs
                    "/" -> value / rhs
                    else -> value % rhs
                }
            }
            return value
        }
        private fun parseFactor(): Long? {
            if (pos >= tokens.size) return null
            val t = tokens[pos++]
            return when {
                t == "page" -> page
                t == "(" -> {
                    val v = parseExpr() ?: return null
                    if (pos >= tokens.size || tokens[pos] != ")") return null
                    pos++
                    v
                }
                t == "-" -> parseFactor()?.let { -it }
                t == "+" -> parseFactor()
                t.all { it.isDigit() } -> t.toLongOrNull()
                else -> null
            }
        }
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        if (text.startsWith("{")) {
            runCatching { JSONObject(text) }.getOrNull()?.let { obj ->
                obj.keys().forEach { k ->
                    val v = obj.opt(k)?.toString().orEmpty()
                    if (k.isNotBlank() && v.isNotBlank()) out[k.trim()] = v
                }
                return out
            }
        }
        text.lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val name = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
            }
        }
        return out
    }

    /** 解析相对地址：`/path` 拼到源站根，其余拼到 base 路径后。 */
    fun resolveUrl(baseUrl: String, url: String): String {
        val u = url.trim()
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) return u
        val base = baseUrl.trim()
        if (base.isEmpty()) return u
        return when {
            u.startsWith("//") -> base.substringBefore("://") + ":" + u
            u.startsWith("/") -> {
                val schemeEnd = base.indexOf("://")
                if (schemeEnd < 0) return base.trimEnd('/') + u
                val hostEnd = base.indexOf('/', schemeEnd + 3)
                (if (hostEnd >= 0) base.substring(0, hostEnd) else base.trimEnd('/')) + u
            }
            else -> base.trimEnd('/') + "/" + u
        }
    }
}
