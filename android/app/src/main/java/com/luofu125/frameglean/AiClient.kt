package com.luofu125.frameglean

import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class AiMessage(val role: String, val content: String)

data class AiReply(
    val text: String,
    val model: String,
    val finish: String = "",
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
)

class AiException(
    message: String,
    val status: Int = 0,
    @StringRes val hintRes: Int = 0,
) : Exception(message)

data class AiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val model: String,
    @StringRes val hint: Int,
)

data class FiveResult(
    val fields: Map<String, String>,
    val truncated: Boolean,
    val model: String,
    val raw: String,
) {
    val missing: List<String>
        get() = listOf("conclusion", "audience", "scene", "framework", "style").filter { it !in fields }
}

/**
 * OpenAI 兼容客户端 + 工作台拆解解析器（与桌面 main.js 的 aiChat / parseFive 对齐）。
 * 不依赖 Android Context，可用 MockWebServer 在 JVM 单测中直接验证协议、请求头与解析边界。
 */
object AiClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    val PRESETS = listOf(
        AiPreset(
            "zhipu", "GLM-4.7-Flash",
            "https://open.bigmodel.cn/api/paas/v4", "glm-4.7-flash", R.string.ai_hint_zhipu,
        ),
        AiPreset(
            "deepseek", "DeepSeek",
            "https://api.deepseek.com/v1", "deepseek-flash", R.string.ai_hint_deepseek,
        ),
        AiPreset(
            "silicon", "SiliconFlow",
            "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct", R.string.ai_hint_silicon,
        ),
        AiPreset(
            "ollama", "Ollama",
            "http://127.0.0.1:11434/v1", "qwen2.5:7b", R.string.ai_hint_ollama,
        ),
    )

    private val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    private fun endpoint(baseUrl: String): String = baseUrl.trim().replace(Regex("/+$"), "") + "/chat/completions"

    fun detectPreset(baseUrl: String): String {
        val b = baseUrl.lowercase()
        if (b.isBlank()) return ""
        return PRESETS.firstOrNull { b.contains(it.baseUrl.substringAfter("://").substringBefore('/')) }?.id.orEmpty()
    }

    suspend fun chat(
        cfg: AiConfig,
        system: String?,
        user: String,
        temperature: Double = 0.6,
        maxTokens: Int = 3000,
        timeoutMs: Long = 180000,
        client: OkHttpClient? = null,
    ): AiReply = chatMessages(
        cfg,
        listOfNotNull(system?.takeIf { it.isNotBlank() }?.let { AiMessage("system", it) }, AiMessage("user", user)),
        temperature = temperature,
        maxTokens = maxTokens,
        timeoutMs = timeoutMs,
        client = client,
    )

    suspend fun chatMessages(
        cfg: AiConfig,
        messages: List<AiMessage>,
        temperature: Double = 0.6,
        maxTokens: Int = 3000,
        timeoutMs: Long = 180000,
        client: OkHttpClient? = null,
    ): AiReply = withContext(Dispatchers.IO) {
        if (cfg.baseUrl.isBlank() || cfg.model.isBlank()) {
            throw AiException("AI base URL or model not configured", hintRes = R.string.ai_err_not_configured)
        }
        val url = endpoint(cfg.baseUrl)
        val apiKey = cleanAiKey(cfg.apiKey)
        val body = JSONObject()
            .put("model", cfg.model.trim())
            .put("messages", JSONArray().apply {
                messages.forEach { m -> put(JSONObject().put("role", m.role).put("content", m.content)) }
            })
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .put("stream", false)
        if (Regex("bigmodel\\.cn", RegexOption.IGNORE_CASE).containsMatchIn(cfg.baseUrl)) {
            body.put("thinking", JSONObject().put("type", "disabled"))
        }

        val rb = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA))
        if (apiKey.isNotEmpty()) rb.header("Authorization", "Bearer $apiKey")

        val c = (client ?: sharedClient).newBuilder()
            .connectTimeout(minOf(30_000L, timeoutMs).coerceAtLeast(1000), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.coerceAtLeast(1000), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.coerceAtLeast(1000), TimeUnit.MILLISECONDS)
            .build()

        try {
            c.newCall(rb.build()).execute().use { r ->
                val raw = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    var msg = raw.take(300)
                    try {
                        val j = JSONObject(raw)
                        val err = j.optJSONObject("error")
                        msg = (err?.optString("message")?.takeIf { it.isNotBlank() }
                            ?: err?.optString("code")?.takeIf { it.isNotBlank() }
                            ?: j.optString("message").takeIf { it.isNotBlank() }
                            ?: msg)
                    } catch (_: Exception) { }
                    var hintRes = 0
                    if (r.code == 401 || r.code == 403) {
                        val half = Regex("bigmodel\\.cn", RegexOption.IGNORE_CASE).containsMatchIn(cfg.baseUrl) && apiKey.isNotEmpty() && !apiKey.contains('.')
                        hintRes = if (half) R.string.ai_hint_half_key else R.string.ai_hint_key_401
                    } else if (r.code == 404 || Regex("model.*(not|invalid|不存在)", RegexOption.IGNORE_CASE).containsMatchIn(msg)) {
                        hintRes = R.string.ai_hint_model_404
                    }
                    throw AiException("HTTP ${r.code}: $msg", status = r.code, hintRes = hintRes)
                }
                val j = try {
                    JSONObject(raw)
                } catch (_: Exception) {
                    throw AiException("Response is not JSON: " + raw.take(160), hintRes = R.string.ai_err_bad_json)
                }
                val choice = j.optJSONArray("choices")?.optJSONObject(0) ?: JSONObject()
                val msg = choice.optJSONObject("message") ?: JSONObject()
                val text = when {
                    msg.optString("content").isNotBlank() -> msg.optString("content")
                    choice.optString("text").isNotBlank() -> choice.optString("text")
                    else -> msg.optString("reasoning_content")
                }.trim()
                if (text.isEmpty()) {
                    throw AiException("Model returned empty content", hintRes = R.string.ai_err_empty_content)
                }
                val usage = j.optJSONObject("usage")
                AiReply(
                    text = text,
                    model = j.optString("model").ifBlank { cfg.model },
                    finish = choice.optString("finish_reason"),
                    promptTokens = usage?.optLong("prompt_tokens", 0) ?: 0,
                    completionTokens = usage?.optLong("completion_tokens", 0) ?: 0,
                )
            }
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            val timedOut = e.message.orEmpty().let { it.contains("timeout", true) || it.contains("timed out", true) }
            throw AiException(e.message ?: e.javaClass.simpleName, hintRes = if (timedOut) R.string.ai_hint_timeout else R.string.ai_hint_connect_fail)
        }
    }

    /** 与桌面 main.js parseFive 逐行等价：①~⑤ 优先，退化为 1. 2. 编号列表。 */
    fun parseFive(text: String): Map<String, String> {
        val src = text.orEmpty()
        val keys = listOf("conclusion", "audience", "scene", "framework", "style")
        val stripPrefix = Regex("^[\\s*_]*[^\\n：:]{1,14}[：:]\\s*")

        fun split(markPos: List<Int>, startPos: List<Int>): MutableMap<String, String> {
            val out = LinkedHashMap<String, String>()
            for (i in 0 until 5) {
                if (markPos[i] < 0 || startPos[i] < 0) continue
                val from = startPos[i].coerceAtMost(src.length)
                val to = if (i < 4 && markPos[i + 1] > markPos[i]) markPos[i + 1].coerceAtMost(src.length) else src.length
                if (to <= from) continue
                var seg = src.substring(from, to).trim()
                seg = seg.replaceFirst(stripPrefix, "")
                seg = seg.replace("**", "").trim()
                if (seg.isNotEmpty()) out[keys[i]] = seg
            }
            return out
        }

        val marks = listOf('①', '②', '③', '④', '⑤')
        val mark1 = marks.map { src.indexOf(it) }
        val primary = split(mark1, mark1.map { if (it < 0) -1 else it + 1 })
        if (primary.size >= 3) return primary

        val mark2 = ArrayList<Int>()
        val start2 = ArrayList<Int>()
        for (i in 1..5) {
            val m = Regex("(?:^|\\n)\\s*$i\\s*[.、)）]\\s*").find(src)
            mark2.add(m?.range?.first ?: -1)
            start2.add(if (m != null) m.range.first + m.value.length else -1)
        }
        val second = split(mark2, start2)
        return if (primary.size >= second.size) primary else second
    }

    /** 提取文本中第一个平衡闭合的 JSON 对象/数组子串（忽略字符串字面量与转义内的括号）。 */
    fun extractBalanced(text: String, open: Char, close: Char): String? {
        val src = text.orEmpty()
        val start = src.indexOf(open)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until src.length) {
            val ch = src[i]
            if (inStr) {
                when {
                    esc -> esc = false
                    ch == '\\' -> esc = true
                    ch == '"' -> inStr = false
                }
                continue
            }
            when (ch) {
                '"' -> inStr = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return src.substring(start, i + 1)
                }
            }
        }
        return null
    }

    fun parseJsonObj(text: String): JSONObject? = extractBalanced(text, '{', '}')?.let { s ->
        runCatching { JSONObject(s) }.getOrNull()
    }

    fun parseJsonArr(text: String): JSONArray? = extractBalanced(text, '[', ']')?.let { s ->
        runCatching { JSONArray(s) }.getOrNull()
    }

    suspend fun decompose(cfg: AiConfig, prompt: String, client: OkHttpClient? = null): FiveResult {
        val ai = chat(
            cfg,
            system = "你是短视频内容结构分析师，严格按用户要求的格式输出，不要寒暄、不要解释过程。",
            user = prompt,
            temperature = 0.5,
            maxTokens = 6000,
            client = client,
        )
        val five = parseFive(ai.text)
        if (five.isEmpty()) {
            throw AiException("AI output has no ①~⑤ sections: " + ai.text.take(120), hintRes = R.string.ai_err_no_five)
        }
        return FiveResult(five, ai.finish == "length", ai.model, ai.text)
    }

    suspend fun testConnection(cfg: AiConfig, client: OkHttpClient? = null): AiReply = chat(
        cfg, system = null, user = "ping", temperature = 0.0, maxTokens = 32, timeoutMs = 45000, client = client,
    )

    /** 批量翻译文本行，严格按原顺序返回等长列表；分块 25 行一次。 */
    suspend fun translateLines(
        cfg: AiConfig,
        lines: List<String>,
        targetLang: String,
        client: OkHttpClient? = null,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<String>(lines.size)
        for (batch in lines.chunked(25)) {
            val reply = chat(
                cfg,
                system = "你是专业字幕翻译。把用户给的 JSON 字符串数组逐条翻译成「$targetLang」，保持条数和顺序完全一致，只输出 JSON 字符串数组，不要任何解释或代码块标记。",
                user = JSONArray(batch).toString(),
                temperature = 0.2,
                maxTokens = 4000,
                client = client,
            )
            val arr = parseJsonArr(reply.text)
                ?: throw AiException("Translation did not return a JSON array", hintRes = R.string.ai_err_bad_json)
            if (arr.length() != batch.size) {
                throw AiException("Translation count mismatch (${arr.length()} vs ${batch.size})", hintRes = R.string.ai_err_translate_count)
            }
            for (i in 0 until arr.length()) out.add(arr.optString(i).trim())
        }
        return out
    }
}
