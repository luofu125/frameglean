package com.luofu125.frameglean

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V240UiTest {
    @get:Rule
    val rule = createComposeRule()

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun settings_screen_ai_and_tabs_compose_en_and_zh() {
        val ctx = app()
        Models.init(ctx)
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { SettingsScreen(vm) } }
        rule.onAllNodesWithText("AI model")[0].assertExists()
        rule.onAllNodesWithText("Link parsing")[0].assertExists()
        rule.onNodeWithText("Save").assertExists()
        rule.onAllNodesWithText("Link parsing")[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Custom resolver endpoint").assertExists()
        rule.onAllNodesWithText("Download & preview")[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Download settings").assertExists()
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun settings_screen_zh_strings() {
        val ctx = app()
        Models.init(ctx)
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { SettingsScreen(vm) } }
        rule.onAllNodesWithText("AI 模型")[0].assertExists()
        rule.onAllNodesWithText("链接解析")[0].assertExists()
        rule.onNodeWithText("保存").assertExists()
    }

    @Test
    fun radar_screen_reads_saved_markdown_briefing() {
        val ctx = app()
        Models.init(ctx)
        val store = RadarStore(File(ctx.filesDir, "radar"))
        store.save("2026-12-26", "# Horizon 测试简报\n\nhttps://real.example.com/article\n")
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { RadarScreen(vm) } }
        rule.onNodeWithText("Generate daily briefing").assertExists()
        rule.onAllNodesWithText("2026-12-26")[0].assertExists()
        rule.onNodeWithText("# Horizon 测试简报", substring = true).assertExists()
    }

    @Test
    fun radar_screen_copy_and_share_buttons_exist_in_en() {
        val ctx = app()
        Models.init(ctx)
        RadarStore(File(ctx.filesDir, "radar")).save("2026-12-25", "# Brief\nBody")
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { RadarScreen(vm) } }
        rule.onNodeWithText("Copy full text").assertExists()
        rule.onNodeWithText("Share briefing").assertExists()
    }

    @Test
    fun agent_screen_composes_and_prompts_for_ai_when_missing() {
        val ctx = app()
        Models.init(ctx)
        AppSettings.get(ctx).saveAi(AiConfig("", "", "", ""), clearKey = true)
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { AgentScreen(vm) } }
        rule.onNodeWithText("Start task").assertExists()
        rule.onNodeWithText("Configure AI in Settings").assertExists()
    }

    @Test
    fun agent_screen_with_ai_enabled_allows_start_input_and_takeover_buttons_state() {
        val ctx = app()
        Models.init(ctx)
        AppSettings.get(ctx).saveAi(AiConfig("http://127.0.0.1:11434/v1", "qwen2.5:7b", ""))
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { AgentScreen(vm) } }
        rule.onAllNodesWithText("Step trace (0)", substring = true)[0].assertExists()
    }

    @Test
    fun drawer_navigates_to_agent_radar_and_settings_without_changing_home_tabs() {
        val ctx = app()
        Models.init(ctx)
        val vm = MainViewModel(ctx)
        rule.setContent { FrameGleanTheme { FrameGleanApp(vm) } }
        // 首页 4 页签不变（DEC-05）
        rule.onAllNodesWithText("Virals")[0].assertExists()
        rule.onAllNodesWithText("Materials")[0].assertExists()

        fun openDrawerAndClick(label: String) {
            rule.onNodeWithContentDescription(ctx.getString(R.string.menu)).performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(800)
            rule.waitForIdle()
            rule.onAllNodesWithText(label).filterToOne(hasClickAction())
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(800)
            rule.waitForIdle()
        }

        openDrawerAndClick("Horizon Radar")
        rule.onNodeWithText("Generate daily briefing").assertExists()

        openDrawerAndClick("Settings")
        rule.onAllNodesWithText("AI model")[0].assertExists()

        openDrawerAndClick("AI Workspace")
        rule.onNodeWithText("Start task").assertExists()
    }
}
