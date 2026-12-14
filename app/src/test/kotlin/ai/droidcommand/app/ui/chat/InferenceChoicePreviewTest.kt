package ai.droidcommand.app.ui.chat

import ai.droidcommand.llm.routing.InferencePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InferenceChoicePreviewTest {
    @Test
    fun manualChoiceDoesNotPromisePrivateRouting() {
        val preview = inferenceChoicePreview(InferencePolicy.MANUAL)
        assertEquals("Selected model; may be cloud", preview.destinations)
        assertFalse(preview.requestsCloudConfirmation)
    }

    @Test
    fun privateChoicesUseOnlyTheActualPolicyOrder() {
        assertEquals("This phone", inferenceChoicePreview(InferencePolicy.DEVICE_ONLY).destinations)
        assertEquals("Your PC", inferenceChoicePreview(InferencePolicy.PC_ONLY).destinations)
        val fallback = inferenceChoicePreview(InferencePolicy.PC_THEN_DEVICE)
        assertEquals("Your PC → This phone", fallback.destinations)
        assertFalse(fallback.requestsCloudConfirmation)
    }

    @Test
    fun cloudChoiceDisclosesTheCloudDestinationAndConfirmation() {
        val preview = inferenceChoicePreview(InferencePolicy.CLOUD_FALLBACK)
        assertEquals("Your PC → This phone → Cloud provider", preview.destinations)
        assertTrue(preview.requestsCloudConfirmation)
    }
}
