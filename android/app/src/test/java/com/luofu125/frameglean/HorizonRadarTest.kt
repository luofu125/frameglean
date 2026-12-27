package com.luofu125.frameglean

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class HorizonRadarTest {
    private val rss = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"><channel><title>TestFeed</title>
<item><title>AI 新模型发布 &amp; 解读</title><link>https://example.com/a?utm_source=x</link><description><![CDATA[<p>这是 <b>加粗</b> 摘要</p>]]></description><pubDate>Sat, 27 Dec 2026 10:00:00 +0800</pubDate></item>
<item><title>第二条新闻</title><link>https://example.com/b</link><description>摘要 B</description></item>
</channel></rss>"""

    private val atom = """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom"><title>Atom</title>
<entry><title>Atom 条目</title><link rel="alternate" href="https://blog.example.com/post1"/><summary>Atom 摘要</summary><updated>2026-12-27T09:00:00Z</updated></entry>
</feed>"""

    @Test
    fun rss_and_atom_parse_clean_html_and_urls() {
        val items = HorizonRadar.parseRssXml(rss, "默认源")
        assertEquals(2, items.size)
        assertEquals("AI 新模型发布 & 解读", items[0].title)
        assertTrue(items[0].summary.contains("加粗"))
        assertFalse(items[0].summary.contains("<p>"))
        assertTrue(items[0].publishedAt > 0)

        val a = HorizonRadar.parseRssXml(atom, "AtomFeed")
        assertEquals(1, a.size)
        assertEquals("https://blog.example.com/post1", a[0].url)
        assertEquals("Atom 条目", a[0].title)
    }

    @Test
    fun rss_rejects_xxe_doctype() {
        val evil = """<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><rss><channel><item><title>&xxe;</title><link>https://x.com</link></item></channel></rss>"""
        try {
            HorizonRadar.parseRssXml(evil, "evil")
            fail("DOCTYPE / XXE must be rejected or entity never expanded")
        } catch (e: Exception) {
            // 预期：禁止 DOCTYPE 时直接抛 SAXParseException
        }
    }

    @Test
    fun hacker_news_and_github_trending_parsers() {
        val hn = """{"hits":[{"objectID":"123","title":"Show HN: Radar","url":"https://example.com/r","points":456,"author":"bob","story_text":"hello","created_at_i":1767000000},{"objectID":"124","title":"Self post","url":"","points":12,"author":"ann"}]}"""
        val items = HorizonRadar.parseHackerNewsJson(hn)
        assertEquals(2, items.size)
        assertEquals(456L, items[0].points)
        assertEquals("https://news.ycombinator.com/item?id=124", items[1].url)

        val ghHtml = """
            <div class="Box"><article class="Box-row">
            <h2 class="h3 lh-condensed"><a href="/owner-one/repo-one">owner / repo-one</a></h2>
            <p class="col-9">加速 AI 推理框架 &amp; 工具</p>
            <span itemprop="programmingLanguage">Kotlin</span><span>1,234 stars today</span>
            </article><article class="Box-row">
            <h2 class="h3 lh-condensed"><a href="/owner-two/repo-two">repo</a></h2><p>desc2</p><span>56 stars today</span>
            </article></div>
        """.trimIndent()
        val gh = HorizonRadar.parseGithubTrendingHtml(ghHtml)
        assertEquals(2, gh.size)
        assertEquals("owner-one/repo-one", gh[0].title)
        assertEquals("https://github.com/owner-one/repo-one", gh[0].url)
        assertEquals(1234L, gh[0].points)
        assertTrue(gh[0].summary.contains("加速 AI 推理框架 & 工具"))
        assertTrue(gh[0].summary.contains("语言：Kotlin"))
    }

    @Test
    fun dedupe_url_and_title_and_interleave_ids() {
        val a = listOf(
            RadarItem(title = "大模型 A 发布", url = "https://x.com/a?utm_source=1", source = "s1", sourceType = "rss"),
            RadarItem(title = "B", url = "https://x.com/b", source = "s1", sourceType = "rss"),
        )
        val b = listOf(
            RadarItem(title = "大模型A发布", url = "https://mirror.com/other", source = "s2", sourceType = "hn", points = 100),
            RadarItem(title = "大模型 A 发布", url = "https://x.com/a", source = "s2", sourceType = "gh", points = 50),
        )
        val inter = HorizonRadar.interleave(listOf(a, b))
        val d = HorizonRadar.dedupe(inter)
        assertEquals("id 应为连续 n0, n1...", 2, d.size)
        assertEquals("n0", d[0].id)
        assertEquals("n1", d[1].id)
    }

    @Test
    fun ai_scoring_ignores_hallucinated_ids_and_uses_real_links() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val items = listOf(
                RadarItem(id = "n0", title = "真新闻0", url = "https://real.example.com/0", source = "S", sourceType = "rss"),
                RadarItem(id = "n1", title = "真新闻1", url = "https://real.example.com/1", source = "S", sourceType = "rss"),
            )
            val content = """
                好的 ```json
                {"summary":"今日 AI 领域亮点频出","items":[
                  {"id":"n1","score":9,"category":"AI","comment":"非常重要"},
                  {"id":"fake999","score":10,"comment":"编造链接"},
                  {"id":"n0","score":4,"category":"其他","comment":"一般"}
                ]}
                ```
            """.trimIndent()
            val body = org.json.JSONObject().put("model", "m").put(
                "choices", org.json.JSONArray().put(org.json.JSONObject().put("message", org.json.JSONObject().put("content", content)))
            ).toString()
            server.enqueue(MockResponse().setBody(body))
            val brief = HorizonRadar.scoreAndBuildBriefing(
                "2026-12-27", items, AiConfig(baseUrl = server.url("/v1").toString(), model = "m"),
            )
            assertTrue(brief.aiScored)
            assertEquals(2, brief.scoredCount)
            assertTrue(brief.markdown.contains("https://real.example.com/1"))
            assertTrue(brief.markdown.contains("今日 AI 领域亮点频出"))
            assertFalse(brief.markdown.contains("fake999"))
            assertTrue("高分项排在前面", brief.markdown.indexOf("真新闻1") < brief.markdown.indexOf("真新闻0"))

            // 保存与读取 + 防路径穿越
            val store = RadarStore(File(System.getProperty("java.io.tmpdir"), "fg-radar-test-${System.nanoTime()}"))
            store.save("2026-12-27", brief.markdown)
            assertEquals(listOf("2026-12-27"), store.listDates())
            assertEquals(brief.markdown, store.read("2026-12-27"))
            try {
                store.read("../secret")
                fail("expected IllegalArgumentException")
            } catch (_: IllegalArgumentException) { }
            store.dir.deleteRecursively()
        }
    }

    @Test
    fun ai_failure_and_no_key_fall_back_to_readable_raw_briefing() = runBlocking<Unit> {
        val items = listOf(RadarItem(id = "n0", title = "无 Key 条目", url = "https://real.example.com/9", source = "RSS", sourceType = "rss"))
        val b1 = HorizonRadar.scoreAndBuildBriefing("2026-12-27", items, AiConfig())
        assertFalse(b1.aiScored)
        assertTrue(b1.markdown.contains("https://real.example.com/9"))

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
            val b2 = HorizonRadar.scoreAndBuildBriefing(
                "2026-12-27", items, AiConfig(baseUrl = server.url("/v1").toString(), model = "m"),
            )
            assertFalse(b2.aiScored)
            assertTrue(b2.markdown.contains("去重聚合简报"))
            assertTrue(b2.markdown.contains("https://real.example.com/9"))
        }
    }

    @Test
    fun live_four_source_fetch_smoke_when_enabled() = runBlocking<Unit> {
        if (System.getenv("FG_LIVE_NET") != "1") return@runBlocking
        val res = HorizonRadar.fetchSources(
            setOf(HorizonRadar.SRC_RSS, HorizonRadar.SRC_GNEWS, HorizonRadar.SRC_HN, HorizonRadar.SRC_GH),
            HorizonRadar.DEFAULT_RSS_URLS, "AI",
        )
        println("LIVE_FETCH total=${res.items.size} errors=${res.errors}")
        assertTrue("真实四源抓取应返回至少 20 条去重结果（实际 ${res.items.size}）", res.items.size >= 20)
        assertTrue("至少覆盖 3 种来源类型", res.items.map { it.sourceType }.toSet().size >= 3)
        val brief = HorizonRadar.scoreAndBuildBriefing("2026-12-27", res.items, AiConfig())
        assertTrue(brief.markdown.length > 500)
    }
}
