package com.luofu125.frameglean

import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

data class Resolved(
    val kind: String,
    val title: String,
    val videoUrl: String,
    @StringRes val note: Int,
    val headers: Map<String, String>,
    val audioUrl: String = "",
    val coverUrl: String = "",
    val noteExtra: String = "",
)

class ResolveError(
    message: String,
    @StringRes val resId: Int = 0,
    val detail: String = "",
) : Exception(message)

/** 网络传输接口：把 HTTP 抓取与解析规则分开，便于纯 JVM 假传输与 MockWebServer 测试。 */
interface LinkTransport {
    fun get(url: String, headers: Map<String, String> = emptyMap(), mobileUa: Boolean = false): String
    fun finalUrl(url: String, mobileUa: Boolean = true): String
}

class OkHttpLinkTransport(private val client: OkHttpClient = defaultClient()) : LinkTransport {
    override fun get(url: String, headers: Map<String, String>, mobileUa: Boolean): String {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", if (mobileUa) LinkResolver.UA_MOBILE else LinkResolver.UA_PC)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
        for ((k, v) in headers) b.header(k, v)
        client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw ResolveError("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    override fun finalUrl(url: String, mobileUa: Boolean): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", if (mobileUa) LinkResolver.UA_MOBILE else LinkResolver.UA_PC)
            .build()
        client.newCall(req).execute().use { r -> return r.request.url.toString() }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

/** Port of the Windows resolver chain adapted to Android: direct, Douyin (3 HTTP strategies), Bilibili, generic, custom endpoint fallback. */
object LinkResolver {
    const val UA_PC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    const val UA_MOBILE = "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1"

    private val MEDIA_EXT = Regex("\\.(mp4|m4v|mov|mkv|webm|flv|ts|m3u8|mp3|m4a|aac|wav)$", RegexOption.IGNORE_CASE)

    private val cacheLock = Any()
    private val cache = LinkedHashMap<String, Pair<Long, Resolved>>(16, 0.75f, true)
    private const val CACHE_TTL_MS = 5L * 60 * 1000
    private const val CACHE_MAX = 60

    fun clearCache() = synchronized(cacheLock) { cache.clear() }

    fun isMediaDirect(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (MEDIA_EXT.containsMatchIn(u.encodedPath)) return true
        val mime = u.queryParameter("mime_type").orEmpty()
        return mime.contains("video", true)
    }

    fun pickUrl(text: String): String? {
        val s = text.trim()
        Regex("""https?://[^\s"'<>，。、；！？（）【】「」《》]+""", RegexOption.IGNORE_CASE).find(s)?.let {
            return it.value.trimEnd('.', ',', ';', ')', ']', '！', '，')
        }
        Regex("""(?:^|\s)((?:[\w-]+\.)+[a-z]{2,}(?::\d+)?/[^\s"'<>]*)""", RegexOption.IGNORE_CASE).find(s)?.let {
            return "https://" + it.groupValues[1].trimEnd(',', ';', ')')
        }
        return null
    }

    private fun baseName(url: String): String {
        val u = url.toHttpUrlOrNull() ?: return "video"
        val raw = u.pathSegments.lastOrNull { it.isNotBlank() } ?: "video"
        val clean = raw.substringBeforeLast('.', raw).trim()
        return clean.ifBlank { "video" }.take(80)
    }

    /** Android usesCleartextTraffic=false 下把 http:// 视频直链升级为 https://，避免明文流量被系统拒绝。 */
    private fun httpsUpgrade(url: String): String = if (url.startsWith("http://", true)) "https://" + url.drop(7) else url

    /** 纯 Kotlin percent-decode（UTF-8），不把 '+' 当空格（RENDER_DATA 不是表单编码）。 */
    fun percentDecode(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch != '%') {
                out.append(ch); i++; continue
            }
            val bytes = ByteArrayOutputStream()
            while (i < s.length && s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex == null) break
                bytes.write(hex); i += 3
            }
            if (bytes.size() == 0) {
                out.append('%'); i++
            } else {
                out.append(String(bytes.toByteArray(), Charsets.UTF_8))
            }
        }
        return out.toString()
    }

    private fun extractPlay(video: JSONObject): String {
        val play = video.optJSONObject("play_addr") ?: video.optJSONObject("playAddr")
            ?: video.optJSONObject("play_url") ?: JSONObject()
        val list = play.optJSONArray("url_list") ?: play.optJSONArray("urlList")
        var videoUrl = ""
        if (list != null) {
            for (i in 0 until list.length()) {
                val u = list.optString(i).trim()
                if (u.isNotBlank()) { videoUrl = u; break }
            }
        }
        if (videoUrl.isBlank()) {
            val uri = play.optString("uri")
            if (uri.isNotBlank()) videoUrl = "https://www.douyin.com/aweme/v1/play/?video_id=$uri&ratio=1080p&line=0"
        }
        return httpsUpgrade(videoUrl.replace("\\/", "/").replace("\\u002F", "/"))
    }

    private fun extractCover(video: JSONObject): String {
        val c = video.optJSONObject("origin_cover") ?: video.optJSONObject("cover") ?: return ""
        val arr = c.optJSONArray("url_list") ?: return ""
        return arr.optString(0).let { if (it.isBlank()) "" else httpsUpgrade(it) }
    }

    private fun deepFindVideoItem(root: Any?, depth: Int = 0): JSONObject? {
        if (root == null || root == JSONObject.NULL || depth > 10) return null
        when (root) {
            is JSONArray -> {
                for (i in 0 until root.length()) {
                    deepFindVideoItem(root.opt(i), depth + 1)?.let { return it }
                }
            }
            is JSONObject -> {
                val v = root.optJSONObject("video")
                if (v != null && (v.has("play_addr") || v.has("playAddr") || v.has("play_url"))) return root
                val keys = root.keys()
                while (keys.hasNext()) {
                    deepFindVideoItem(root.opt(keys.next()), depth + 1)?.let { return it }
                }
            }
        }
        return null
    }

    private fun douyinIdFromUrl(url: String): String? =
        Regex("/(?:video|note|slides)/(\\d{10,})").find(url)?.groupValues?.get(1)
            ?: Regex("[?&](?:modal_id|aweme_id|item_ids)=(\\d+)").find(url)?.groupValues?.get(1)
            ?: Regex("/(\\d{16,})").find(url)?.groupValues?.get(1)

    private fun parseDouyinHtmlStrategyA(html: String, id: String): Resolved? {
        val m = Regex("window\\._ROUTER_DATA\\s*=\\s*(\\{[\\s\\S]*\\})\\s*;?\\s*</script>").find(html) ?: return null
        val data = runCatching { JSONObject(m.groupValues[1]) }.getOrNull() ?: return null
        val item = deepFindVideoItem(data.opt("loaderData") ?: data) ?: return null
        val video = item.optJSONObject("video") ?: return null
        val videoUrl = extractPlay(video)
        if (videoUrl.isBlank()) return null
        val title = item.optString("desc").take(80).ifBlank { "douyin_$id" }
        return Resolved(
            "douyin", title, videoUrl, R.string.link_douyin_note,
            mapOf("User-Agent" to UA_MOBILE, "Referer" to "https://www.douyin.com/"),
            coverUrl = extractCover(video),
        )
    }

    private fun parseDouyinRenderHtml(html: String, id: String): Resolved? {
        val script = Regex("<script[^>]*id=[\"']RENDER_DATA[\"'][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        val decoded = script?.let { percentDecode(it) }
        val item = decoded?.let { runCatching { deepFindVideoItem(JSONObject(it)) }.getOrNull() }
        if (item != null) {
            val video = item.optJSONObject("video") ?: return null
            val u = extractPlay(video)
            if (u.isNotBlank()) {
                return Resolved(
                    "douyin", item.optString("desc").take(80).ifBlank { "douyin_$id" }, u, R.string.link_douyin_note,
                    mapOf("User-Agent" to UA_PC, "Referer" to "https://www.douyin.com/"),
                    coverUrl = extractCover(video),
                )
            }
        }
        // 兜底：直接从页面内嵌 JSON 找 play_addr url_list
        val urls = Regex("""https?:\\?/\\?/[^\s"\\]+(?:douyinvod|aweme|bytecdn|bytevcloud)[^\s"\\]*?\.mp4[^\s"\\]*""")
            .findAll(html).map { httpsUpgrade(it.value.replace("\\/", "/").replace("\\u002F", "/")) }.firstOrNull()
        return urls?.let {
            Resolved("douyin", "douyin_$id", it, R.string.link_douyin_note,
                mapOf("User-Agent" to UA_PC, "Referer" to "https://www.douyin.com/"))
        }
    }

    private fun parseDouyinItemInfoJson(jsonText: String, id: String): Resolved? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val arr = root.optJSONArray("item_list") ?: return null
        val item = arr.optJSONObject(0) ?: return null
        val video = item.optJSONObject("video") ?: return null
        val u = extractPlay(video)
        if (u.isBlank()) return null
        return Resolved(
            "douyin", item.optString("desc").take(80).ifBlank { "douyin_$id" }, u, R.string.link_douyin_note,
            mapOf("User-Agent" to UA_MOBILE, "Referer" to "https://www.douyin.com/"),
            coverUrl = extractCover(video),
        )
    }

    private fun parseDouyin(url: String, transport: LinkTransport): Resolved {
        var id = douyinIdFromUrl(url)
        var expanded = url
        if (id == null || hostIsShortDouyin(url)) {
            val ex = runCatching { transport.finalUrl(url, mobileUa = true) }.getOrDefault(url)
            if (ex.isNotBlank()) {
                expanded = ex
                if (id == null) id = douyinIdFromUrl(ex)
            }
        }
        val errs = ArrayList<String>()
        if (id == null) {
            // 有的短链落地页正文里有 modal_id / aweme_id
            val html = runCatching { transport.get(expanded, emptyMap(), mobileUa = true) }.getOrDefault("")
            id = Regex("\"aweme_id\"\\s*:\\s*\"?(\\d{15,})\"").find(html)?.groupValues?.get(1)
                ?: Regex("(?:modal_id|aweme_id)=(\\d{15,})").find(html)?.groupValues?.get(1)
        }
        if (id == null) throw ResolveError("douyin id missing", R.string.link_err_douyin_id)

        // A: iesdouyin share _ROUTER_DATA
        try {
            val share = "https://www.iesdouyin.com/share/video/$id/"
            val html = transport.get(share, mapOf("Referer" to "https://www.douyin.com/"), mobileUa = true)
            parseDouyinHtmlStrategyA(html, id)?.let { return it }
            errs.add("share: no _ROUTER_DATA item")
        } catch (e: Exception) { errs.add("share: ${e.message}") }

        // B: www.douyin.com/video/<id> RENDER_DATA
        try {
            val html = transport.get("https://www.douyin.com/video/$id", mapOf("Referer" to "https://www.douyin.com/"), mobileUa = false)
            parseDouyinRenderHtml(html, id)?.let { return it }
            errs.add("render: empty RENDER_DATA")
        } catch (e: Exception) { errs.add("render: ${e.message}") }

        // C: iesdouyin iteminfo API
        try {
            val json = transport.get(
                "https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=$id",
                mapOf("Referer" to "https://www.douyin.com/"), mobileUa = false,
            )
            parseDouyinItemInfoJson(json, id)?.let { return it }
            errs.add("iteminfo: empty item_list")
        } catch (e: Exception) { errs.add("iteminfo: ${e.message}") }

        throw ResolveError("douyin strategies failed", R.string.link_err_douyin, errs.joinToString(" | ").take(300))
    }

    private fun hostIsShortDouyin(url: String): Boolean = url.contains("v.douyin.com", true)

    private fun parseBilibili(url: String, transport: LinkTransport): Resolved {
        var target = url
        var bv = Regex("BV[0-9A-Za-z]{10}").find(target)?.value
            ?: Regex("[?&]bvid=(BV[0-9A-Za-z]{10})").find(target)?.groupValues?.get(1)
        var av = Regex("/av(\\d+)", RegexOption.IGNORE_CASE).find(target)?.groupValues?.get(1)
            ?: Regex("[?&]aid=(\\d+)").find(target)?.groupValues?.get(1)
        if ((bv == null && av == null) || target.contains("b23.tv", true)) {
            val ex = runCatching { transport.finalUrl(target, mobileUa = true) }.getOrDefault(target)
            if (ex.isNotBlank()) target = ex
            bv = bv ?: (Regex("BV[0-9A-Za-z]{10}").find(target)?.value
                ?: Regex("[?&]bvid=(BV[0-9A-Za-z]{10})").find(target)?.groupValues?.get(1))
            av = av ?: (Regex("/av(\\d+)", RegexOption.IGNORE_CASE).find(target)?.groupValues?.get(1)
                ?: Regex("[?&]aid=(\\d+)").find(target)?.groupValues?.get(1))
        }
        if (bv == null && av == null) throw ResolveError("no BV/av id", R.string.link_err_bili_id)
        val h = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to UA_PC)
        val q = if (bv != null) "bvid=$bv" else "aid=$av"
        val view = JSONObject(transport.get("https://api.bilibili.com/x/web-interface/view?$q", h))
        if (view.optInt("code") != 0) throw ResolveError("Bilibili view: " + view.optString("message"), R.string.link_err_bili_api)
        val d = view.optJSONObject("data") ?: throw ResolveError("Bilibili empty data", R.string.link_err_bili_api)
        val pIdx = (Regex("[?&]p=(\\d+)").find(target)?.groupValues?.get(1)?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val pages = d.optJSONArray("pages")
        val pageObj = pages?.optJSONObject(pIdx - 1)
        val cid = if (pageObj != null && pageObj.optLong("cid") > 0) pageObj.optLong("cid") else d.optLong("cid")
        val pageTitle = pageObj?.optString("part")?.takeIf { pIdx > 1 && it.isNotBlank() }?.let { "P$pIdx $it" }

        val pu = JSONObject(transport.get("https://api.bilibili.com/x/player/playurl?$q&cid=$cid&qn=64&fnval=0&fourk=0", h))
        if (pu.optInt("code") != 0) throw ResolveError("Bilibili playurl: " + pu.optString("message"), R.string.link_err_bili_stream)
        val puData = pu.optJSONObject("data") ?: throw ResolveError("Bilibili empty stream", R.string.link_err_bili_stream)
        val durl = puData.optJSONArray("durl")
        if (durl == null || durl.length() == 0) throw ResolveError("Bilibili no durl", R.string.link_err_bili_stream)
        val videoUrl = httpsUpgrade(durl.getJSONObject(0).optString("url"))
        if (videoUrl.isBlank()) throw ResolveError("Bilibili blank durl", R.string.link_err_bili_stream)
        val qn = puData.optInt("quality", 64)
        val qnLabel = mapOf(16 to "360P", 32 to "480P", 64 to "720P", 80 to "1080P").getOrDefault(qn, "${qn}P")
        val title = (d.optString("title").takeIf { it.isNotBlank() } ?: (bv ?: "bilibili")).let {
            if (pageTitle != null) "${it.take(60)} · $pageTitle" else it
        }.take(80)
        return Resolved("bilibili", title, videoUrl, R.string.link_bilibili_note, h, noteExtra = qnLabel)
    }

    private fun attrOf(tag: String, attr: String): String? =
        Regex("""\b$attr\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)

    fun parseGenericHtml(pageUrl: String, html: String): Resolved {
        val cands = mutableListOf<String>()
        // 按 <meta> 标签解析属性，不依赖 property 在 content 之前
        Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val tag = m.value
            val prop = (attrOf(tag, "property") ?: attrOf(tag, "name")).orEmpty().lowercase()
            if (prop in listOf("og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream")) {
                attrOf(tag, "content")?.let { cands.add(it) }
            }
        }
        Regex("""<video\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m -> attrOf(m.value, "src")?.let { cands.add(it) } }
        Regex("""<source\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val src = attrOf(m.value, "src")
            if (src != null && (src.contains(".mp4", true) || src.contains(".m3u8", true))) cands.add(src)
        }
        Regex("""https?:\\?/\\?/[^\s"'<>\\)]*?(?:\.mp4|\.m3u8)(?:\?[^\s"'<>\\)]*)?""", RegexOption.IGNORE_CASE)
            .findAll(html).take(8).forEach { cands.add(it.value) }

        val title = run {
            var ogTitle: String? = null
            Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
                if (ogTitle != null) return@forEach
                val tag = m.value
                val prop = (attrOf(tag, "property") ?: attrOf(tag, "name")).orEmpty().lowercase()
                if (prop == "og:title") ogTitle = attrOf(tag, "content")
            }
            ogTitle ?: Regex("""<title[^>]*>([^<]{1,160})</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.trim()
        }

        var cover = ""
        Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val tag = m.value
            val prop = (attrOf(tag, "property") ?: attrOf(tag, "name")).orEmpty().lowercase()
            if (prop == "og:image" && cover.isBlank()) cover = attrOf(tag, "content").orEmpty()
        }

        val baseUri = runCatching { URI(pageUrl) }.getOrNull()
        for (c0 in cands) {
            var c = c0.replace("&amp;", "&").replace("\\/", "/").replace("\\u002F", "/").trim()
            if (c.startsWith("//")) c = "https:$c"
            else if (!c.startsWith("http", true)) {
                val resolved = runCatching { baseUri?.resolve(c)?.toString() }.getOrNull() ?: continue
                c = resolved
            }
            if (!c.startsWith("http", true)) continue
            val clean = httpsUpgrade(c)
            val cov = if (cover.startsWith("//")) "https:$cover" else cover
            return Resolved(
                "generic", title?.trim().orEmpty().take(80).ifBlank { baseName(pageUrl) }, clean,
                R.string.link_generic_note, mapOf("User-Agent" to UA_PC, "Referer" to pageUrl),
                coverUrl = cov.takeIf { it.startsWith("http") }?.let { httpsUpgrade(it) }.orEmpty(),
            )
        }
        throw ResolveError("No direct video URL on page", R.string.link_err_generic)
    }

    private fun parseGeneric(url: String, transport: LinkTransport): Resolved {
        val html = transport.get(url, emptyMap(), mobileUa = false)
        return parseGenericHtml(url, html)
    }

    /* ---------------- 自定义解析服务（与桌面 pickDirectUrl / pickTitle / resolveViaCustom 对齐） ---------------- */

    private fun pickDirectUrl(obj: Any?, depth: Int, best: DoubleArray, bestUrl: Array<String>) {
        if (obj == null || obj == JSONObject.NULL || depth > 8) return
        when (obj) {
            is String -> {
                if (obj.startsWith("http://", true) || obj.startsWith("https://", true)) {
                    var score = 1.0
                    if (Regex("\\.mp4(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(obj)) score = 5.0
                    if (Regex("douyinvod|aweme/v1/play|\\.m3u8", RegexOption.IGNORE_CASE).containsMatchIn(obj)) score = 6.0
                    if (score > best[0]) { best[0] = score; bestUrl[0] = obj }
                }
            }
            is JSONArray -> for (i in 0 until obj.length()) pickDirectUrl(obj.opt(i), depth + 1, best, bestUrl)
            is JSONObject -> {
                val keys = obj.keys()
                while (keys.hasNext()) pickDirectUrl(obj.opt(keys.next()), depth + 1, best, bestUrl)
            }
        }
    }

    private fun pickTitle(obj: Any?, depth: Int): String {
        if (obj == null || obj !is JSONObject || depth > 6) return ""
        for (k in listOf("title", "desc", "aweme_title", "name", "text")) {
            val v = obj.optString(k).trim()
            if (v.isNotEmpty() && v.length < 120) return v
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val t = pickTitle(obj.opt(keys.next()), depth + 1)
            if (t.isNotEmpty()) return t
        }
        return ""
    }

    /** 纯函数：解析自定义服务返回体（JSON 打分挑直链，纯文本提取第一个 http 链接）。 */
    fun parseCustomBody(contentType: String, body: String): Pair<String, String> {
        val trimmed = body.trim()
        val ct = contentType.lowercase()
        var direct = ""
        var title = ""
        if (ct.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val parsed: Any = runCatching { if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed) }
                .getOrNull() ?: throw ResolveError("custom JSON invalid", R.string.link_err_custom_json)
            val best = doubleArrayOf(0.0)
            val bestUrl = arrayOf("")
            pickDirectUrl(parsed, 0, best, bestUrl)
            direct = bestUrl[0]
            title = if (parsed is JSONObject) pickTitle(parsed, 0) else ""
        } else {
            direct = Regex("""https?://[^\s"']+""").find(trimmed)?.value.orEmpty()
        }
        if (direct.isBlank()) throw ResolveError("custom no url", R.string.link_err_custom_empty)
        return httpsUpgrade(direct) to title
    }

    suspend fun resolveViaCustom(
        rawText: String,
        customEndpoint: String,
        transport: LinkTransport = OkHttpLinkTransport(),
    ): Resolved = withContext(Dispatchers.IO) {
        val ep = customEndpoint.trim()
        if (ep.isBlank() || (!ep.startsWith("http://", true) && !ep.startsWith("https://", true))) {
            throw ResolveError("invalid custom endpoint", R.string.link_err_custom_ep)
        }
        val sep = if (ep.contains('?')) "&" else "?"
        val enc = java.net.URLEncoder.encode(rawText.trim(), "UTF-8").replace("+", "%20")
        val target = ep + sep + "url=" + enc
        val body = transport.get(target, mapOf("Accept" to "application/json, text/plain, */*"), mobileUa = false)
        val (direct, title) = parseCustomBody("", body)
        Resolved(
            "custom", title.ifBlank { baseName(direct) }, direct, R.string.link_custom_note,
            mapOf("User-Agent" to UA_PC, "Referer" to direct),
        )
    }

    suspend fun resolve(
        raw: String,
        customEndpoint: String = "",
        transport: LinkTransport = OkHttpLinkTransport(),
    ): Resolved = withContext(Dispatchers.IO) {
        val picked = pickUrl(raw) ?: throw ResolveError("no link", R.string.link_err_no_url)
        val url = if (picked.startsWith("http", true)) picked else "https://$picked"
        val key = customEndpoint.trim() + "|" + url
        synchronized(cacheLock) {
            val hit = cache[key]
            if (hit != null) {
                if (System.currentTimeMillis() - hit.first < CACHE_TTL_MS) return@withContext hit.second
                cache.remove(key)
            }
        }

        fun ok(r: Resolved): Resolved {
            synchronized(cacheLock) {
                cache[key] = System.currentTimeMillis() to r
                while (cache.size > CACHE_MAX) {
                    val first = cache.keys.firstOrNull() ?: break
                    cache.remove(first)
                }
            }
            return r
        }

        val directResolved = Resolved(
            "direct", baseName(url), url, R.string.link_direct_note,
            mapOf("User-Agent" to UA_PC, "Referer" to url),
        )
        if (isMediaDirect(url)) return@withContext ok(directResolved)

        val errs = ArrayList<String>()
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        var result: Resolved? = null
        var pageUrl = url

        fun attempt(label: String, block: () -> Resolved) {
            if (result != null) return
            try { result = block() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errs.add("$label: ${e.message.orEmpty().take(120)}")
            }
        }

        if (Regex("douyin|iesdouyin", RegexOption.IGNORE_CASE).containsMatchIn(host)) {
            attempt("douyin") { parseDouyin(url, transport) }
        } else if (Regex("bilibili|b23\\.tv", RegexOption.IGNORE_CASE).containsMatchIn(host)) {
            attempt("bilibili") { parseBilibili(url, transport) }
        } else {
            // 非明确平台域名：先展开短链，再按展开后的地址识别直链/平台/通用规则
            val finalUrl = runCatching { transport.finalUrl(url, mobileUa = false) }.getOrDefault(url)
            pageUrl = finalUrl
            when {
                isMediaDirect(finalUrl) -> return@withContext ok(
                    Resolved("direct", baseName(finalUrl), finalUrl, R.string.link_direct_note,
                        mapOf("User-Agent" to UA_PC, "Referer" to finalUrl))
                )
                Regex("douyin|iesdouyin", RegexOption.IGNORE_CASE).containsMatchIn(finalUrl) ->
                    attempt("douyin") { parseDouyin(finalUrl, transport) }
                Regex("bilibili", RegexOption.IGNORE_CASE).containsMatchIn(finalUrl) ->
                    attempt("bilibili") { parseBilibili(finalUrl, transport) }
            }
        }

        if (result == null && !host.contains("douyin") && !Regex("bilibili|b23\\.tv", RegexOption.IGNORE_CASE).containsMatchIn(host)) {
            attempt("generic") { parseGeneric(pageUrl, transport) }
        }

        result?.let { return@withContext ok(it) }

        // 自定义解析服务兜底（对应桌面在 yt-dlp/内置/页面截流都失败后的最后一级）
        if (customEndpoint.isNotBlank()) {
            try {
                return@withContext ok(resolveViaCustom(raw, customEndpoint, transport))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errs.add("custom: ${e.message.orEmpty().take(120)}")
            }
        }

        throw ResolveError("resolve failed", R.string.link_err_builtin_failed, errs.filter { it.isNotBlank() }.joinToString("\n").take(360))
    }

    /** 供 UI 展示：优先用本地化 resId，再附细节；非 ResolveError 回退 message。 */
    fun formatError(ctx: android.content.Context, e: Throwable): String {
        if (e is ResolveError) {
            val base = if (e.resId != 0) ctx.getString(e.resId) else e.message.orEmpty()
            return if (e.detail.isNotBlank()) base + "\n" + e.detail else base
        }
        return e.message ?: ctx.getString(R.string.download_failed)
    }
}
