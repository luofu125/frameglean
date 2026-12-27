package com.luofu125.frameglean

import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class AiClientTest {
    private fun okBody(content: String, model: String = "mock", finish: String = "stop"): String =
        org.json.JSONObject().put("model", model).put(
            "choices", org.json.JSONArray().put(
                org.json.JSONObject().put("message", org.json.JSONObject().put("content", content)).put("finish_reason", finish)
            )
        ).toString()

    @Test
    fun parse_five_circled_and_numbered_and_strip_titles() {
        val text = """
            寒暄一句
            ① **一句话结论**：卖的是效率焦虑，靠对比拿互动
            ② 人群洞察：目标人群是职场新人
            ③ **触发场景**：周一早会前 10 分钟
            ④ 内容框架：开场抛结果，中间 3 步演示
            ⑤ 表达特征：语速快、字幕大字
        """.trimIndent()
        val five = AiClient.parseFive(text)
        assertEquals(5, five.size)
        assertEquals("卖的是效率焦虑，靠对比拿互动", five["conclusion"])
        assertEquals("目标人群是职场新人", five["audience"])
        assertEquals("周一早会前 10 分钟", five["scene"])

        val numbered = "1. 结论 A\n2. 人群 B\n3. 场景 C\n4. 框架 D\n5. 特征 E"
        val f2 = AiClient.parseFive(numbered)
        assertEquals(5, f2.size)
        assertEquals("结论 A", f2["conclusion"])
        assertEquals("特征 E", f2["style"])
        assertTrue(AiClient.parseFive("nothing structured here").isEmpty())
    }

    @Test
    fun balanced_json_ignores_braces_inside_strings() {
        val raw = "好的：```json\n{\"msg\": \"} { \\\"嵌套\\\", [1,2]\", \"ok\": true}\n``` 完毕"
        val obj = AiClient.parseJsonObj(raw)
        assertNotNull(obj)
        assertEquals("} { \"嵌套\", [1,2]", obj!!.getString("msg"))
        assertNull(AiClient.parseJsonObj("{unclosed"))
        val arr = AiClient.parseJsonArr("```json\n[\"a\", \"b]c\"]\n```")
        assertNotNull(arr)
        assertEquals("b]c", arr!!.optString(1))
    }

    private fun clientForMock(dns: Dns? = null): okhttp3.OkHttpClient {
        val b = okhttp3.OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        if (dns != null) b.dns(dns)
        return b.build()
    }

    @Test
    fun chat_sends_clean_key_and_disables_bigmodel_thinking_via_dns_override() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                okhttp3.mockwebserver.MockResponse().setResponseCode(200)
                    .setBody(okBody("  你好世界  ", model = "glm-x"))
            )
            // 把 open.bigmodel.cn 解析到本地 MockWebServer，验证 baseUrl 含 bigmodel.cn 时真的下发 thinking.disabled
            val dns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname == "open.bigmodel.cn") listOf(InetAddress.getByName("127.0.0.1")) else Dns.SYSTEM.lookup(hostname)
            }
            val client = clientForMock(dns)
            val base = "http://open.bigmodel.cn:${server.port}/api/paas/v4/"
            val reply = AiClient.chat(
                AiConfig(baseUrl = base, model = "glm-x", apiKey = " abc.def\n\" "),
                system = "sys", user = "user", client = client,
            )
            assertEquals("你好世界", reply.text)
            assertEquals("glm-x", reply.model)

            val req = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/api/paas/v4/chat/completions", req.path)
            assertEquals("Bearer abc.def", req.getHeader("Authorization"))
            val body = org.json.JSONObject(req.body.readUtf8())
            assertEquals(false, body.getBoolean("stream"))
            assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
            assertEquals(2, body.getJSONArray("messages").length())
            assertEquals("system", body.getJSONArray("messages").getJSONObject(0).getString("role"))
        }
    }

    @Test
    fun chat_non_bigmodel_has_no_thinking_and_reasoning_fallback_works() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(
                okhttp3.mockwebserver.MockResponse().setBody(
                    org.json.JSONObject().put("choices", org.json.JSONArray().put(org.json.JSONObject().put("message", org.json.JSONObject().put("content", "").put("reasoning_content", "思考后得到答案")).put("finish_reason", "length"))).toString()
                )
            )
            val cfg = AiConfig(baseUrl = server.url("/v1").toString(), model = "m", apiKey = "")
            val r = AiClient.chat(cfg, null, "hi", client = clientForMock())
            assertEquals("思考后得到答案", r.text)
            assertEquals("length", r.finish)
            val req = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertNull(req.getHeader("Authorization"))
            assertFalse(org.json.JSONObject(req.body.readUtf8()).has("thinking"))
        }
    }

    @Test
    fun chat_401_error_parsing_and_half_key_hint() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            val dns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname == "open.bigmodel.cn") listOf(InetAddress.getByName("127.0.0.1")) else Dns.SYSTEM.lookup(hostname)
            }
            server.enqueue(
                okhttp3.mockwebserver.MockResponse().setResponseCode(401)
                    .setBody("{\"error\":{\"message\":\"Authentication failed\"}}")
            )
            val cfg = AiConfig(
                baseUrl = "http://open.bigmodel.cn:${server.port}/api/paas/v4",
                model = "glm", apiKey = "onlyhalfofkey",
            )
            try {
                AiClient.chat(cfg, null, "hi", client = clientForMock(dns))
                fail("expected AiException")
            } catch (e: AiException) {
                assertEquals(401, e.status)
                assertTrue(e.message!!.contains("Authentication failed"))
                assertEquals(R.string.ai_hint_half_key, e.hintRes)
            }
        }
    }

    @Test
    fun decompose_and_translate_lines_over_http() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(
                okhttp3.mockwebserver.MockResponse().setBody(
                    "{\"model\":\"mock\",\"choices\":[{\"message\":{\"content\":\"① 结论：A\\n② 人群：B\\n③ 场景：C\\n④ 框架：D\\n⑤ 特征：E\"},\"finish_reason\":\"stop\"}]}"
                )
            )
            val c = clientForMock()
            val cfg = AiConfig(baseUrl = server.url("/v1").toString(), model = "mock")
            val dec = AiClient.decompose(cfg, "prompt", client = c)
            assertEquals(5, dec.fields.size)
            assertTrue(dec.missing.isEmpty())
            assertFalse(dec.truncated)

            val lines = (1..30).map { "line$it" }
            val arr1 = org.json.JSONArray().apply { for (i in 1..25) put("译$i") }.toString()
            val arr2 = org.json.JSONArray().apply { for (i in 26..30) put("译$i") }.toString()
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(okBody(arr1)))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(okBody(arr2)))
            val out = AiClient.translateLines(cfg, lines, "英语", client = c)
            assertEquals(30, out.size)
            assertEquals("译1", out.first())
            assertEquals("译30", out.last())
            assertEquals(3, server.requestCount.toInt())
        }
    }

    @Test
    fun speech_plain_text_matches_desktop_format() {
        val segs = listOf(Speech.Seg(0, 1500, "hello"), Speech.Seg(1500, 3000, "world"))
        assertEquals("【00:00:00,000 - 00:00:01,500】\nhello\n\n【00:00:01,500 - 00:00:03,000】\nworld\n", Speech.toPlainText(segs))
        assertEquals("【00:00:00,000 - 00:00:01,500】\nhello\n你好\n", Speech.toPlainText(listOf(segs[0]), listOf("你好")))
    }
}
