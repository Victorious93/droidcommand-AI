package ai.droidcommand.app.ui.share

import ai.droidcommand.app.ui.theme.DroidCommandTheme
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Preview-only Android share target. No chat, model, agent, provider, clipboard or persistence. */
class SharedTextPreviewActivity : ComponentActivity() {
    private val text = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) text.value = readSharedPlainText(intent)
        setIntent(Intent())
        setContent {
            DroidCommandTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.safeDrawingPadding().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Shared text preview", style = MaterialTheme.typography.headlineSmall)
                        Text("Preview only on this phone. Nothing is saved or sent to a model.")
                        Button(onClick = {
                            text.value = null
                            finish()
                        }) { Text("Close") }
                        val offered = text.value
                        if (offered == null) {
                            Text("No supported text. Share a short plain-text selection to try again.")
                        } else {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                Text(offered, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        text.value = readSharedPlainText(intent)
        setIntent(Intent())
    }

    override fun onStop() {
        text.value = null
        super.onStop()
    }
}
