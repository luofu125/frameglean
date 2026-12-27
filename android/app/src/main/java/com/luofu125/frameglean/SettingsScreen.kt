package com.luofu125.frameglean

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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SETTINGS_TABS = listOf(R.string.settings_ai_tab, R.string.settings_parse_tab, R.string.settings_dl_tab, R.string.settings_about_tab)

@Composable
fun SettingsScreen(vm: MainViewModel, onOpenAbout: () -> Unit = {}) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
            for ((i, r) in SETTINGS_TABS.withIndex()) {
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(r)) })
            }
        }
        when (tab) {
            0 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { AiSettingsSection() }
            1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { ParseSettingsSection() }
            2 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                DownloadSettingsSection()
            }
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionCard {
                    Text(stringResource(R.string.app_name) + " v" + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.about_tagline),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenAbout) { Text(stringResource(R.string.tool_about_open)) }
                }
            }
        }
    }
}

private fun aiErrorText(ctx: android.content.Context, e: Throwable): String {
    if (e is AiException && e.hintRes != 0) {
        return (e.message.orEmpty() + "\n" + ctx.getString(e.hintRes)).trim()
    }
    return e.message ?: e.javaClass.simpleName
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsSection(onSaved: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AppSettings.get(ctx) }
    var saved by remember { mutableStateOf(store.ai()) }
    var baseUrl by remember { mutableStateOf(saved.baseUrl) }
    var model by remember { mutableStateOf(saved.model) }
    var preset by remember { mutableStateOf(saved.preset.ifBlank { AiClient.detectPreset(saved.baseUrl) }) }
    var keyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var clearKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var isErr by remember { mutableStateOf(false) }

    val activePreset = AiClient.PRESETS.firstOrNull { it.id == preset }

    SectionCard {
        Text(stringResource(R.string.settings_ai_tab), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.ai_preset_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (p in AiClient.PRESETS) {
                FilterChip(
                    selected = preset == p.id,
                    onClick = {
                        preset = p.id; baseUrl = p.baseUrl; model = p.model; isErr = false
                        msg = null
                    },
                    label = { Text(p.label) },
                )
            }
        }
        if (activePreset != null) {
            Text(
                stringResource(activePreset.hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it; preset = "" },
            label = { Text("Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text(stringResource(R.string.model)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        OutlinedTextField(
            value = keyInput,
            onValueChange = { keyInput = it; clearKey = false },
            label = { Text(stringResource(R.string.ai_api_key_label) + "（" + stringResource(R.string.ai_key_keep_hint) + "）") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                when {
                    clearKey -> stringResource(R.string.ai_key_none)
                    keyInput.isNotBlank() -> "待保存新 Key"
                    saved.apiKey.isNotBlank() -> stringResource(R.string.ai_key_saved) + saved.keyHint
                    else -> stringResource(R.string.ai_key_none)
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showKey = !showKey }) {
                Text(stringResource(if (showKey) R.string.ai_hide_key else R.string.ai_show_key))
            }
            if (saved.apiKey.isNotBlank() || keyInput.isNotBlank()) {
                TextButton(onClick = {
                    keyInput = ""; clearKey = true
                    store.saveAi(store.ai(), typedKey = null, clearKey = true)
                    saved = store.ai()
                    msg = ctx.getString(R.string.saved_ok)
                    isErr = false
                }) { Text(stringResource(R.string.ai_key_clear)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            Button(onClick = {
                store.saveAi(AiConfig(baseUrl, model, saved.apiKey, preset), typedKey = keyInput, clearKey = clearKey)
                saved = store.ai()
                keyInput = ""; clearKey = false
                isErr = false
                msg = ctx.getString(R.string.saved_ok)
                onSaved()
            }) { Text(stringResource(R.string.save_settings)) }

            Button(
                enabled = !busy,
                onClick = {
                    val eff = AiConfig(
                        baseUrl = baseUrl, model = model, preset = preset,
                        apiKey = when {
                            clearKey -> ""
                            keyInput.isNotBlank() -> cleanAiKey(keyInput)
                            else -> saved.apiKey
                        },
                    )
                    busy = true; msg = null; isErr = false
                    scope.launch {
                        try {
                            val r = AiClient.testConnection(eff)
                            msg = ctx.getString(R.string.conn_ok) + " · " + ctx.getString(R.string.conn_reply, r.text.take(80))
                            isErr = false
                        } catch (e: Exception) {
                            msg = aiErrorText(ctx, e)
                            isErr = true
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(if (busy) R.string.testing else R.string.test_connection)) }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        msg?.let {
            Text(
                it,
                color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
fun ParseSettingsSection() {
    val ctx = LocalContext.current
    val store = remember { AppSettings.get(ctx) }
    var ep by remember { mutableStateOf(store.customEndpoint()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var isErr by remember { mutableStateOf(false) }

    SectionCard {
        Text(stringResource(R.string.settings_parse_tab), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.custom_endpoint_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        OutlinedTextField(
            value = ep,
            onValueChange = { ep = it },
            label = { Text(stringResource(R.string.custom_endpoint_label)) },
            singleLine = true,
            placeholder = { Text("https://your-resolver.example/parse") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = {
            val t = ep.trim()
            if (t.isNotEmpty() && !t.startsWith("http://", true) && !t.startsWith("https://", true)) {
                msg = ctx.getString(R.string.custom_endpoint_invalid); isErr = true
                return@Button
            }
            store.saveCustomEndpoint(t)
            LinkResolver.clearCache()
            isErr = false
            msg = ctx.getString(R.string.saved_ok)
        }, modifier = Modifier.padding(top = 10.dp)) {
            Text(stringResource(R.string.save_settings))
        }
        msg?.let {
            Text(it, color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadSettingsSection(onSaved: (DownloadSettings, String) -> Unit = { _, _ -> }) {
    val ctx = LocalContext.current
    val store = remember { AppSettings.get(ctx) }
    val initialDl = remember { store.download() }
    var maxT by remember { mutableStateOf(initialDl.maxThreads.toFloat()) }
    var startT by remember { mutableStateOf(initialDl.startThreads.toFloat()) }
    var chunkKB by remember { mutableStateOf(initialDl.chunkKB) }
    var autoExpand by remember { mutableStateOf(initialDl.autoExpand) }
    var channel by remember { mutableStateOf(store.previewChannel()) }
    var msg by remember { mutableStateOf<String?>(null) }

    val chunkOptions = listOf(0, 256, 512, 1024, 2048, 4096, 8192)
    val channels = listOf(
        PreviewChannels.AUTO to R.string.preview_auto,
        PreviewChannels.DUAL to R.string.preview_dual,
        PreviewChannels.PROXY to R.string.preview_proxy,
    )

    SectionCard {
        Text(stringResource(R.string.dl_settings_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

        Text(stringResource(R.string.dl_max_threads) + ": " + maxT.roundToInt(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
        Slider(
            value = maxT,
            onValueChange = {
                maxT = it
                if (startT > it) startT = it
            },
            valueRange = 1f..32f,
            steps = 30,
        )

        Text(stringResource(R.string.dl_start_threads) + ": " + minOf(startT.roundToInt(), maxT.roundToInt()), style = MaterialTheme.typography.labelLarge)
        Slider(
            value = minOf(startT, maxT),
            onValueChange = { startT = it },
            valueRange = 1f..32f,
            steps = 30,
        )

        Text(stringResource(R.string.dl_chunk_size), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (c in chunkOptions) {
                FilterChip(
                    selected = chunkKB == c,
                    onClick = { chunkKB = c },
                    label = { Text(if (c == 0) stringResource(R.string.dl_chunk_auto) else if (c >= 1024) "${c / 1024} MB" else "$c KB") },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(stringResource(R.string.dl_auto_expand), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(checked = autoExpand, onCheckedChange = { autoExpand = it })
        }

        Text(stringResource(R.string.preview_mode_label), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((value, labelRes) in channels) {
                FilterChip(selected = channel == value, onClick = { channel = value }, label = { Text(stringResource(labelRes)) })
            }
        }

        Text(
            stringResource(R.string.dl_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = {
                val d = normDownloadSettings(maxT.roundToInt(), minOf(startT.roundToInt(), maxT.roundToInt()), chunkKB, autoExpand)
                store.saveDownload(d)
                store.savePreviewChannel(channel)
                maxT = d.maxThreads.toFloat(); startT = d.startThreads.toFloat()
                msg = ctx.getString(R.string.saved_ok)
                onSaved(d, PreviewChannels.norm(channel))
            }) { Text(stringResource(R.string.save_settings)) }
            TextButton(onClick = {
                val def = DownloadSettings()
                maxT = def.maxThreads.toFloat(); startT = def.startThreads.toFloat(); chunkKB = 0; autoExpand = true; channel = PreviewChannels.AUTO
            }) { Text(stringResource(R.string.reset_default)) }
        }
        msg?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
