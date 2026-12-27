package com.luofu125.frameglean

import java.net.URI

/**
 * Android 轻量 AI 工作台核心（纯 Kotlin 状态机，不依赖 WebView/Context）：
 * 通过 PageDriver 接口驱动本机 WebView，通过 LlmCaller 调 OpenAI 兼容模型；
 * 动作采用结构化 JSON（同时兼容模型多输出的围栏文本），支持接管暂停、交还续跑、ask_user 等待人工与最大步数保护。
 */

enum class AgentStatus { IDLE, RUNNING, PAUSED_USER, WAITING_USER, SUCCEEDED, FAILED, CANCELLED }

data class UiElement(val ref: Int, val tag: String, val text: String, val type: String = "")

data class PageSnapshot(
    val url: String = "",
    val title: String = "",
    val elements: List<UiElement> = emptyList(),
    val text: String = "",
)

data class AgentStep(
    val index: Int,
    val thought: String,
    val action: String,
    val detail: String = "",
    val ok: Boolean = true,
    val note: String = "",
    val jpeg: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AgentStep) return false
        return index == other.index && action == other.action && detail == other.detail && ok == other.ok && note == other.note
    }

    override fun hashCode(): Int = index * 31 + action.hashCode()
}

data class AgentAction(
    val thought: String,
    val action: String,
    val url: String = "",
    val ref: Int = -1,
    val text: String = "",
    val deltaY: Int = 600,
    val key: String = "",
    val result: String = "",
)

interface PageDriver {
    suspend fun openUrl(url: String): PageSnapshot
    suspend fun snapshot(): PageSnapshot
    suspend fun click(ref: Int): PageSnapshot
    suspend fun fill(ref: Int, text: String): PageSnapshot
    suspend fun press(key: String): PageSnapshot
    suspend fun scroll(deltaY: Int): PageSnapshot
    suspend fun back(): PageSnapshot
    suspend fun captureJpeg(maxWidth: Int = 640): ByteArray?

    /** 人工接管时向当前聚焦输入框插入文本（支持中文 IME 文本）。 */
    suspend fun typeActive(text: String)
}

fun interface LlmCaller {
    suspend fun complete(messages: List<AiMessage>): String
}

sealed interface AgentEvent {
    data class StatusChanged(val status: AgentStatus) : AgentEvent
    data class StepAdded(val step: AgentStep, val snapshot: PageSnapshot) : AgentEvent
    data class Finished(val result: String) : AgentEvent
    data class Failed(val error: String) : AgentEvent
}

class AgentRunner(
    private val driver: PageDriver,
    private val llm: LlmCaller,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val onEvent: (AgentEvent) -> Unit,
) {
    companion object {
        val VALID_ACTIONS = setOf("open_url", "click", "fill", "scroll", "press", "back", "wait", "ask_user", "finish")

        fun isSafeHttpUrl(url: String): Boolean {
            val t = url.trim()
            if (!t.startsWith("http://", true) && !t.startsWith("https://", true)) return false
            return Regex("^https?://[^\\s]+$", RegexOption.IGNORE_CASE).matches(t)
        }

        fun resolveSafeUrl(baseUrl: String, raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty()) return null
            val candidate = if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
                t
            } else {
                if (baseUrl.isBlank()) return null
                runCatching { URI(baseUrl).resolve(t).toString() }.getOrNull() ?: return null
            }
            return if (isSafeHttpUrl(candidate)) candidate else null
        }

        private fun intField(obj: org.json.JSONObject, vararg keys: String): Int {
            for (k in keys) {
                val v = obj.opt(k)
                when (v) {
                    is Number -> return v.toInt()
                    is String -> v.trim().toIntOrNull()?.let { return it }
                }
            }
            return -1
        }

        fun parseAgentAction(raw: String): AgentAction {
            val obj = AiClient.parseJsonObj(raw)
                ?: throw IllegalArgumentException("not a JSON object")
            val action = obj.optString("action").ifBlank { obj.optString("type") }.trim().lowercase()
            if (action !in VALID_ACTIONS) throw IllegalArgumentException("unknown action: $action")
            val thought = obj.optString("thought").ifBlank {
                obj.optString("reasoning").ifBlank { obj.optString("reason") }
            }.trim()
            val ref = intField(obj, "ref", "index", "id")
            val text = obj.optString("text")
            val url = obj.optString("url").trim()
            val result = obj.optString("result").ifBlank { obj.optString("answer") }

            when (action) {
                "open_url" -> if (url.isBlank()) throw IllegalArgumentException("open_url requires url")
                "click" -> if (ref < 0) throw IllegalArgumentException("click requires ref")
                "fill" -> if (ref < 0 || !obj.has("text")) throw IllegalArgumentException("fill requires ref and text")
                "press" -> if (text.isBlank() && obj.optString("key").isBlank()) throw IllegalArgumentException("press requires key")
            }

            return AgentAction(
                thought = thought,
                action = action,
                url = url,
                ref = ref,
                text = text.ifEmpty { obj.optString("value") },
                deltaY = intField(obj, "deltaY", "dy").let { if (it == -1) 600 else it }.coerceIn(-5000, 5000),
                key = obj.optString("key").ifBlank { text },
                result = result,
            )
        }

        fun formatObservation(s: PageSnapshot): String {
            val sb = StringBuilder()
            sb.append("URL：").append(s.url).append('\n')
            sb.append("标题：").append(s.title).append('\n')
            sb.append("可见文本：").append(s.text.take(1800)).append('\n')
            sb.append("可交互元素（按 ref 操作）：\n")
            for (el in s.elements.take(60)) {
                val typePart = if (el.type.isNotBlank()) " type=${el.type}" else ""
                sb.append('[').append(el.ref).append("] <").append(el.tag).append(typePart).append("> ")
                    .append(el.text.take(70).replace('\n', ' ')).append('\n')
            }
            if (s.elements.size > 60) sb.append("…（其余 ").append(s.elements.size - 60).append(" 个元素可滚动后查看）\n")
            return sb.toString()
        }

        fun buildSystemPrompt(goal: String): String = """
你是运行在一台安卓手机内置浏览器（WebView）里的网页操作 Agent。请按用户给的目标自主操作浏览器并交付真实结果。
【严格输出格式】每一步只输出一个 JSON 对象（不要代码块、不要额外解释）：
{"thought":"这一步为什么这么做（简短）","action":"open_url|click|fill|scroll|press|back|wait|ask_user|finish","url":"https://...","ref":0,"text":"","key":"Enter","deltaY":600,"result":""}
【字段使用规则】
- open_url：只需 url（仅支持 http/https）。首次打开目标网站或跳转网址时使用。
- click：只需 ref（从当前观察的 [ref] 列表里选）。点击链接、按钮或搜索结果。
- fill：需要 ref 和 text（输入文字；要清空就传空字符串 text）。
- scroll：可选 deltaY（正数向下滚动，负数向上，默认 600）。
- press：需要 key（如 Enter 回车提交表单、Tab）。
- back：返回上一页。
- wait：等待页面加载（当前页面正在加载时使用）。
- ask_user：遇到登录、扫码、验证码、支付或必须由人决定的事项时调用，并在 text 中写清楚需要人做什么。调用后会暂停等待人工处理，人处理完并交还时会收到人的备注。
- finish：任务真正完成时调用，在 result 中给出完整、可直接阅读的答案，并附上信息来源 URL。不要编造页面上没看到的事实、数字或链接。
【行为纪律】
- 一次只做一个动作，然后阅读新的页面观察再决定下一步。
- 目标：$goal
""".trimIndent()

        /** 保留首条 system 与目标 user，截断中间过长历史，避免小上下文模型 token 爆掉。 */
        fun trimHistory(messages: List<AiMessage>, maxTail: Int = 14): List<AiMessage> {
            if (messages.size <= maxTail + 2) return messages.toList()
            val head = messages.take(2)
            val tail = messages.takeLast(maxTail).toMutableList()
            // 保证第一条 tail 不是孤立的 user 观察（尽量以 user 开头即可；若 tail 首条是 assistant 则在头部补一条衔接 user）
            if (tail.isNotEmpty() && tail.first().role == "assistant") {
                tail.add(0, AiMessage("user", "（前序步骤摘要已省略，下面是最近的操作与观察，请基于当前最新页面继续。）"))
            }
            return head + tail
        }
    }

    @Volatile private var paused = false
    @Volatile private var waitingUser = false
    @Volatile private var cancelled = false
    @Volatile private var pendingNote: String? = null

    fun requestPause() {
        paused = true
    }

    fun handback(note: String = "") {
        pendingNote = note.trim()
        paused = false
        waitingUser = false
    }

    fun cancel() {
        cancelled = true
        paused = false
        waitingUser = false
    }

    fun isPaused(): Boolean = paused || waitingUser

    private fun appendUser(messages: MutableList<AiMessage>, text: String) {
        val last = messages.lastOrNull()
        if (last != null && last.role == "user") {
            messages[messages.lastIndex] = AiMessage("user", last.content + "\n\n" + text)
        } else {
            messages.add(AiMessage("user", text))
        }
    }

    private suspend fun waitForHumanIfNeeded(messages: MutableList<AiMessage>) {
        if (!paused && !waitingUser) return
        val isAskUser = waitingUser
        onEvent(AgentEvent.StatusChanged(if (isAskUser) AgentStatus.WAITING_USER else AgentStatus.PAUSED_USER))
        while ((paused || waitingUser) && !cancelled) {
            sleep(150)
        }
        if (cancelled) return
        val note = pendingNote?.takeIf { it.isNotBlank() } ?: if (isAskUser) "用户已完成人工处理" else "用户已接管并交还，请根据当前最新页面状态继续。"
        pendingNote = null
        val snap = driver.snapshot()
        appendUser(messages, "人工处理说明：$note\n交还后当前页面状态：\n" + formatObservation(snap))
        onEvent(AgentEvent.StatusChanged(AgentStatus.RUNNING))
    }

    suspend fun run(goal: String, startUrl: String = "", maxSteps: Int = 16) {
        val limit = maxSteps.coerceIn(1, 60)
        onEvent(AgentEvent.StatusChanged(AgentStatus.RUNNING))
        var lastSnap = PageSnapshot()
        val messages = mutableListOf<AiMessage>(
            AiMessage("system", buildSystemPrompt(goal)),
            AiMessage("user", "任务目标：$goal"),
        )

        try {
            val cleanStart = startUrl.trim()
            if (cleanStart.isNotEmpty()) {
                val safe = resolveSafeUrl("", cleanStart)
                if (safe == null) {
                    onEvent(AgentEvent.Failed("起始链接不合法（仅允许 http/https）"))
                    onEvent(AgentEvent.StatusChanged(AgentStatus.FAILED))
                    return
                }
                lastSnap = driver.openUrl(safe)
                appendUser(messages, "已为你打开起始页面：\n" + formatObservation(lastSnap))
            } else {
                lastSnap = runCatching { driver.snapshot() }.getOrDefault(PageSnapshot())
            }

            var stepNo = 0
            while (stepNo < limit) {
                if (cancelled) break
                waitForHumanIfNeeded(messages)
                if (cancelled) break

                val rawReply = try {
                    llm.complete(trimHistory(messages))
                } catch (e: Exception) {
                    if (cancelled || e is kotlinx.coroutines.CancellationException) break
                    onEvent(AgentEvent.Failed("模型调用失败：" + (e.message ?: e.javaClass.simpleName)))
                    onEvent(AgentEvent.StatusChanged(AgentStatus.FAILED))
                    return
                }

                if (cancelled) break

                // 模型输出期间人点了接管：绝不抢在接管后执行模型的动作
                if (paused) {
                    messages.add(AiMessage("assistant", rawReply.take(1200)))
                    waitForHumanIfNeeded(messages)
                    if (cancelled) break
                    continue
                }

                val action = try {
                    parseAgentAction(rawReply)
                } catch (e: Exception) {
                    stepNo++
                    val msg = "输出不是合法动作 JSON：${e.message?.take(120)}"
                    onEvent(
                        AgentEvent.StepAdded(
                            AgentStep(stepNo, "模型输出需要修正", "format_retry", ok = false, note = msg),
                            lastSnap,
                        ),
                    )
                    messages.add(AiMessage("assistant", rawReply.take(800)))
                    appendUser(messages, "格式错误：$msg。请只输出一个合法 JSON 动作对象（不要代码块和多余文字）。")
                    continue
                }

                stepNo++
                messages.add(AiMessage("assistant", rawReply.take(1200)))

                when (action.action) {
                    "finish" -> {
                        val finalText = action.result.ifBlank { action.text.ifBlank { action.thought } }.ifBlank { "任务已完成。" }
                        val shot = runCatching { driver.captureJpeg() }.getOrNull()
                        onEvent(
                            AgentEvent.StepAdded(
                                AgentStep(stepNo, action.thought, "finish", detail = finalText.take(300), ok = true, jpeg = shot),
                                lastSnap,
                            ),
                        )
                        onEvent(AgentEvent.Finished(finalText))
                        onEvent(AgentEvent.StatusChanged(AgentStatus.SUCCEEDED))
                        return
                    }

                    "ask_user" -> {
                        val question = action.text.ifBlank { action.thought }.ifBlank { "请人工查看当前页面后继续。" }
                        onEvent(
                            AgentEvent.StepAdded(
                                AgentStep(stepNo, action.thought, "ask_user", detail = question, ok = true),
                                lastSnap,
                            ),
                        )
                        waitingUser = true
                        waitForHumanIfNeeded(messages)
                        if (cancelled) break
                        continue
                    }

                    else -> {
                        var ok = true
                        var detail = ""
                        var nextSnap = lastSnap
                        try {
                            when (action.action) {
                                "open_url" -> {
                                    val safe = resolveSafeUrl(lastSnap.url, action.url)
                                    if (safe == null) throw IllegalArgumentException("禁止访问非 http/https 或不安全的链接")
                                    nextSnap = driver.openUrl(safe)
                                    detail = safe
                                }
                                "click" -> { nextSnap = driver.click(action.ref); detail = "ref=${action.ref}" }
                                "fill" -> { nextSnap = driver.fill(action.ref, action.text); detail = "ref=${action.ref} text=${action.text.take(40)}" }
                                "scroll" -> { nextSnap = driver.scroll(action.deltaY); detail = "deltaY=${action.deltaY}" }
                                "press" -> { nextSnap = driver.press(action.key); detail = "key=${action.key}" }
                                "back" -> { nextSnap = driver.back(); detail = "" }
                                "wait" -> { sleep(900); nextSnap = driver.snapshot(); detail = "等待页面稳定" }
                            }
                        } catch (e: Exception) {
                            if (cancelled) break
                            ok = false
                            detail = e.message ?: e.javaClass.simpleName
                            nextSnap = runCatching { driver.snapshot() }.getOrDefault(lastSnap)
                        }
                        lastSnap = nextSnap
                        val shot = if (ok) runCatching { driver.captureJpeg() }.getOrNull() else null
                        onEvent(
                            AgentEvent.StepAdded(
                                AgentStep(stepNo, action.thought, action.action, detail = detail, ok = ok, note = if (ok) action.text.take(60) else detail, jpeg = shot),
                                lastSnap,
                            ),
                        )
                        appendUser(
                            messages,
                            (if (ok) "上一步执行成功。" else "上一步执行失败：$detail") + "\n最新页面观察：\n" + formatObservation(lastSnap),
                        )
                    }
                }
            }

            if (cancelled) {
                onEvent(AgentEvent.StatusChanged(AgentStatus.CANCELLED))
            } else {
                onEvent(AgentEvent.Failed("已达到最大步骤上限（$limit 步），任务自动停止；可人工接管查看当前结果。"))
                onEvent(AgentEvent.StatusChanged(AgentStatus.FAILED))
            }
        } catch (e: Exception) {
            if (cancelled || e is kotlinx.coroutines.CancellationException) {
                onEvent(AgentEvent.StatusChanged(AgentStatus.CANCELLED))
            } else {
                onEvent(AgentEvent.Failed(e.message ?: e.javaClass.simpleName))
                onEvent(AgentEvent.StatusChanged(AgentStatus.FAILED))
            }
        }
    }
}
