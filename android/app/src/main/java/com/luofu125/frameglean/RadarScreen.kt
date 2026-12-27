package com.luofu125.frameglean

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadarScreen(vm: MainViewModel, onOpenSettings: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { RadarStore(File(ctx.filesDir, "radar")) }
    val prefs = remember { ctx.getSharedPreferences("radar_prefs", Context.MODE_PRIVATE) }

    var srcEnabled by remember {
        mutableStateOf(
            mapOf(
                HorizonRadar.SRC_RSS to prefs.getBoolean("src_rss", true),
                HorizonRadar.SRC_GNEWS to prefs.getBoolean("src_gnews", true),
                HorizonRadar.SRC_HN to prefs.getBoolean("src_hn", true),
                HorizonRadar.SRC_GH to prefs.getBoolean("src_gh", true),
            )
        )
    }
    var rssText by remember { mutableStateOf(prefs.getString("rss_urls", HorizonRadar.DEFAULT_RSS_URLS.joinToString("\n")).orEmpty()) }
    var gnewsQuery by remember { mutableStateOf(prefs.getString("gnews_q", "AI 人工智能").orEmpty()) }
    var showSources by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusErr by remember { mutableStateOf(false) }

    val initialDates = remember { store.listDates() }
    var dates by remember { mutableStateOf(initialDates) }
    var selectedDate by remember { mutableStateOf<String?>(initialDates.firstOrNull()) }
    var content by remember { mutableStateOf(initialDates.firstOrNull()?.let { store.read(it) }.orEmpty()) }

    val aiReady = remember { AppSettings.get(ctx).ai().configured }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.desc_radar),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SectionCard {
            Text(stringResource(R.string.radar_sources), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                val labels = listOf(
                    HorizonRadar.SRC_RSS to "RSS",
                    HorizonRadar.SRC_GNEWS to "Google News",
                    HorizonRadar.SRC_HN to "Hacker News",
                    HorizonRadar.SRC_GH to "GitHub",
                )
                for ((key, label) in labels) {
                    FilterChip(
                        selected = srcEnabled[key] == true,
                        onClick = {
                            val nv = !(srcEnabled[key] == true)
                            srcEnabled = srcEnabled + (key to nv)
                            prefs.edit().putBoolean("src_$key", nv).apply()
                        },
                        label = { Text(label) },
                    )
                }
            }

            TextButton(onClick = { showSources = !showSources }, modifier = Modifier.padding(top = 2.dp)) {
                Text(stringResource(if (showSources) R.string.radar_hide_feeds else R.string.radar_edit_feeds))
            }
            if (showSources) {
                OutlinedTextField(
                    value = rssText,
                    onValueChange = { rssText = it },
                    label = { Text(stringResource(R.string.radar_rss_urls_label)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                OutlinedTextField(
                    value = gnewsQuery,
                    onValueChange = { gnewsQuery = it },
                    label = { Text(stringResource(R.string.radar_gnews_q_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                TextButton(onClick = {
                    prefs.edit().putString("rss_urls", rssText).putString("gnews_q", gnewsQuery).apply()
                    status = ctx.getString(R.string.saved_ok); statusErr = false
                }) { Text(stringResource(R.string.save_settings)) }
            }

            Text(
                stringResource(if (aiReady) R.string.radar_ai_ready else R.string.radar_ai_missing),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (!aiReady) {
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.go_to_ai_settings)) }
            }

            Button(
                enabled = !busy && srcEnabled.values.any { it },
                onClick = {
                    prefs.edit().putString("rss_urls", rssText).putString("gnews_q", gnewsQuery).apply()
                    val rssList = rssText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val enabledSet = srcEnabled.filterValues { it }.keys
                    busy = true; statusErr = false
                    status = ctx.getString(R.string.radar_fetching)
                    scope.launch {
                        try {
                            val fetched = HorizonRadar.fetchSources(enabledSet, rssList, gnewsQuery)
                            if (fetched.items.isEmpty()) {
                                status = ctx.getString(R.string.radar_empty_result) +
                                    fetched.errors.entries.joinToString("\n") { "${it.key}: ${it.value}" }
                                statusErr = true
                            } else {
                                status = ctx.getString(R.string.radar_scoring)
                                val date = HorizonRadar.todayStr()
                                val brief = HorizonRadar.scoreAndBuildBriefing(
                                    date, fetched.items, AppSettings.get(ctx).ai(), fetched.errors,
                                )
                                store.save(date, brief.markdown)
                                dates = store.listDates()
                                selectedDate = date
                                content = brief.markdown
                                status = (if (brief.aiScored) ctx.getString(R.string.radar_done_ai, brief.scoredCount)
                                else ctx.getString(R.string.radar_done_raw, fetched.items.size)) +
                                    if (fetched.errors.isNotEmpty()) "\n" + ctx.getString(R.string.radar_partial_err, fetched.errors.size) else ""
                                statusErr = false
                            }
                        } catch (e: Exception) {
                            status = e.message ?: e.javaClass.simpleName
                            statusErr = true
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text(stringResource(if (busy) R.string.radar_working else R.string.radar_generate)) }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            status?.let {
                Text(
                    it,
                    color = if (statusErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        SectionCard {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.radar_history), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    dates = store.listDates()
                    val d = selectedDate
                    if (d != null) content = store.read(d)
                }) { Text(stringResource(R.string.refresh)) }
            }
            if (dates.isEmpty()) {
                Text(stringResource(R.string.radar_no_briefs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    for (d in dates.take(14)) {
                        FilterChip(
                            selected = selectedDate == d,
                            onClick = {
                                selectedDate = d
                                content = store.read(d)
                            },
                            label = { Text(d) },
                        )
                    }
                }
                Spacer(Modifier.heightIn(min = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        if (content.isNotBlank()) {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("horizon-briefing", content))
                            status = ctx.getString(R.string.copied)
                            statusErr = false
                        }
                    }) { Text(stringResource(R.string.radar_copy_full)) }
                    TextButton(onClick = {
                        if (content.isNotBlank()) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Horizon ${selectedDate.orEmpty()}")
                                putExtra(Intent.EXTRA_TEXT, content)
                            }
                            runCatching { ctx.startActivity(Intent.createChooser(share, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    }) { Text(stringResource(R.string.radar_share)) }
                }
                SelectionContainer {
                    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                        Text(content, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
