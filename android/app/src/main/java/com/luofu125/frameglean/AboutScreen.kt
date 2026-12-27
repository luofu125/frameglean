package com.luofu125.frameglean

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

@Composable
fun AboutScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isZh = LocalConfiguration.current.locales[0].language.startsWith("zh")
    var checking by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var newerRel by remember { mutableStateOf<ApkRelease?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var dlProgress by remember { mutableStateOf(0f) }
    var readyFile by remember { mutableStateOf<java.io.File?>(null) }

    val disclaimer = remember(isZh) {
        runCatching {
            ctx.assets.open(if (isZh) "disclaimer_zh.txt" else "disclaimer_en.txt").bufferedReader().use { it.readText() }
        }.getOrDefault("")
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionCard {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text("v" + BuildConfig.VERSION_NAME) })
                AssistChip(onClick = {}, label = { Text("GPL-3.0") })
            }
            Text(
                stringResource(R.string.about_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    checking = true
                    msg = null
                    newerRel = null
                    scope.launch {
                        val r = runCatching { withContext(Dispatchers.IO) { Updates.findAndroidRelease() } }
                        checking = false
                        r.onSuccess { rel ->
                            if (rel == null) {
                                msg = ctx.getString(R.string.no_apk_release_found)
                            } else if (Updates.isNewer(rel.version, BuildConfig.VERSION_NAME)) {
                                newerRel = rel
                                msg = ctx.getString(R.string.update_found, rel.tag)
                            } else {
                                msg = ctx.getString(R.string.up_to_date, BuildConfig.VERSION_NAME)
                            }
                        }.onFailure { e ->
                            msg = ctx.getString(R.string.update_failed, e.message ?: "")
                        }
                    }
                },
                enabled = !checking && !downloading,
            ) {
                Text(stringResource(if (checking) R.string.checking else R.string.check_update))
            }

            fun startDownload(rel: ApkRelease) {
                downloading = true
                dlProgress = 0f
                msg = null
                scope.launch {
                    try {
                        val f = withContext(Dispatchers.IO) {
                            Updates.downloadAndVerify(rel, java.io.File(ctx.cacheDir, "updates")) { p ->
                                onMain { dlProgress = p }
                            }
                        }
                        readyFile = f
                        downloading = false
                        val launched = Updates.installApk(ctx, f)
                        msg = ctx.getString(if (launched) R.string.install_prompt_shown else R.string.allow_install_permission)
                    } catch (e: Exception) {
                        downloading = false
                        msg = ctx.getString(R.string.download_failed) + ": " + (e.message ?: "")
                    }
                }
            }

            newerRel?.let { rel ->
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startDownload(rel) }, enabled = !downloading) {
                        Text(stringResource(R.string.download_and_install))
                    }
                    TextButton(onClick = {
                        Saver.openUrl(ctx, rel.pageUrl.ifBlank { "https://github.com/luofu125/frameglean/releases" })
                    }) { Text(stringResource(R.string.open_release)) }
                }
            }
            readyFile?.let { f ->
                if (!downloading) {
                    TextButton(onClick = {
                        val launched = runCatching { Updates.installApk(ctx, f) }.getOrDefault(false)
                        msg = ctx.getString(if (launched) R.string.install_prompt_shown else R.string.allow_install_permission)
                    }) { Text(stringResource(R.string.reinstall_apk)) }
                }
            }
            if (downloading) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.downloading, (dlProgress * 100).toInt()), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { dlProgress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            msg?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        SectionCard {
            Text(
                stringResource(R.string.language_label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.language_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = isZh,
                    onClick = { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("zh-CN")) },
                    label = { Text("中文") },
                )
                FilterChip(
                    selected = !isZh,
                    onClick = { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) },
                    label = { Text("English") },
                )
            }
        }

        SectionCard {
            Text(
                stringResource(R.string.more),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(onClick = { Saver.openUrl(ctx, "https://github.com/luofu125/frameglean") }) {
                Text("github.com/luofu125/frameglean")
            }
            TextButton(onClick = { Saver.openUrl(ctx, "https://ffmpeg.org/") }) {
                Text("ffmpeg / ffprobe (ffmpeg-kit)")
            }
            TextButton(onClick = { Saver.openUrl(ctx, "https://github.com/ggml-org/whisper.cpp") }) {
                Text("whisper.cpp")
            }
            Text(
                stringResource(R.string.src_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.gpl_line),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard {
            Text(
                stringResource(R.string.disclaimer),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            for (line in disclaimer.lines()) {
                when {
                    line.startsWith("## ") -> Text(
                        line.removePrefix("## "),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    line.isNotBlank() -> Text(line, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
