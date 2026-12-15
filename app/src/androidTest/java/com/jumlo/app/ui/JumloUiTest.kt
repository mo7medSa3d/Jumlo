package com.jumlo.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.jumlo.app.MainActivity
import com.jumlo.app.R
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real activity/back-stack coverage. These tests require an Android target. */
class JumloUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun dismissFirstRunGuide() {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("home.screen").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        if (compose.onAllNodesWithTag("onboarding.dismiss").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("onboarding.dismiss").performClick()
        }
    }

    @Test fun homeQuickActionOpensWorkspaceAndBackReturnsHome() {
        val tile = compose.onNodeWithTag("home.action.compress").performScrollTo()
        val invoked = runCatching {
            tile.performSemanticsAction(SemanticsActions.OnClick) { action -> action?.invoke() ?: false }
        }.isSuccess
        if (!invoked) tile.performClick()
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithTag("route.workspace").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithTag("route.workspace").assertIsDisplayed()
        compose.onNodeWithTag("navigation.bar").assertDoesNotExist()
        pressBack()
        compose.waitUntil(10_000) {
            runCatching { compose.onNodeWithTag("home.screen").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithTag("home.screen").assertIsDisplayed()
        compose.onNodeWithTag("nav.HOME").assertIsSelected()
    }

    @Test fun homeToolSearchSurvivesTabSwitchAndActivityRecreation() {
        compose.onNodeWithTag("home.screen").assertIsDisplayed()
        toolsSearch().performTextReplacement("pdf")
        compose.onNodeWithTag("nav.FILES").performClick()
        compose.onNodeWithTag("files.screen").assertIsDisplayed()
        compose.onNodeWithTag("nav.HOME").performClick()
        toolsSearch().assertTextEquals("pdf")
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithTag("home.screen").assertIsDisplayed()
        toolsSearch().assertTextEquals("pdf")
    }

    @Test fun settingsTabAndStorageBackReturnToSettings() {
        compose.onNodeWithTag("nav.SETTINGS").performClick()
        compose.onNodeWithTag("settings.screen").assertIsDisplayed()
        compose.onNodeWithTag("settings.screen").performScrollToNode(hasTestTag("settings.about"))
        compose.onNodeWithTag("settings.storage").performScrollTo().performClick()
        // Navigation animations settle asynchronously; wait for the destination to be laid out.
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithTag("storage.screen").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithTag("storage.screen").assertIsDisplayed()
        pressBack()
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithTag("settings.screen").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithTag("settings.screen").assertIsDisplayed()
        compose.onNodeWithTag("nav.SETTINGS").assertIsSelected()
    }

    @Test fun imageToolWithoutInputsShowsImportAndKeepsExecuteDisabled() {
        compose.onNodeWithTag("nav.HOME").performClick()
        compose.onNodeWithTag("home.screen").assertIsDisplayed()
        compose.onNodeWithTag("nav.TOOLS").performClick()
        compose.onNodeWithTag("tools.grid").performScrollToNode(hasTestTag("tool.img_02"))
        compose.onNodeWithTag("tool.img_02").performClick()
        compose.onNodeWithTag("route.workspace").assertIsDisplayed()
        val resizeAction = compose.activity.getString(R.string.workspace_action_resize_images)
        // The execute action now lives in a fixed footer outside the scrollable workspace list.
        compose.onNodeWithText(resizeAction).assertIsDisplayed().assertIsNotEnabled()
        val importPrompt = compose.activity.getString(R.string.ui_choose_images)
        // The lazy empty state follows presets and import actions on compact screens.
        workspaceList().performScrollToNode(hasText(importPrompt))
        compose.onNodeWithText(importPrompt).assertIsDisplayed()
        // Smart defaults must not mark an untouched workspace dirty or block Back.
        compose.waitForIdle()
        val appVm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        check(!appVm.hasUnsavedWorkspace.value) { "Fresh Resize workspace is unexpectedly dirty" }
        // Back is delivered asynchronously and NavHost animates the destination.
        // Assert the actual screen becomes VISIBLE, not merely composed, before
        // checking the selected tab (important on API 26 and API 35 devices).
        // On slower API 26 emulators a back press can be dropped entirely, so
        // retry it until either Tools or the unsaved-changes guard appears.
        val unsavedTitle = compose.activity.getString(R.string.ui_unsaved_title)
        var backDelivered = false
        repeat(3) {
            if (backDelivered) return@repeat
            pressBack()
            try {
                compose.waitUntil(10_000) {
                    runCatching { compose.onNodeWithTag("tools.screen").assertIsDisplayed() }.isSuccess ||
                        compose.onAllNodesWithText(unsavedTitle).fetchSemanticsNodes().isNotEmpty()
                }
                backDelivered = true
            } catch (timeout: ComposeTimeoutException) {
                // Swallowed on purpose: the loop retries the back press.
            }
        }
        check(backDelivered) { "Back never reached Tools or the unsaved-changes dialog" }
        if (compose.onAllNodesWithText(unsavedTitle).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText(compose.activity.getString(R.string.ui_discard_leave)).performClick()
            compose.waitUntil(30_000) {
                runCatching { compose.onNodeWithTag("tools.screen").assertIsDisplayed() }.isSuccess
            }
        }
        compose.onNodeWithTag("tools.screen").assertIsDisplayed()
        compose.onNodeWithTag("nav.TOOLS").assertIsSelected()
    }

    @Test fun warmWorkspaceDeepLinkReachesTheRegisteredDestination() {
        compose.onNodeWithTag("nav.FILES").performClick()
        compose.onNodeWithTag("files.screen").assertIsDisplayed()
        val activity = compose.activity
        val launchIntent = Intent(activity.intent)
        try {
            repeat(2) {
                compose.runOnUiThread {
                    // A controlled empty draft isolates navigation from dirty-file dialogs/network work.
                    check(ViewModelProvider(activity)[AppViewModel::class.java].chooseTool("pdf_02"))
                    InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                        activity,
                        Intent(Intent.ACTION_VIEW, Uri.parse("jumlo://workspace"))
                            .setClass(activity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("route.workspace").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("route.workspace").assertIsDisplayed()

                // The warm link must preserve the calling Files tab as the real Back destination.
                compose.onNodeWithContentDescription(activity.getString(R.string.scan_back))
                    .assertIsDisplayed().performClick()
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithTag("files.screen").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("files.screen").assertIsDisplayed()
                compose.onNodeWithTag("nav.FILES").assertIsSelected()
                compose.onNodeWithTag("route.workspace").assertDoesNotExist()

                // Closing the linked tool must not leave a stale workspace in the Tools stack.
                compose.onNodeWithTag("nav.TOOLS").performClick()
                compose.onNodeWithTag("tools.screen").assertIsDisplayed()
                compose.onNodeWithTag("route.workspace").assertDoesNotExist()
                compose.onNodeWithTag("nav.FILES").performClick()
                compose.onNodeWithTag("files.screen").assertIsDisplayed()
            }
        } finally {
            // ActivityScenario 1.6.1 matches lifecycle events to the launch intent.
            // Restore it only after testing the real onNewIntent delivery and route.
            compose.runOnUiThread { activity.intent = launchIntent }
        }
    }

    private fun workspaceList() = compose.onNode(hasScrollToIndexAction() and
        hasAnyAncestor(hasTestTag("route.workspace")) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private fun homeList() = compose.onNode(hasScrollToIndexAction() and
        hasAnyAncestor(hasTestTag("home.screen")) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private fun toolsSearch() = compose.onNode(hasSetTextAction() and
        hasContentDescription(compose.activity.getString(R.string.neon_tools_search)))

    private fun SemanticsNodeInteraction.assertTextEquals(value: String): SemanticsNodeInteraction =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)))
}
