package ai.droidcommand.app.ui.share

import ai.droidcommand.app.ui.chat.VictorRootActivity
import ai.droidcommand.app.ui.chat.diagnosticHandoff
import ai.droidcommand.app.ui.theme.DroidCommandTheme
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp

/** Preview-only Android share target. No chat, model, agent, clipboard or persistence. */
class SharedTextPreviewActivity : ComponentActivity() {
    private val imageOffer = mutableStateOf<SharedImageOffer?>(null)
    private val image = mutableStateOf<Bitmap?>(null)
    private val imageStatus = mutableStateOf<String?>(null)
    private var imageJob: SharedImageLoader.Job? = null
    private val isImageOffer = mutableStateOf(false)
    private val review = mutableStateOf(SharedTextReview(null))

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readOffer(intent)
        setIntent(Intent())
        setContent {
            DroidCommandTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.safeDrawingPadding().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            if (isImageOffer.value) "Shared image preview" else "Shared text preview",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            if (isImageOffer.value) {
                                "Reveal only the image you meant to share. Nothing is saved or sent to a model."
                            } else {
                                "Reveal only text you meant to share. Nothing is saved or sent to a model."
                            },
                        )
                        Button(onClick = {
                            clearOffer()
                            finish()
                        }) { Text("Close") }
                        if (isImageOffer.value) {
                            imagePreview()
                            return@Column
                        }
                        val current = review.value
                        val offered = current.visibleText
                        if (!current.hasText) {
                            Text("No supported text. Share a short plain-text selection to try again.")
                        } else if (offered == null) {
                            Button(onClick = {
                                if (review.value === current) review.value = current.reveal()
                            }) { Text("Reveal text on this phone") }
                        } else {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                Text(offered, style = MaterialTheme.typography.bodyLarge)
                                val normalized = diagnosticHandoff(offered)
                                if (normalized != null) {
                                    Text("Unverified report. Continue to review five readings on this phone. No model runs until you choose one and confirm.")
                                    Button(onClick = {
                                        if (review.value === current && hasWindowFocus()) {
                                            startActivity(
                                                Intent(this@SharedTextPreviewActivity, VictorRootActivity::class.java)
                                                    .putExtra(Intent.EXTRA_TEXT, normalized),
                                            )
                                            clearOffer()
                                            finish()
                                        }
                                    }) { Text("Continue to local review") }
                                }
                                val actions = SharedTextAction.entries.joinToString { it.label }
                                Text("Not available in this preview: $actions. No model is connected.")
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun imagePreview() {
        val offer = imageOffer.value
        val bitmap = image.value
        val status = imageStatus.value
        when {
            bitmap != null -> Image(bitmap.asImageBitmap(), contentDescription = "Image you shared")
            status != null -> Text(status)
            offer != null -> Button(onClick = { revealImage(offer) }) { Text("Reveal image on this phone") }
            else -> Text("No supported image. Share one PNG or JPEG with temporary read access.")
        }
    }

    private fun readOffer(intent: Intent) {
        isImageOffer.value = SharedImagePolicy.allowsMime(intent.type)
        if (isImageOffer.value) {
            imageOffer.value = readSharedImageOffer(intent)
        } else {
            review.value = SharedTextReview(readSharedPlainText(intent))
        }
    }

    private fun revealImage(offer: SharedImageOffer) {
        if (imageOffer.value !== offer || imageJob != null || !hasWindowFocus()) return
        imageOffer.value = null
        imageStatus.value = "Reading the shared image on this phone…"
        imageJob =
            SharedImageLoader.start(this, offer) { result ->
                imageJob = null
                image.value = result
                imageStatus.value = if (result == null) "This image couldn't be previewed." else null
            }
        if (imageJob == null) imageStatus.value = "The image reader is busy. Close and share it again."
    }

    private fun clearOffer() {
        imageJob?.cancel()
        imageJob = null
        imageOffer.value = null
        image.value = null
        imageStatus.value = null
        review.value = SharedTextReview(null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        clearOffer()
        readOffer(intent)
        setIntent(Intent())
    }

    override fun onStop() {
        clearOffer()
        super.onStop()
    }
}
