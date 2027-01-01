package ai.droidcommand.app

import ai.droidcommand.app.ui.chat.AssistantPanelActivity
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantPanelTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun opensWithoutCallerTextAndCloses() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(Intent.ACTION_ASSIST)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_TEXT, "ignored caller payload")
        assertEquals(AssistantPanelActivity::class.java.name, intent.resolveActivity(context.packageManager)?.className)
        intent.setClass(context, AssistantPanelActivity::class.java)
        ActivityScenario.launch<AssistantPanelActivity>(intent).use { scenario ->
            compose.onNodeWithText("Victor Assistant").assertExists()
            compose.onNodeWithText("ignored caller payload", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Stop mic").assertDoesNotExist()
            compose.onNodeWithText("Listening for wake word", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Memory Vault").performClick()
            compose.onNodeWithText("Lessons learned").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("victor-note").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("ignored caller payload", substring = true).assertDoesNotExist()
            compose.onNodeWithTag("victor-note").performTextReplacement("Unsaved lesson")
            compose.onNodeWithText("All notes").performScrollTo().performClick()
            compose.onNodeWithText("Back to assistant").performScrollTo().performClick()
            compose.onNodeWithText("Unsaved lesson", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Music").performScrollTo().performClick()
            compose.onNodeWithText("Pause").assertExists()
            compose.onNodeWithText("Next").assertExists()
            compose.onNodeWithText("Hide controls").performClick()
            compose.onNodeWithText("Close").performClick()
            compose.waitUntil(10_000) { scenario.state == Lifecycle.State.DESTROYED }
        }
    }
}
