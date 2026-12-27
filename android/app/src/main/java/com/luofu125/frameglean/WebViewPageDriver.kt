package com.luofu125.frameglean

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * 基于 Android WebView 的 PageDriver 实现（不依赖 Node 侧车）。
 * 所有 WebView 操作切到主线程执行，JS evaluateJavascript 带超时保护。
 */
class WebViewPageDriver(initial: WebView? = null) : PageDriver {

    @Volatile var webView: WebView? = initial

    fun attach(wv: WebView) {
        webView = wv
    }

    fun detach(wv: WebView) {
        if (webView === wv) webView = null
    }

    companion object {
        /** evaluateJavascript 返回的是 JSON 字符串字面量（二次编码），这里解包回原始字符串。 */
        fun unwrapJsResult(raw: String?): String {
            if (raw.isNullOrBlank() || raw == "null") return ""
            return runCatching {
                val v = JSONTokener(raw).nextValue()
                v as? String ?: raw
            }.getOrDefault(raw)
        }

        fun parseSnapshotJson(jsonText: String): PageSnapshot {
            val o = runCatching { JSONObject(jsonText) }.getOrNull() ?: return PageSnapshot()
            val arr: JSONArray = o.optJSONArray("elements") ?: JSONArray()
            val els = ArrayList<UiElement>()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                els.add(
                    UiElement(
                        ref = e.optInt("ref", -1),
                        tag = e.optString("tag").lowercase(),
                        text = e.optString("text").take(120),
                        type = e.optString("type").take(30),
                    )
                )
            }
            return PageSnapshot(
                url = o.optString("url"),
                title = o.optString("title"),
                elements = els,
                text = o.optString("text").take(4000),
            )
        }

        internal const val SCAN_JS = """
(function(){
  try {
    var nodes = document.querySelectorAll('a, button, input, textarea, select, [role="button"], [contenteditable="true"]');
    var out = [];
    for (var i = 0; i < nodes.length && out.length < 80; i++) {
      var el = nodes[i];
      var r = el.getBoundingClientRect();
      var cs = window.getComputedStyle(el);
      if (r.width < 2 || r.height < 2 || cs.display === 'none' || cs.visibility === 'hidden' || Number(cs.opacity) === 0) continue;
      var ref = String(out.length);
      el.setAttribute('data-fg-ref', ref);
      var label = (el.innerText || el.textContent || el.value || el.getAttribute('placeholder') || el.getAttribute('aria-label') || el.getAttribute('title') || '').trim().slice(0, 90);
      out.push({ref: out.length, tag: el.tagName, type: el.getAttribute('type') || '', text: label});
    }
    return JSON.stringify({
      url: location.href,
      title: document.title || '',
      elements: out,
      text: ((document.body && (document.body.innerText || document.body.textContent)) || '').slice(0, 2600)
    });
  } catch (e) {
    return JSON.stringify({url: location.href, title: document.title || '', elements: [], text: 'scan error: ' + e.message});
  }
})()
"""

        internal fun actJs(bodyJs: String): String = """
(function(){
  try {
    $bodyJs
  } catch (e) { return 'ERR:' + e.message; }
})()
"""
    }

    private suspend fun eval(js: String, timeoutMs: Long = 15000): String {
        val wv = webView ?: throw IllegalStateException("WebView 尚未就绪")
        return withTimeout(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<String> { cont ->
                    try {
                        wv.evaluateJavascript(js) { value ->
                            if (cont.isActive) cont.resume(unwrapJsResult(value))
                        }
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resume("")
                    }
                }
            }
        }
    }

    private suspend fun onMainUi(block: (WebView) -> Unit) = withContext(Dispatchers.Main) {
        val wv = webView ?: throw IllegalStateException("WebView 尚未就绪")
        block(wv)
    }

    private suspend fun waitSettled(minMs: Long = 650, maxMs: Long = 3500) {
        delay(minMs)
        val deadline = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < deadline) {
            val state = runCatching { eval("document.readyState", 4000) }.getOrDefault("").trim('"')
            if (state == "complete") return
            delay(200)
        }
    }

    override suspend fun snapshot(): PageSnapshot = parseSnapshotJson(eval(SCAN_JS))

    override suspend fun openUrl(url: String): PageSnapshot {
        onMainUi { wv -> wv.loadUrl(url) }
        waitSettled(800, 5000)
        return snapshot()
    }

    override suspend fun click(ref: Int): PageSnapshot {
        require(ref >= 0) { "ref 非法" }
        val res = eval(actJs("var el = document.querySelector('[data-fg-ref=\"$ref\"]'); if (!el) return 'ERR:元素已失效 ref=$ref'; el.scrollIntoView({block:'center'}); el.click(); return 'OK';"))
        if (res.startsWith("ERR:")) throw IllegalStateException(res)
        waitSettled(800, 4500)
        return snapshot()
    }

    override suspend fun fill(ref: Int, text: String): PageSnapshot {
        require(ref >= 0) { "ref 非法" }
        val encoded = JSONObject.quote(text)
        val js = actJs(
            """
            var el = document.querySelector('[data-fg-ref="$ref"]');
            if (!el) return 'ERR:元素已失效 ref=$ref';
            el.scrollIntoView({block:'center'});
            el.focus();
            var valText = $encoded;
            var tag = el.tagName.toLowerCase();
            if (tag === 'input' || tag === 'textarea') {
                var proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                if (desc && desc.set) desc.set.call(el, valText); else el.value = valText;
            } else if (el.isContentEditable) {
                el.innerText = valText;
            } else {
                return 'ERR:目标元素不支持输入 ref=$ref';
            }
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            return 'OK';
            """.trimIndent(),
        )
        if (js.startsWith("ERR:")) throw IllegalStateException(js)
        delay(300)
        return snapshot()
    }

    override suspend fun press(key: String): PageSnapshot {
        val k = key.trim().ifBlank { "Enter" }
        val kQuote = JSONObject.quote(k)
        val pressRes = eval(
            actJs(
                """
                var k = $kQuote;
                var active = document.activeElement || document.body;
                active.dispatchEvent(new KeyboardEvent('keydown', {key:k, code:k, bubbles:true}));
                active.dispatchEvent(new KeyboardEvent('keypress', {key:k, bubbles:true}));
                if (k === 'Enter' && active && active.form) {
                    try { active.form.requestSubmit ? active.form.requestSubmit() : active.form.submit(); } catch (e2) { }
                } else if (k === 'Enter' && active) {
                    try { active.dispatchEvent(new KeyboardEvent('keyup', {key:k, bubbles:true})); } catch (e3) { }
                }
                return 'OK';
                """.trimIndent(),
            ),
        )
        if (pressRes.startsWith("ERR:")) throw IllegalStateException(pressRes)
        waitSettled(700, 3500)
        return snapshot()
    }

    override suspend fun scroll(deltaY: Int): PageSnapshot {
        eval("window.scrollBy(0, $deltaY); 'OK'")
        delay(400)
        return snapshot()
    }

    override suspend fun back(): PageSnapshot {
        onMainUi { wv -> if (wv.canGoBack()) wv.goBack() }
        waitSettled(700, 3500)
        return snapshot()
    }

    override suspend fun typeActive(text: String) {
        if (text.isEmpty()) return
        val encoded = JSONObject.quote(text)
        val typeRes = eval(
            actJs(
                """
                var el = document.activeElement;
                if (!el || el === document.body) return 'ERR:请先在页面上点击一个输入框';
                var t = $encoded;
                var tag = el.tagName.toLowerCase();
                if (tag === 'input' || tag === 'textarea') {
                    var cur = el.value || '';
                    var next = cur + t;
                    var proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (desc && desc.set) desc.set.call(el, next); else el.value = next;
                    el.dispatchEvent(new Event('input', {bubbles:true}));
                    el.dispatchEvent(new Event('change', {bubbles:true}));
                    return 'OK';
                } else if (el.isContentEditable) {
                    el.innerText = (el.innerText || '') + t;
                    el.dispatchEvent(new Event('input', {bubbles:true}));
                    return 'OK';
                }
                return 'ERR:当前焦点不是输入框';
                """.trimIndent(),
            ),
        )
        if (typeRes.startsWith("ERR:")) throw IllegalStateException(typeRes)
        delay(150)
    }

    override suspend fun captureJpeg(maxWidth: Int): ByteArray? = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext null
        runCatching {
            val w = wv.width
            val h = wv.height
            if (w <= 0 || h <= 0) return@runCatching null
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(raw)
            wv.draw(canvas)
            val scaled = if (w > maxWidth && maxWidth > 0) {
                val nh = (h.toFloat() * maxWidth / w).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(raw, maxWidth, nh, true)
            } else raw
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
            if (scaled !== raw) scaled.recycle()
            raw.recycle()
            out.toByteArray()
        }.getOrNull()
    }
}
