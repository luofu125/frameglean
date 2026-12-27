package com.luofu125.frameglean

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class LinkResolverTest {
    private class FakeTransport(
        val bodies: MutableMap<String, String> = mutableMapOf(),
        val finals: MutableMap<String, String> = mutableMapOf(),
    ) : LinkTransport {
        val gets = ConcurrentLinkedQueue<String>()
        override fun get(url: String, headers: Map<String, String>, mobileUa: Boolean): String {
            gets.add(url)
            return bodies[url] ?: throw ResolveError("no fixture for $url")
        }
        override fun finalUrl(url: String, mobileUa: Boolean): String = finals[url] ?: url
    }

    @Test
    fun media_direct_and_mime_query() {
        assertTrue(LinkResolver.isMediaDirect("https://cdn.x.com/a/b.mp4?token=1"))
        assertTrue(LinkResolver.isMediaDirect("https://v26.douyinvod.com/abc123/?mime_type=video_mp4&x=1"))
        assertFalse(LinkResolver.isMediaDirect("https://www.douyin.com/video/7301234567890123456"))
    }

    @Test
    fun percent_decode_keeps_plus_literal() {
        assertEquals("你好+a%b", LinkResolver.percentDecode("%E4%BD%A0%E5%A5%BD+a%25b"))
    }

    @Test
    fun generic_html_handles_reversed_meta_attrs_and_relative_urls() {
        val html = """
            <html><head>
            <meta content="https://cdn.example.com/full.mp4?a=1&amp;b=2" property="og:video:secure_url">
            <meta content="测试标题 OG" property="og:title">
            <meta content="https://cdn.example.com/cover.jpg" property="og:image">
            </head><body><video controls src="./fallback.mp4"></video></body></html>
        """.trimIndent()
        val r = LinkResolver.parseGenericHtml("https://site.example.com/watch/123", html)
        assertEquals("generic", r.kind)
        assertEquals("https://cdn.example.com/full.mp4?a=1&b=2", r.videoUrl)
        assertEquals("测试标题 OG", r.title)
        assertEquals("https://cdn.example.com/cover.jpg", r.coverUrl)

        val rel = LinkResolver.parseGenericHtml(
            "https://site.example.com/watch/123",
            """<html><head><title>T</title></head><body><video src="./sub/v.mp4"></video></body></html>""",
        )
        assertEquals("https://site.example.com/watch/sub/v.mp4", rel.videoUrl)
    }

    @Test
    fun custom_body_json_scoring_and_plain_text() {
        val json = """
            {"data": {"normal": "https://cdn.example.com/a.mp4", "best": "https://v26.douyinvod.com/play/123", "other": "https://example.com/x"}, "title": "服务标题"}
        """.trimIndent()
        val (u, t) = LinkResolver.parseCustomBody("application/json", json)
        assertEquals("https://v26.douyinvod.com/play/123", u)
        assertEquals("服务标题", t)

        val (u2, _) = LinkResolver.parseCustomBody("text/plain", "结果地址：https://cdn.x.com/v.mp4 请下载")
        assertEquals("https://cdn.x.com/v.mp4", u2)

        try {
            LinkResolver.parseCustomBody("application/json", "{broken")
            fail("expected ResolveError")
        } catch (e: ResolveError) {
            assertEquals(R.string.link_err_custom_json, e.resId)
        }
    }

    @Test
    fun b23_short_link_expands_before_bv_lookup_and_respects_page_index() = runBlocking<Unit> {
        LinkResolver.clearCache()
        val bv = "BV1xx411c7mD"
        val short = "https://b23.tv/abcXYZ"
        val finalUrl = "https://www.bilibili.com/video/$bv?p=2"
        val fake = FakeTransport(
            finals = mutableMapOf(short to finalUrl),
            bodies = mutableMapOf(
                "https://api.bilibili.com/x/web-interface/view?bvid=$bv" to
                    """{"code":0,"data":{"title":"测试合集","cid":111,"pages":[{"cid":111,"part":"上"},{"cid":222,"part":"下集"}]}}""",
                "https://api.bilibili.com/x/player/playurl?bvid=$bv&cid=222&qn=64&fnval=0&fourk=0" to
                    """{"code":0,"data":{"quality":64,"durl":[{"url":"http://upos.example.com/seg.mp4"}]}}""",
            ),
        )
        val r = LinkResolver.resolve("【测试合集】 https://b23.tv/abcXYZ", transport = fake)
        assertEquals("bilibili", r.kind)
        assertEquals("https://upos.example.com/seg.mp4", r.videoUrl)
        assertEquals("720P", r.noteExtra)
        assertTrue(r.title.contains("下集"))
        assertTrue(fake.gets.none { it.contains("cid=111") })
    }

    @Test
    fun douyin_falls_back_from_share_to_render_data() = runBlocking<Unit> {
        LinkResolver.clearCache()
        val id = "7301234567890123456"
        val payload = """{"loaderData":{"a":{"videoInfo":{"item":{"desc":"我的抖音标题","video":{"play_addr":{"url_list":["http://v26.douyinvod.com/xyz.mp4"]}}}}}}}"""
        val encoded = java.net.URLEncoder.encode(payload, "UTF-8").replace("+", "%20")
        val renderHtml = """<html><body><script id="RENDER_DATA" type="application/json">$encoded</script></body></html>"""
        val fake = FakeTransport(
            bodies = mutableMapOf(
                "https://www.douyin.com/video/$id" to renderHtml,
            ),
        )
        val r = LinkResolver.resolve("https://www.douyin.com/video/$id", transport = fake)
        assertEquals("douyin", r.kind)
        assertEquals("我的抖音标题", r.title)
        assertEquals("https://v26.douyinvod.com/xyz.mp4", r.videoUrl)
    }

    @Test
    fun custom_endpoint_fallback_and_5min_cache() = runBlocking<Unit> {
        LinkResolver.clearCache()
        val raw = "复制打开 https://unknown-site.example/post/99 看看"
        val fake = FakeTransport()
        // 让 custom endpoint 返回打分最高直链
        val endpoint = "https://resolver.example/api"
        // FakeTransport.get 精确匹配 key，但请求 URL 带 ?url= 编码，改用子查询匹配的包装
        val dynamic = object : LinkTransport {
            override fun get(url: String, headers: Map<String, String>, mobileUa: Boolean): String {
                fake.gets.add(url)
                if (url.startsWith(endpoint + "?url=")) {
                    val q = url.substringAfter("url=")
                    assertEquals(raw, java.net.URLDecoder.decode(q, "UTF-8"))
                    return """{"title":"自定义解析标题","url":"https://cdn.custom.example/video.mp4"}"""
                }
                return fake.get(url, headers, mobileUa)
            }
            override fun finalUrl(url: String, mobileUa: Boolean) = url
        }
        val r = LinkResolver.resolve(raw, customEndpoint = endpoint, transport = dynamic)
        assertEquals("custom", r.kind)
        assertEquals("自定义解析标题", r.title)
        assertEquals("https://cdn.custom.example/video.mp4", r.videoUrl)
        val callsAfterFirst = fake.gets.size
        assertTrue(callsAfterFirst > 0)

        val r2 = LinkResolver.resolve("其他文案 https://unknown-site.example/post/99 再来一次", customEndpoint = endpoint, transport = dynamic)
        assertEquals(r.videoUrl, r2.videoUrl)
        assertEquals("同一规范化链接+端点应命中缓存，不重复请求网络", callsAfterFirst, fake.gets.size)
    }

    @Test
    fun ok_http_transport_hits_mockwebserver_with_headers_and_errors_on_404() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<html><meta property=\"og:video\" content=\"https://c.example.com/x.mp4\"></html>"))
            server.start()
            val t = OkHttpLinkTransport()
            val html = t.get(server.url("/page").toString(), mapOf("Referer" to "https://ref.example/"), mobileUa = true)
            assertTrue(html.contains("og:video"))
            val req = server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)!!
            assertEquals(LinkResolver.UA_MOBILE, req.getHeader("User-Agent"))
            assertEquals("https://ref.example/", req.getHeader("Referer"))

            server.enqueue(MockResponse().setResponseCode(404).setBody("nf"))
            try {
                t.get(server.url("/missing").toString())
                fail("expected 404 ResolveError")
            } catch (e: ResolveError) {
                assertEquals("HTTP 404", e.message)
            }
        }
    }
}
