package com.luofu125.frameglean

import android.annotation.SuppressLint
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 会话挂在 MainViewModel 的 viewModelScope 上：用户切去转码或看工作台时 AI 仍在后台浏览器里继续干活。
 * 用 runSeq 代次号隔离已取消旧任务的迟到回调。
 */
class AgentSessionController(private val app: Application, private val scope: CoroutineScope) {
    var status by mutableStateOf(AgentStatus.IDLE)
        private set
    var steps by mutableStateOf<List<AgentStep>>(emptyList())
        private set
    var resultText by mutableStateOf<String?>(null)
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    var pageUrl by mutableStateOf("")
        private set
    var pageTitle by mutableStateOf("")
        private set
    var activeGoal by mutableStateOf("")
        private set
    var stepImages by mutableStateOf<Map<Int, android.graphics.Bitmap>>(emptyMap())
        private set

    private val driver = WebViewPageDriver()
    private var runner: AgentRunner? = null
    private var job: Job? = null
    private var runSeq = 0
    private var cachedWebView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(ctx: Context): WebView {
        val existing = cachedWebView
        if (existing != null) {
            (existing.parent as? ViewGroup)?.removeView(existing)
            driver.attach(existing)
            return existing
        }
        val wv = WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    // 拦截非 http/https 外部协议（intent:、tel:、私有 scheme），避免 AI 误触跳出 App
                    return !(u.startsWith("http://", true) || u.startsWith("https://", true))
                }
            }
        }
        cachedWebView = wv
        driver.attach(wv)
        return wv
    }

    fun attachDriver() {
        cachedWebView?.let { driver.attach(it) }
    }

    fun start(ctx: Context, goal: String, startUrl: String, maxSteps: Int) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return
        val aiCfg = AppSettings.get(ctx).ai()
        if (!aiCfg.configured) {
            errorText = ctx.getString(R.string.ai_err_not_configured)
            status = AgentStatus.FAILED
            return
        }
        if (startUrl.isNotBlank() && AgentRunner.resolveSafeUrl("", startUrl) == null) {
            errorText = ctx.getString(R.string.agent_bad_url)
            status = AgentStatus.FAILED
            return
        }

        runner?.cancel()
        job?.cancel()
        runSeq++
        val gen = runSeq
        steps = emptyList()
        stepImages = emptyMap()
        resultText = null
        errorText = null
        activeGoal = cleanGoal
        status = AgentStatus.RUNNING

        val llm = LlmCaller { msgs ->
            AiClient.chatMessages(aiCfg, msgs, temperature = 0.2, maxTokens = 1500).text
        }
        val r = AgentRunner(driver, llm, sleep = { delay(it) }) { ev ->
            if (gen != runSeq) return@AgentRunner
            handleEvent(ev)
        }
        runner = r
        job = scope.launch { r.run(cleanGoal, startUrl.trim(), maxSteps) }
    }

    private fun handleEvent(ev: AgentEvent) {
        when (ev) {
            is AgentEvent.StatusChanged -> status = ev.status
            is AgentEvent.StepAdded -> {
                steps = steps + ev.step
                pageUrl = ev.snapshot.url
                pageTitle = ev.snapshot.title
                ev.step.jpeg?.let { bytes ->
                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }?.getOrNull()?.let { bmp ->
                        val trimmed = (stepImages + (ev.step.index to bmp)).entries.sortedBy { it.key }.takeLast(20)
                        stepImages = trimmed.associate { it.key to it.value }
                    }
                }
            }
            is AgentEvent.Finished -> resultText = ev.result
            is AgentEvent.Failed -> errorText = ev.error
        }
    }

    fun requestPause() { runner?.requestPause() }

    fun handback(note: String) {
        runner?.handback(note)
    }

    fun stop() {
        runner?.cancel()
        val gen = runSeq
        scope.launch {
            delay(500)
            if (gen == runSeq && (status == AgentStatus.RUNNING || status == AgentStatus.PAUSED_USER || status == AgentStatus.WAITING_USER)) {
                status = AgentStatus.CANCELLED
            }
        }
    }

    fun typeToFocused(text: String, onResult: (Boolean, String) -> Unit) {
        scope.launch {
            try {
                driver.typeActive(text)
                onResult(true, "")
            } catch (e: Exception) {
                onResult(false, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun manualOpen(url: String, onResult: (Boolean, String) -> Unit) {
        scope.launch {
            try {
                val safe = AgentRunner.resolveSafeUrl("", url) ?: throw IllegalArgumentException("仅支持 http/https 链接")
                val snap = driver.openUrl(safe)
                pageUrl = snap.url
                pageTitle = snap.title
                onResult(true, "")
            } catch (e: Exception) {
                onResult(false, e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentScreen(vm: MainViewModel, onOpenAiSettings: () -> Unit = {}) {
    val ctx = LocalContext.current
    val agent = remember { vm.agent }
    val aiReady = AppSettings.get(ctx).ai().configured

    var goalInput by remember { mutableStateOf(agent.activeGoal) }
    var urlInput by remember { mutableStateOf("") }
    var maxSteps by remember { mutableStateOf(16) }
    var noteInput by remember { mutableStateOf("") }
    var typeInput by remember { mutableStateOf("") }
    var manualUrl by remember { mutableStateOf("") }
    var uiMsg by remember { mutableStateOf<String?>(null) }

    val isRunning = agent.status == AgentStatus.RUNNING
    val canHumanAct = agent.status == AgentStatus.PAUSED_USER || agent.status == AgentStatus.WAITING_USER

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.desc_agent),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!aiReady) {
            SectionCard {
                Text(stringResource(R.string.radar_ai_missing), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                Button(onClick = onOpenAiSettings) { Text(stringResource(R.string.go_to_ai_settings)) }
            }
        }

        SectionCard {
            OutlinedTextField(
                value = goalInput,
                onValueChange = { goalInput = it },
                label = { Text(stringResource(R.string.agent_goal_label)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text(stringResource(R.string.agent_start_url_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Text(stringResource(R.string.agent_max_steps, maxSteps), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in listOf(8, 16, 24, 32)) {
                    FilterChip(selected = maxSteps == n, onClick = { maxSteps = n }, label = { Text(n.toString()) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(
                    onClick = { agent.start(ctx, goalInput, urlInput, maxSteps); uiMsg = null },
                    enabled = !isRunning && goalInput.isNotBlank(),
                ) { Text(stringResource(if (isRunning) R.string.agent_running_short else R.string.agent_start)) }
                if (isRunning || canHumanAct) {
                    TextButton(onClick = { agent.stop() }) { Text(stringResource(R.string.agent_stop)) }
                }
            }
        }

        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            stringResource(
                                when (agent.status) {
                                    AgentStatus.IDLE -> R.string.agent_st_idle
                                    AgentStatus.RUNNING -> R.string.agent_st_running
                                    AgentStatus.PAUSED_USER -> R.string.agent_st_paused
                                    AgentStatus.WAITING_USER -> R.string.agent_st_waiting
                                    AgentStatus.SUCCEEDED -> R.string.agent_st_done
                                    AgentStatus.FAILED -> R.string.agent_st_failed
                                    AgentStatus.CANCELLED -> R.string.agent_st_cancelled
                                }
                            ),
                        )
                    },
                )
                Text(agent.pageTitle.ifBlank { "—" }, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), maxLines = 1)
            }
            if (agent.pageUrl.isNotBlank()) {
                Text(agent.pageUrl.take(100), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            }

            Spacer(Modifier.height(6.dp))

            // 实时 WebView：AI 运行时盖一层透明点击拦截层防止人机抢鼠标；接管后去掉拦截层由人直接操作
            Box(Modifier.fillMaxWidth().height(280.dp)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c -> agent.obtainWebView(c) },
                    update = { agent.attachDriver() },
                )
                if (isRunning) {
                    Box(
                        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Transparent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { },
                            ),
                    )
                }
            }

            DisposableEffect(Unit) {
                onDispose { agent.attachDriver() }
            }

            Spacer(Modifier.height(8.dp))

            if (isRunning) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { agent.requestPause() }) { Text(stringResource(R.string.agent_takeover)) }
                    TextButton(onClick = { agent.stop() }) { Text(stringResource(R.string.agent_stop)) }
                }
            }

            if (canHumanAct) {
                Text(
                    stringResource(if (agent.status == AgentStatus.WAITING_USER) R.string.agent_wait_human_hint else R.string.agent_takeover_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedTextField(
                    value = manualUrl,
                    onValueChange = { manualUrl = it },
                    label = { Text(stringResource(R.string.agent_manual_open_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                TextButton(onClick = {
                    agent.manualOpen(manualUrl) { ok, err ->
                        uiMsg = if (ok) ctx.getString(R.string.agent_opened) else err
                    }
                }, enabled = manualUrl.isNotBlank()) { Text(stringResource(R.string.agent_manual_go)) }

                OutlinedTextField(
                    value = typeInput,
                    onValueChange = { typeInput = it },
                    label = { Text(stringResource(R.string.agent_type_focused_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        enabled = typeInput.isNotBlank(),
                        onClick = {
                            agent.typeToFocused(typeInput) { ok, err ->
                                uiMsg = if (ok) ctx.getString(R.string.agent_typed_ok) else err
                                if (ok) typeInput = ""
                            }
                        },
                    ) { Text(stringResource(R.string.agent_type_send)) }

                    Button(onClick = {
                        agent.handback(noteInput)
                        noteInput = ""
                        uiMsg = ctx.getString(R.string.agent_handback_ok)
                    }) { Text(stringResource(R.string.agent_handback)) }
                }
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    label = { Text(stringResource(R.string.agent_note_label)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }

            uiMsg?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
            }
            agent.errorText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
            }
        }

        agent.resultText?.let { res ->
            SectionCard {
                Text(stringResource(R.string.agent_result_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                SelectionContainer { Text(res, style = MaterialTheme.typography.bodyMedium) }
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("agent-result", res))
                }) { Text(stringResource(R.string.radar_copy_full)) }
            }
        }

        SectionCard {
            Text(stringResource(R.string.agent_steps_title, agent.steps.size), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (agent.steps.isEmpty()) {
                Text(stringResource(R.string.agent_steps_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            for (s in agent.steps.takeLast(30)) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("#${s.index} · ${s.action}" + if (!s.ok) " ✗" else " ✓", style = MaterialTheme.typography.labelLarge, color = if (s.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    if (s.thought.isNotBlank()) Text(s.thought.take(200), style = MaterialTheme.typography.bodySmall)
                    if (s.detail.isNotBlank()) Text(s.detail.take(200), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    agent.stepImages[s.index]?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "step ${s.index}",
                            modifier = Modifier.size(168.dp, 104.dp).padding(top = 4.dp),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}
