package com.luofu125.frameglean

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

data class RadarItem(
    val id: String = "",
    val title: String,
    val url: String,
    val summary: String = "",
    val source: String,
    val sourceType: String,
    val points: Long = 0,
    val publishedAt: Long = 0,
)

data class FetchResult(val items: List<RadarItem>, val errors: Map<String, String>)

data class BriefingResult(
    val markdown: String,
    val aiScored: Boolean,
    val scoredCount: Int,
    val note: String = "",
)

/**
 * Kotlin 轻量 Horizon 资讯雷达（DEC-03 / DEC-09 / DEC-12）：
 * - 数据源：RSS（默认+自定义）、Google News RSS、Hacker News（Algolia 官方免费 API，免 Key）、GitHub Trending；
 * - RSS 用 JDK SAX 解析并禁用 DOCTYPE/外部实体（防 XXE），无第三方 XML 依赖；
 * - 抓取：四源并发 + 单源失败不拖垮全局，跨源轮询交织后做规范化 URL 与标题双重去重；
 * - 简报：OpenAI 兼容模型只负责打分与点评（严格 JSON），Markdown 由本地用真实抓取 URL 拼装，避免模型编造链接；
 * - 存储：本地 filesDir/radar/yyyy-MM-dd.md，按日期阅读、复制全文、分享。
 */
object HorizonRadar {
    const val SRC_RSS = "rss"
    const val SRC_GNEWS = "gnews"
    const val SRC_HN = "hn"
    const val SRC_GH = "gh"

    val DEFAULT_RSS_URLS = listOf(
        "https://www.ruanyifeng.com/blog/atom.xml",
        "https://sspai.com/feed",
        "https://www.solidot.org/index.rss",
    )

    fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { code -> runCatching { String(Character.toChars(code)) }.getOrNull() } ?: m.value }

    fun cleanHtml(s: String): String = decodeEntities(s.replace(Regex("<[^>]+>"), " "))
        .replace(Regex("\\s+"), " ").trim()

    private fun parseDateMs(s: String): Long {
        if (s.isBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd",
        )
        for (p in patterns) {
            val r = runCatching { SimpleDateFormat(p, Locale.US).parse(s.trim())?.time ?: 0L }.getOrDefault(0L)
            if (r > 0L) return r
        }
        return 0L
    }

    private class FeedHandler(private val defaultSource: String) : DefaultHandler() {
        val items = ArrayList<RadarItem>()
        private val stack = ArrayDeque<String>()
        private var inEntry = false
        private var entryDepth = 0
        private var currentField: String? = null
        private val buf = StringBuilder()

        private var title = ""
        private var link = ""
        private var atomLink = ""
        private var desc = ""
        private var dateStr = ""
        private var sourceLabel = ""
        private var guid = ""

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = (if (localName.isNullOrBlank()) qName else localName).orEmpty().lowercase()
            stack.addLast(tag)
            if (!inEntry && (tag == "item" || tag == "entry")) {
                inEntry = true
                entryDepth = stack.size
                title = ""; link = ""; atomLink = ""; desc = ""; dateStr = ""; sourceLabel = ""; guid = ""
                currentField = null
                return
            }
            if (inEntry && currentField == null && stack.size == entryDepth + 1) {
                when (tag) {
                    "title", "description", "summary", "content", "encoded",
                    "pubdate", "published", "updated", "date", "source", "guid",
                    -> { currentField = tag; buf.setLength(0) }
                    "link" -> {
                        val rel = attributes?.getValue("rel").orEmpty()
                        val href = attributes?.getValue("href").orEmpty()
                        if (href.isNotBlank() && (rel.isEmpty() || rel == "alternate")) atomLink = href
                        currentField = tag; buf.setLength(0)
                    }
                }
            }
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if (currentField != null && ch != null) buf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = (if (localName.isNullOrBlank()) qName else localName).orEmpty().lowercase()
            if (inEntry && tag == currentField && stack.size == entryDepth + 1) {
                val text = buf.toString().trim()
                when (tag) {
                    "title" -> if (title.isBlank()) title = cleanHtml(text)
                    "link" -> if (text.startsWith("http") && link.isBlank()) link = text
                    "description", "summary", "content", "encoded" -> if (desc.isBlank()) desc = cleanHtml(text)
                    "pubdate", "published", "updated", "date" -> if (dateStr.isBlank()) dateStr = text
                    "source" -> if (text.isNotBlank()) sourceLabel = cleanHtml(text)
                    "guid" -> guid = text
                }
                currentField = null
            }

            if (inEntry && (tag == "item" || tag == "entry") && stack.size == entryDepth) {
                val finalUrl = (link.ifBlank { atomLink }).ifBlank { "" }.trim()
                val t = title.trim()
                if (t.isNotEmpty() && finalUrl.startsWith("http")) {
                    val label = sourceLabel.ifBlank { defaultSource }
                    items.add(
                        RadarItem(
                            title = t.take(200), url = finalUrl,
                            summary = desc.take(320).ifBlank { if (guid.startsWith("http")) "" else guid.take(160) },
                            source = label.take(40), sourceType = SRC_RSS,
                            publishedAt = parseDateMs(dateStr),
                        )
                    )
                }
                inEntry = false
                currentField = null
            }
            if (stack.isNotEmpty()) stack.removeLast()
        }

    }

    /** 解析 RSS 2.0 (<item>) 与 Atom (<entry>)，纯 JVM 可用。 */
    fun parseRssXml(xml: String, sourceLabel: String, maxItems: Int = 30): List<RadarItem> {
        if (xml.isBlank()) return emptyList()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.isXIncludeAware = false
        val parser = factory.newSAXParser()
        val handler = FeedHandler(sourceLabel)
        ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)).use { ins ->
            parser.parse(ins, handler)
        }
        return handler.items.take(maxItems)
    }

    fun parseGoogleNewsXml(xml: String, maxItems: Int = 30): List<RadarItem> =
        parseRssXml(xml, "Google News", maxItems).map { it.copy(sourceType = SRC_GNEWS, source = if (it.source == "Google News") "Google News" else it.source) }

    /** Hacker News Algolia 首页 JSON（hits 数组，免 Key 单请求 30 条）。 */
    fun parseHackerNewsJson(jsonText: String, maxItems: Int = 30): List<RadarItem> {
        val arr = JSONObject(jsonText).optJSONArray("hits") ?: return emptyList()
        val out = ArrayList<RadarItem>()
        for (i in 0 until minOf(arr.length(), maxItems)) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("objectID")
            if (id.isBlank()) continue
            val title = cleanHtml(o.optString("title"))
            if (title.isBlank()) continue
            val url = o.optString("url").takeIf { it.startsWith("http") } ?: "https://news.ycombinator.com/item?id=$id"
            val story = cleanHtml(o.optString("story_text"))
            val points = o.optLong("points", 0)
            val createdSec = o.optLong("created_at_i", 0)
            out.add(
                RadarItem(
                    title = title.take(200), url = url, summary = story.take(260),
                    source = "HN · ${o.optString("author").take(20)}", sourceType = SRC_HN,
                    points = points, publishedAt = if (createdSec > 0) createdSec * 1000 else 0L,
                )
            )
        }
        return out
    }

    /** GitHub Trending HTML 解析（已在真实页面核对 <article> / <h2 href> / <p> / stars today 结构）。 */
    fun parseGithubTrendingHtml(html: String, maxItems: Int = 25): List<RadarItem> {
        val blocks = Regex("<article\\b[^>]*>([\\s\\S]*?)</article>").findAll(html).take(maxItems)
        val out = ArrayList<RadarItem>()
        for (m in blocks) {
            val a = m.groupValues[1]
            val h2 = Regex("<h2\\b[^>]*>([\\s\\S]*?)</h2>").find(a)
            val href = h2?.let { Regex("href=\"([^\"]+)\"").find(it.groupValues[1])?.groupValues?.get(1) }
                ?: Regex("<h2\\b[^>]*>[\\s\\S]*?href=\"([^\"]+)\"").find(a)?.groupValues?.get(1)
                ?: continue
            val path = href.trim().trimEnd('/')
            if (!path.startsWith("/") || path.split('/').size != 3 || path.contains("..")) continue
            val repo = path.trim('/')
            val tail = if (h2 != null) a.substring(h2.range.last + 1) else a
            val p = Regex("<p\\b[^>]*>([\\s\\S]*?)</p>").find(tail)
            val desc = p?.let { cleanHtml(it.groupValues[1]) }.orEmpty()
            val lang = Regex("itemprop=\"programmingLanguage\"[^>]*>([^<]+)<").find(a)?.groupValues?.get(1)?.trim().orEmpty()
            val stars = Regex("([\\d,]+)\\s*stars today").find(a)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull() ?: 0L
            val summary = buildString {
                if (desc.isNotEmpty()) append(desc)
                if (lang.isNotEmpty()) append(if (isNotEmpty()) " · 语言：$lang" else "语言：$lang")
                if (stars > 0) append(" · 今日 Star +").append(stars)
            }
            out.add(
                RadarItem(
                    title = repo, url = "https://github.com$path", summary = summary.take(320),
                    source = "GitHub Trending" + if (lang.isNotEmpty()) " · $lang" else "",
                    sourceType = SRC_GH, points = stars,
                )
            )
        }
        return out
    }

    fun canonicalUrl(url: String): String {
        var u = url.trim().substringBefore('#')
        u = u.replace(Regex("[?&](utm_[^=&]+|spm|ref|feature|share_source)=[^&#]*", RegexOption.IGNORE_CASE), "")
            .replace("?&", "?").trimEnd('?', '&', '/')
        return u.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://").lowercase()
    }

    fun titleKey(title: String): String =
        title.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "").take(64)

    /** 跨源轮询交织，保证进入 AI 评分的候选不会被单一数据源占满。 */
    fun interleave(lists: List<List<RadarItem>>): List<RadarItem> {
        val iters = lists.map { it.iterator() }
        val out = ArrayList<RadarItem>()
        while (true) {
            var added = false
            for (it in iters) {
                if (it.hasNext()) { out.add(it.next()); added = true }
            }
            if (!added) break
        }
        return out
    }

    /** 双重去重（规范化 URL + 标题归一），并重新分配稳定短 ID（n0, n1…）供 AI 映射。 */
    fun dedupe(raw: List<RadarItem>): List<RadarItem> {
        val byUrl = LinkedHashMap<String, RadarItem>()
        for (it in raw) {
            val u = canonicalUrl(it.url)
            val prev = byUrl[u]
            if (u.isBlank() || prev == null || it.points > prev.points) {
                if (u.isNotBlank()) byUrl[u] = it
            }
        }
        val seenTitle = HashSet<String>()
        val out = ArrayList<RadarItem>()
        for (it in byUrl.values) {
            val tk = titleKey(it.title)
            if (tk.isEmpty() || !seenTitle.add(tk)) continue
            out.add(it.copy(id = "n${out.size}"))
        }
        return out
    }

    suspend fun fetchSources(
        enabled: Set<String>,
        customRssUrls: List<String>,
        googleNewsQuery: String = "AI",
        transport: LinkTransport = OkHttpLinkTransport(),
    ): FetchResult = coroutineScope {
        val tasks = ArrayList<Pair<String, kotlinx.coroutines.Deferred<List<RadarItem>>>>()
        val uaHeader = mapOf("Accept" to "application/rss+xml, application/xml, application/json, text/html;q=0.9, */*;q=0.8")

        if (SRC_RSS in enabled) {
            val feeds = (customRssUrls.map { it.trim() }.filter { it.startsWith("http") }.ifEmpty { DEFAULT_RSS_URLS }).distinct().take(8)
            for (feed in feeds) {
                tasks.add("RSS · ${feed.substringAfter("://").substringBefore('/')}" to async(Dispatchers.IO) {
                    parseRssXml(transport.get(feed, uaHeader), feed.substringAfter("://").substringBefore('/'), 20)
                })
            }
        }
        if (SRC_GNEWS in enabled) {
            tasks.add("Google News" to async(Dispatchers.IO) {
                val q = java.net.URLEncoder.encode(googleNewsQuery.trim().ifBlank { "AI" }, "UTF-8").replace("+", "%20")
                val url = "https://news.google.com/rss/search?q=$q&hl=zh-CN&gl=CN&ceid=CN:zh-Hans"
                parseGoogleNewsXml(transport.get(url, uaHeader), 30)
            })
        }
        if (SRC_HN in enabled) {
            tasks.add("Hacker News" to async(Dispatchers.IO) {
                parseHackerNewsJson(transport.get("https://hn.algolia.com/api/v1/search?tags=front_page&hitsPerPage=30", uaHeader), 30)
            })
        }
        if (SRC_GH in enabled) {
            tasks.add("GitHub Trending" to async(Dispatchers.IO) {
                parseGithubTrendingHtml(transport.get("https://github.com/trending", mapOf("User-Agent" to LinkResolver.UA_PC)), 25)
            })
        }

        val allLists = ArrayList<List<RadarItem>>()
        val errors = LinkedHashMap<String, String>()
        for ((label, def) in tasks) {
            try {
                val r = def.await()
                if (r.isNotEmpty()) allLists.add(r) else errors[label] = "empty"
            } catch (e: Exception) {
                errors[label] = (e.message ?: e.javaClass.simpleName).take(80)
            }
        }
        val interleaved = interleave(allLists)
        FetchResult(dedupe(interleaved), errors)
    }

    private fun buildRawBriefing(date: String, items: List<RadarItem>, errors: Map<String, String>, reason: String): String {
        val sb = StringBuilder()
        sb.append("# Horizon 资讯简报 · ").append(date).append("\n\n")
        sb.append("> ").append(reason).append(" 本次共去重收录 ").append(items.size).append(" 条，按数据源分组列出，链接均为实际抓取地址。\n\n")
        val grouped = items.groupBy { it.source }.toList().sortedByDescending { it.second.size }
        for ((src, list) in grouped.take(20)) {
            sb.append("## ").append(src).append("\n\n")
            for (it in list.take(12)) {
                sb.append("- [").append(it.title.replace("\n", " ")).append("](").append(it.url).append(")")
                if (it.points > 0) sb.append("（热度 ").append(it.points).append("）")
                if (it.summary.isNotBlank()) sb.append("  \n  ").append(it.summary.take(140).replace("\n", " "))
                sb.append("\n")
            }
            sb.append("\n")
        }
        if (errors.isNotEmpty()) {
            sb.append("## 数据源异常提示\n\n")
            for ((k, v) in errors) sb.append("- ").append(k).append("：").append(v).append("\n")
        }
        return sb.toString()
    }

    /**
     * AI 评分并拼装 Markdown 简报；AI 未配置或调用失败时自动回退去重聚合简报（不阻塞每日简报产出）。
     */
    suspend fun scoreAndBuildBriefing(
        date: String,
        items: List<RadarItem>,
        aiConfig: AiConfig,
        errors: Map<String, String> = emptyMap(),
        client: OkHttpClient? = null,
    ): BriefingResult {
        val candidates = items.take(40)
        if (!aiConfig.configured) {
            val md = buildRawBriefing(date, candidates, errors, "未配置 AI 模型，已生成去重聚合简报（配置 AI 后可启用智能评分与点评）。")
            return BriefingResult(md, false, 0, "no-ai")
        }

        try {
            val listText = candidates.joinToString("\n") { it ->
                "${it.id} | ${it.source} | ${it.title.take(90)} | ${it.summary.take(80)} | hot=${it.points}"
            }
            val prompt = buildString {
                append("下面是今天从 RSS / Google News / Hacker News / GitHub Trending 去重后的候选资讯，每行格式为「ID | 来源 | 标题 | 摘要 | 热度」。\n")
                append("请按技术/AI 价值、信息密度与行业影响力打分（score 1-10 整数），并为每条写一句不超过 35 字的推荐理由。\n")
                append("严格只输出一个 JSON 对象，不要 Markdown 代码块、不要解释：\n")
                append("{\"summary\":\"今日科技资讯一句话总览（60字内）\",\"items\":[{\"id\":\"n0\",\"score\":8,\"category\":\"AI/开发/商业/科学/其他\",\"comment\":\"一句话推荐理由\"}]}\n\n")
                append("候选列表：\n").append(listText)
            }
            val reply = AiClient.chat(
                aiConfig,
                system = "你是 Horizon 科技资讯主编，擅长从噪音中挑出真正有信息增量的科技新闻并客观打分，严格输出 JSON。",
                user = prompt,
                temperature = 0.3,
                maxTokens = 3800,
                client = client,
            )
            val j = AiClient.parseJsonObj(reply.text)
                ?: throw AiException("briefing JSON parse failed", hintRes = R.string.ai_err_bad_json)
            val summary = j.optString("summary").trim()
            val scoreMap = HashMap<String, Triple<Int, String, String>>()
            val arr: JSONArray = j.optJSONArray("items") ?: JSONArray()
            val knownIds = candidates.map { it.id }.toHashSet()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id !in knownIds) continue // 忽略模型编造的不存在的 ID
                val sc = o.optInt("score", 0).coerceIn(1, 10)
                scoreMap[id] = Triple(sc, o.optString("comment").trim(), o.optString("category").trim())
            }
            if (scoreMap.isEmpty()) throw AiException("no valid scored items")

            val scored = candidates.filter { it.id in scoreMap }
                .map { it to scoreMap[it.id]!! }
                .sortedWith(compareByDescending<Pair<RadarItem, Triple<Int, String, String>>> { it.second.first }.thenByDescending { it.first.points })

            val selected = run {
                val high = scored.filter { it.second.first >= 6 }.take(12)
                if (high.size >= 4) high else scored.take(minOf(8, scored.size))
            }
            val selectedIds = selected.map { it.first.id }.toHashSet()
            val rest = scored.filter { it.first.id !in selectedIds }.take(12)

            val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
            val sb = StringBuilder()
            sb.append("# Horizon 资讯简报 · ").append(date).append("\n\n")
            sb.append("- 生成时间：").append(now).append("\n")
            sb.append("- 评分方式：AI 智能评分（模型 ").append(reply.model).append("，覆盖 ").append(scored.size).append(" 条）\n")
            sb.append("- 数据基础：多源抓取去重后 ").append(items.size).append(" 条，精选 ").append(selected.size).append(" 条\n\n")
            sb.append("## 今日总览\n\n").append(if (summary.isNotBlank()) summary else "以下是今日综合评分最高的科技资讯。").append("\n\n")
            sb.append("## 精选条目\n\n")
            selected.forEachIndexed { idx, (it, meta) ->
                sb.append("### ").append(idx + 1).append(". [").append(it.title.replace("\n", " ")).append("](").append(it.url).append(")\n\n")
                sb.append("- 来源：").append(it.source).append(" · AI 评分：**").append(meta.first).append("/10**")
                if (meta.third.isNotBlank()) sb.append(" · 分类：").append(meta.third)
                if (it.points > 0) sb.append(" · 热度：").append(it.points)
                sb.append("\n")
                if (meta.second.isNotBlank()) sb.append("- 推荐理由：").append(meta.second).append("\n")
                if (it.summary.isNotBlank()) sb.append("- 原文摘要：").append(it.summary.take(180)).append("\n")
                sb.append("\n")
            }
            if (rest.isNotEmpty()) {
                sb.append("## 更多值得关注\n\n")
                for ((it, meta) in rest) {
                    sb.append("- [").append(it.title.replace("\n", " ")).append("](").append(it.url).append(")（").append(it.source).append(" · ").append(meta.first).append("/10）")
                    if (meta.second.isNotBlank()) sb.append("：").append(meta.second)
                    sb.append("\n")
                }
                sb.append("\n")
            }
            if (errors.isNotEmpty()) {
                sb.append("## 数据源异常提示\n\n")
                for ((k, v) in errors) sb.append("- ").append(k).append("：").append(v).append("\n")
            }
            return BriefingResult(sb.toString(), true, scored.size, "ai-ok")
        } catch (e: Exception) {
            val why = (e.message ?: e.javaClass.simpleName).take(90)
            val md = buildRawBriefing(date, candidates, errors, "AI 评分未完成（$why），已回退为去重聚合简报。")
            return BriefingResult(md, false, 0, "ai-fallback: $why")
        }
    }

    fun todayStr(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
}

/** 本地简报存储：只管理自己目录下 yyyy-MM-dd.md 文件，按日期降序读取。 */
class RadarStore(val dir: File) {
    private val nameRe = Regex("\\d{4}-\\d{2}-\\d{2}")

    init { dir.mkdirs() }

    fun listDates(): List<String> =
        (dir.listFiles { f -> f.isFile && f.extension == "md" && nameRe.matches(f.nameWithoutExtension) } ?: emptyArray())
            .map { it.nameWithoutExtension }.sortedDescending()

    fun save(date: String, markdown: String): File {
        require(nameRe.matches(date)) { "bad date" }
        dir.mkdirs()
        val dst = File(dir, "$date.md")
        val tmp = File(dir, "$date.md.tmp")
        tmp.writeText(markdown, Charsets.UTF_8)
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
        }
        return dst
    }

    fun read(date: String): String {
        require(nameRe.matches(date)) { "bad date" }
        val f = File(dir, "$date.md")
        return if (f.isFile) f.readText(Charsets.UTF_8) else ""
    }
}
