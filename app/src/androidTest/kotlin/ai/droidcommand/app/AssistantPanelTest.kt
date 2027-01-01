package ai.droidcommand.app

import ai.droidcommand.app.ui.chat.AssistantPanelActivity
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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

    private fun tap(label: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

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
            tap("Apprentice Mode")
            tap("Try a pull request example")
            compose.onNodeWithText("ignored caller payload", substring = true).assertDoesNotExist()
            tap("Review lesson")
            compose.onNodeWithText("2. Check the results against the latest commit.").assertExists()
            tap("Reject and discard")
            compose.onNodeWithText("Saved lessons · 0/12").assertExists()
            tap("Try a pull request example")
            tap("Review lesson")
            tap("Save reviewed lesson")
            tap("Review a pull request")
            tap("Correct lesson")
            compose.onNodeWithTag("lesson-stop").performScrollTo().performTextReplacement("Stop when CI is missing.")
            tap("Review lesson")
            compose.onNodeWithText("Stop when CI is missing.").assertExists()
            tap("Save correction")
            tap("Review a pull request")
            compose.onNodeWithText("Revision 2 · Practice only").assertExists()
            tap("Remove lesson")
            tap("Keep lesson")
            tap("Remove lesson")
            tap("Delete lesson")
            tap("Back to assistant")
            tap("Apprentice Mode")
            tap("Teach a task")
            tap("Stop and discard")
            compose.onNodeWithText("Saved lessons · 0/12").assertExists()
            tap("Back to assistant")
            compose.onNodeWithText("Music").performScrollTo().performClick()
            compose.onNodeWithText("Pause").assertExists()
            compose.onNodeWithText("Next").assertExists()
            compose.onNodeWithText("Hide controls").performClick()
            compose.onNodeWithText("Close").performClick()
            compose.waitUntil(10_000) { scenario.state == Lifecycle.State.DESTROYED }
        }
    }
}
