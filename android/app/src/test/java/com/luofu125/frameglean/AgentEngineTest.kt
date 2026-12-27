package com.luofu125.frameglean

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AgentEngineTest {
    private class FakeDriver : PageDriver {
        var currentUrl = "about:blank"
        val actions = mutableListOf<String>()
        var title = "假页面"

        private fun snap(): PageSnapshot = PageSnapshot(
            url = currentUrl,
            title = title,
            elements = listOf(
                UiElement(1, "input", "搜索框", "text"),
                UiElement(2, "button", "搜索"),
            ),
            text = "可见页面文本",
        )

        override suspend fun openUrl(url: String): PageSnapshot {
            actions.add("open:$url")
            currentUrl = url
            return snap()
        }
        override suspend fun snapshot(): PageSnapshot = snap()
        override suspend fun click(ref: Int): PageSnapshot { actions.add("click:$ref"); return snap() }
        override suspend fun fill(ref: Int, text: String): PageSnapshot { actions.add("fill:$ref:$text"); return snap() }
        override suspend fun press(key: String): PageSnapshot { actions.add("press:$key"); return snap() }
        override suspend fun scroll(deltaY: Int): PageSnapshot { actions.add("scroll:$deltaY"); return snap() }
        override suspend fun back(): PageSnapshot { actions.add("back"); return snap() }
        override suspend fun captureJpeg(maxWidth: Int): ByteArray? = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        override suspend fun typeActive(text: String) { actions.add("type:$text") }
    }

    private fun assertHistoryClean(messages: List<AiMessage>) {
        assertEquals("system", messages.first().role)
        for (i in 1 until messages.size) {
            assertFalse("相邻两条不能都是 user（严格模型会报 400）", messages[i].role == "user" && messages[i - 1].role == "user")
            assertFalse("相邻两条不能都是 assistant", messages[i].role == "assistant" && messages[i - 1].role == "assistant")
        }
    }

    @Test
    fun parse_and_safe_url_rules() {
        val a = AgentRunner.parseAgentAction("""{"thought":"填词","action":"fill","ref":"12","text":"耳机"}""")
        assertEquals("fill", a.action)
        assertEquals(12, a.ref)
        assertEquals("耳机", a.text)

        val f = AgentRunner.parseAgentAction("```json\n{\"action\":\"finish\",\"result\":\"OK\"}\n```")
        assertEquals("finish", f.action)
        assertEquals("OK", f.result)

        try { AgentRunner.parseAgentAction("""{"action":"click"}"""); fail("click without ref must fail") } catch (_: IllegalArgumentException) { }
        try { AgentRunner.parseAgentAction("""{"action":"hack"}"""); fail("unknown action must fail") } catch (_: IllegalArgumentException) { }
        try { AgentRunner.parseAgentAction("plain prose"); fail("prose must fail") } catch (_: IllegalArgumentException) { }

        assertEquals(null, AgentRunner.resolveSafeUrl("https://a.com/", "javascript:alert(1)"))
        assertEquals(null, AgentRunner.resolveSafeUrl("https://a.com/", "file:///sdcard/x"))
        assertEquals("https://example.com/search?q=1", AgentRunner.resolveSafeUrl("https://example.com/page", "/search?q=1"))
    }

    @Test
    fun runner_executes_scripted_actions_and_finishes() = runBlocking<Unit> {
        val driver = FakeDriver()
        val replies = ArrayDeque(
            listOf(
                """{"thought":"打开网站","action":"open_url","url":"https://example.com"}""",
                """{"thought":"填关键词","action":"fill","ref":1,"text":"耳机"}""",
                """{"thought":"点按钮","action":"click","ref":2}""",
                "结果给你：```json\n{\"thought\":\"完成\",\"action\":\"finish\",\"result\":\"找到耳机，¥299，来源 https://example.com\"}\n```",
            )
        )
        val statuses = mutableListOf<AgentStatus>()
        var finalResult: String? = null
        val runner = AgentRunner(driver, LlmCaller { msgs ->
            assertHistoryClean(msgs)
            replies.removeFirst()
        }, sleep = {}, onEvent = { ev ->
            when (ev) {
                is AgentEvent.StatusChanged -> statuses.add(ev.status)
                is AgentEvent.Finished -> finalResult = ev.result
                else -> { }
            }
        })
        runner.run("找耳机价格", "", 10)
        assertEquals(listOf("open:https://example.com", "fill:1:耳机", "click:2"), driver.actions)
        assertEquals(AgentStatus.SUCCEEDED, statuses.last())
        assertEquals("找到耳机，¥299，来源 https://example.com", finalResult)
        assertTrue(replies.isEmpty())
    }

    @Test
    fun malformed_json_self_corrects_and_unsafe_url_blocked() = runBlocking<Unit> {
        val driver = FakeDriver()
        val replies = ArrayDeque(
            listOf(
                "我不会 JSON，直接说废话",
                """{"action":"open_url","url":"file:///sdcard/secret"}""",
                """{"action":"finish","result":"已绕开非法地址并完成"}""",
            )
        )
        val steps = mutableListOf<AgentStep>()
        var status = AgentStatus.IDLE
        val runner = AgentRunner(driver, LlmCaller { msgs -> assertHistoryClean(msgs); replies.removeFirst() }, sleep = {}, onEvent = { ev ->
            when (ev) {
                is AgentEvent.StatusChanged -> status = ev.status
                is AgentEvent.StepAdded -> steps.add(ev.step)
                else -> { }
            }
        })
        runner.run("测试恢复", "https://example.com/start", 8)
        assertEquals(AgentStatus.SUCCEEDED, status)
        assertTrue(steps.any { it.action == "format_retry" && !it.ok })
        // open_url 的 file:// 被拦截：FakeDriver.openUrl 只被初始安全起始页调用一次，未执行 file 导航
        assertEquals(listOf("open:https://example.com/start"), driver.actions)
    }

    @Test
    fun pause_during_llm_blocks_tool_and_handback_resumes() = runBlocking<Unit> {
        val driver = FakeDriver()
        val enteredLlm = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<String>()
        val pausedSignal = CompletableDeferred<Unit>()
        var callCount = 0
        var lastStatus = AgentStatus.IDLE
        val seenOnResume = arrayListOf<List<AiMessage>>()

        val runner = AgentRunner(driver, LlmCaller { msgs ->
            assertHistoryClean(msgs)
            callCount++
            if (callCount == 1) {
                enteredLlm.complete(Unit)
                releaseFirst.await()
            } else {
                seenOnResume.add(msgs.toList())
                """{"thought":"人已处理","action":"finish","result":"接管后完成"}"""
            }
        }, sleep = { kotlinx.coroutines.delay(5) }) { ev ->
            if (ev is AgentEvent.StatusChanged) {
                lastStatus = ev.status
                if (ev.status == AgentStatus.PAUSED_USER) pausedSignal.complete(Unit)
            }
        }

        val job = async { runner.run("测试暂停", "https://example.com", 5) }
        withTimeout(3000) { enteredLlm.await() }
        runner.requestPause()
        releaseFirst.complete("""{"thought":"想点击","action":"click","ref":2}""")
        withTimeout(3000) { pausedSignal.await() }
        // 给 runner 一次调度机会，确认暂停后 click 未执行
        kotlinx.coroutines.delay(30)
        assertFalse("暂停期间模型已决定好的 click 绝不能执行", driver.actions.any { it.startsWith("click") })

        runner.handback("我已手动点好")
        withTimeout(3000) { job.await() }
        assertEquals(AgentStatus.SUCCEEDED, lastStatus)
        assertTrue(seenOnResume.isNotEmpty())
        assertTrue(seenOnResume.last().last().content.contains("我已手动点好"))
        assertTrue(driver.actions.none { it.startsWith("click") })
    }

    @Test
    fun ask_user_waits_for_human_note_then_finishes() = runBlocking<Unit> {
        val driver = FakeDriver()
        val waitingSignal = CompletableDeferred<Unit>()
        var calls = 0
        var finalStatus = AgentStatus.IDLE
        var finalResult = ""
        val runner = AgentRunner(driver, LlmCaller { msgs ->
            assertHistoryClean(msgs)
            calls++
            if (calls == 1) """{"thought":"需扫码","action":"ask_user","text":"请扫码登录"}"""
            else """{"action":"finish","result":"登录后读取成功：data=42"}"""
        }, sleep = { kotlinx.coroutines.delay(5) }, onEvent = { ev ->
            when (ev) {
                is AgentEvent.StatusChanged -> { finalStatus = ev.status; if (ev.status == AgentStatus.WAITING_USER) waitingSignal.complete(Unit) }
                is AgentEvent.Finished -> finalResult = ev.result
                else -> { }
            }
        })
        val job = async { runner.run("需登录任务", "https://example.com/login", 5) }
        withTimeout(3000) { waitingSignal.await() }
        assertEquals(AgentStatus.WAITING_USER, finalStatus)
        assertEquals(1, calls)
        runner.handback("二维码已扫完")
        withTimeout(3000) { job.await() }
        assertEquals(AgentStatus.SUCCEEDED, finalStatus)
        assertEquals("登录后读取成功：data=42", finalResult)
    }

    @Test
    fun agent_loop_over_real_http_via_aiclient_completes() = runBlocking<Unit> {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val script = listOf(
                """{"thought":"打开页","action":"open_url","url":"https://shop.example.com"}""",
                """{"thought":"完成","action":"finish","result":"HTTP 联调成功"}""",
            )
            for (content in script) {
                val body = org.json.JSONObject().put("model", "mock-agent").put(
                    "choices", org.json.JSONArray().put(
                        org.json.JSONObject().put("message", org.json.JSONObject().put("content", content)).put("finish_reason", "stop"),
                    )
                ).toString()
                server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody(body))
            }
            server.start()
            val driver = FakeDriver()
            val cfg = AiConfig(baseUrl = server.url("/v1").toString(), model = "mock-agent", apiKey = "sk-agent-key")
            var status = AgentStatus.IDLE
            var result = ""
            val runner = AgentRunner(
                driver,
                LlmCaller { msgs -> AiClient.chatMessages(cfg, msgs, maxTokens = 500).text },
                sleep = {},
            ) { ev ->
                when (ev) {
                    is AgentEvent.StatusChanged -> status = ev.status
                    is AgentEvent.Finished -> result = ev.result
                    else -> { }
                }
            }
            runner.run("HTTP 联调", "", maxSteps = 6)
            assertEquals(AgentStatus.SUCCEEDED, status)
            assertEquals("HTTP 联调成功", result)
            assertEquals(2, server.requestCount.toInt())
            val r1 = server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)!!
            assertEquals("Bearer sk-agent-key", r1.getHeader("Authorization"))
        }
    }

    @Test
    fun max_steps_limit_stops_cleanly() = runBlocking<Unit> {
        val driver = FakeDriver()
        var status = AgentStatus.IDLE
        val runner = AgentRunner(driver, LlmCaller { """{"action":"scroll","deltaY":300}""" }, sleep = {}, onEvent = { ev ->
            if (ev is AgentEvent.StatusChanged) status = ev.status
        })
        runner.run("一直滚动", "https://example.com", maxSteps = 4)
        assertEquals(AgentStatus.FAILED, status)
        assertEquals(4, driver.actions.count { it.startsWith("scroll") })
    }
}
