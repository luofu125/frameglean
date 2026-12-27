package com.luofu125.frameglean

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

private fun sanitizeName(s: String): String =
    s.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(60).ifBlank { "video" }

private fun guessExt(url: String): String {
    val path = url.substringBefore('?').lowercase()
    val ext = path.substringAfterLast('.', "")
    return if (ext in listOf("mp4", "m4v", "mov", "webm", "mkv", "ts")) ".$ext" else ".mp4"
}

private fun isHlsUrl(url: String): Boolean = url.substringBefore('?').lowercase().endsWith(".m3u8")

private fun looksLikeMedia(u: String): Boolean {
    val path = u.substringBefore('?').lowercase()
    return path.endsWith(".mp4") || path.endsWith(".m3u8") || path.endsWith(".m4v") ||
        path.endsWith(".mov") || path.endsWith(".flv") || path.endsWith(".webm") ||
        u.contains("mime_type=video", true)
}

private fun platformOfUrl(u: String): String = when {
    Regex("douyin|iesdouyin", RegexOption.IGNORE_CASE).containsMatchIn(u) -> "douyin"
    Regex("bilibili|b23\\.tv", RegexOption.IGNORE_CASE).containsMatchIn(u) -> "bilibili"
    Regex("xiaohongshu|xhslink", RegexOption.IGNORE_CASE).containsMatchIn(u) -> "xhs"
    Regex("kuaishou", RegexOption.IGNORE_CASE).containsMatchIn(u) -> "kuaishou"
    else -> "other"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SniffWebView(url: String, onFound: (String) -> Unit) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(360.dp),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.userAgentString = LinkResolver.UA_MOBILE
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val u = request?.url?.toString()
                        if (u != null && looksLikeMedia(u)) onFound(u)
                        return null
                    }
                }
                loadUrl(url)
                holder[0] = this
            }
        },
    )
    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { wv ->
                runCatching { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() }
            }
            holder[0] = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinkScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AppSettings.get(ctx) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var resolved by remember { mutableStateOf<Resolved?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var stageText by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<Saved?>(null) }
    var captureUrl by remember { mutableStateOf<String?>(null) }
    var captured by remember { mutableStateOf<List<String>>(emptyList()) }
    var showDlSettings by remember { mutableStateOf(false) }
    var previewOpen by remember { mutableStateOf(false) }
    var previewChannel by remember { mutableStateOf(store.previewChannel()) }
    var dlSettings by remember { mutableStateOf(store.download()) }
    var activeTransfer by remember { mutableStateOf<Transfer?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val customEndpoint = store.customEndpoint()

    fun doResolve(forceCustom: Boolean = false) {
        if (text.isBlank()) {
            error = ctx.getString(R.string.link_empty)
            return
        }
        scope.launch {
            busy = true
            error = null
            message = null
            resolved = null
            saved = null
            previewOpen = false
            try {
                resolved = if (forceCustom) {
                    LinkResolver.resolveViaCustom(text, customEndpoint)
                } else {
                    LinkResolver.resolve(text, customEndpoint = customEndpoint)
                }
            } catch (e: Exception) {
                error = LinkResolver.formatError(ctx, e)
            } finally {
                busy = false
            }
        }
    }

    fun download(r: Resolved) {
        val job = scope.launch {
            downloading = true
            progress = 0f
            saved = null
            error = null
            message = null
            try {
                val dest = File(ctx.cacheDir, "dl").also { it.mkdirs() }
                val out = File(dest, sanitizeName(r.title) + guessExt(r.videoUrl))
                if (isHlsUrl(r.videoUrl)) {
                    stageText = ctx.getString(R.string.dl_hls_remuxing)
                    val remuxOut = File(dest, sanitizeName(r.title) + "_hls.mp4")
                    val res = Engine.remuxHls(r.videoUrl, r.headers, remuxOut, 0.0) { p ->
                        onMain { progress = if (p > 0f) p else progress }
                    }
                    stageText = null
                    if (!res.ok) throw ResolveError(res.message ?: "ffmpeg remux failed")
                    saved = withContext(Dispatchers.IO) { Saver.export(ctx, remuxOut) }
                } else {
                    val t = Transfer(headers = r.headers, opts = store.download().toOpts())
                    activeTransfer = t
                    t.fetch(r.videoUrl.toHttpUrlOrNull() ?: throw ResolveError("bad url"), out) { p ->
                        onMain { progress = p }
                    }
                    activeTransfer = null
                    saved = withContext(Dispatchers.IO) { Saver.export(ctx, out) }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    error = e.message ?: ctx.getString(R.string.download_failed)
                }
            } finally {
                activeTransfer = null
                stageText = null
                downloading = false
            }
        }
        downloadJob = job
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.desc_link),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.link_hint)) },
            minLines = 3,
            maxLines = 6,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { doResolve() }, enabled = !busy) {
                Text(stringResource(if (busy) R.string.resolving else R.string.resolve))
            }
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                if (!clip.isNullOrBlank()) text = clip
            }) { Text(stringResource(R.string.paste)) }
            TextButton(onClick = {
                doResolve(forceCustom = true)
            }, enabled = !busy && customEndpoint.isNotBlank()) {
                Text(stringResource(R.string.use_custom_now))
            }
        }
        if (customEndpoint.isBlank()) {
            Text(
                stringResource(R.string.custom_not_set_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 下载与预览设置（桌面链接提取页同款折叠面板）
        TextButton(onClick = { showDlSettings = !showDlSettings }) {
            Text(stringResource(R.string.dl_settings_title) + if (showDlSettings) " ▲" else " ▼")
        }
        if (showDlSettings) {
            DownloadSettingsSection(onSaved = { d, ch -> dlSettings = d; previewChannel = ch })
        } else {
            Text(
                stringResource(R.string.dl_threads_summary, dlSettings.startThreads, dlSettings.maxThreads),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        resolved?.let { r ->
            SectionCard {
                Text(r.title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(r.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (r.noteExtra.isNotBlank()) {
                    FilterChip(selected = true, onClick = {}, label = { Text(r.noteExtra) })
                }
                Spacer(Modifier.height(4.dp))
                Text(r.videoUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(onClick = { download(r) }, enabled = !downloading) {
                        Text(stringResource(if (downloading) R.string.downloading else R.string.download, (progress * 100).toInt()))
                    }
                    if (downloading) {
                        TextButton(onClick = {
                            downloadJob?.cancel()
                            activeTransfer?.cancel()
                            Engine.cancelAll()
                            downloading = false
                        }) { Text(stringResource(R.string.dl_cancel)) }
                    }
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", r.videoUrl))
                        message = ctx.getString(R.string.copied_url)
                    }) { Text(stringResource(R.string.copy_direct_url)) }
                    TextButton(onClick = { previewOpen = !previewOpen }) {
                        Text(stringResource(if (previewOpen) R.string.close_preview else R.string.preview_online))
                    }
                    TextButton(onClick = {
                        val pageUrl = LinkResolver.pickUrl(text) ?: r.videoUrl
                        vm.addViral(
                            Viral(
                                title = r.title,
                                platform = platformOfUrl(pageUrl),
                                url = pageUrl,
                            )
                        )
                        message = ctx.getString(R.string.saved_to_viral)
                    }) { Text(stringResource(R.string.save_to_viral)) }
                }

                if (previewOpen) {
                    Spacer(Modifier.height(6.dp))
                    RemotePreviewCard(r, channel = previewChannel)
                }
            }
        }

        if (downloading) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            stageText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        saved?.let { s ->
            SectionCard {
                Text(stringResource(R.string.download_done, s.display), color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { Saver.share(ctx, s) }) { Text(stringResource(R.string.share)) }
            }
        }

        message?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Text(
            stringResource(R.string.sniffer_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (captureUrl == null) {
            TextButton(onClick = {
                val u = LinkResolver.pickUrl(text)
                if (u == null) {
                    error = ctx.getString(R.string.link_empty)
                } else {
                    previewOpen = false
                    captured = emptyList()
                    captureUrl = u
                }
            }) { Text(stringResource(R.string.capture_page)) }
        } else {
            SniffWebView(captureUrl!!) { u ->
                onMain { captured = (captured + u).distinct().take(30) }
            }
            if (captured.isEmpty()) {
                Text(stringResource(R.string.capturing), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    stringResource(R.string.capture_done, captured.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                for (u in captured) {
                    Row {
                        Text(u.take(72), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            resolved = Resolved(
                                "captured", "video", u, R.string.link_generic_note,
                                mapOf("User-Agent" to LinkResolver.UA_MOBILE, "Referer" to captureUrl.orEmpty()),
                            )
                            captureUrl = null
                            previewOpen = false
                        }) { Text(stringResource(R.string.download)) }
                    }
                }
            }
            TextButton(onClick = { captureUrl = null }) { Text(stringResource(R.string.close)) }
        }
    }
}
