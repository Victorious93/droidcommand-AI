package ai.droidcommand.app.ui.phonesecurity

import ai.droidcommand.app.phonesecurity.SharedFileReader
import ai.droidcommand.app.phonesecurity.SharedForCheck
import ai.droidcommand.app.phonesecurity.VirusTotalClient
import ai.droidcommand.app.phonesecurity.VirusTotalKey
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.security.CheckResult
import ai.droidcommand.security.CheckThis
import ai.droidcommand.security.PhoneSecurityFinding
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class VtStep { NO_KEY, LOOKING, DONE, NOT_SEEN, SENDING, WAITING }

data class CheckThisUi(
    val subject: String? = null,
    val isLink: Boolean = false,
    val reading: Boolean = true,
    val problem: String? = null,
    val local: List<PhoneSecurityFinding> = emptyList(),
    val vtStep: VtStep = VtStep.NO_KEY,
    val vt: PhoneSecurityFinding? = null,
    val sentNote: String? = null,
)

/**
 * The share-menu "Check this" screen. On-phone checks run at once. With a saved VirusTotal key it then looks up the
 * file's SHA-256 or the link; a whole file is sent only from [uploadOrScan], which the screen calls on the owner's tap.
 * Nothing is saved: the file stays in memory while the screen is open.
 */
@HiltViewModel
class CheckThisViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: EncryptedSecretsVault,
) : ViewModel() {
    private val mutable = MutableStateFlow(CheckThisUi())
    val state: StateFlow<CheckThisUi> = mutable.asStateFlow()
    private var started = false
    private var link: String? = null
    private var bytes: ByteArray? = null
    private var extension: String = ""
    private var sha: String? = null

    fun start(intent: Intent) {
        if (started) return
        started = true
        val shared = SharedForCheck.from(intent)
        viewModelScope.launch(Dispatchers.IO) {
            when (shared) {
                is SharedForCheck.Link -> {
                    link = shared.link
                    mutable.update { it.copy(subject = shared.link, isLink = true, reading = false, local = CheckThis.linkFindings(shared.link)) }
                    lookUp()
                }
                is SharedForCheck.File -> readFile(shared)
                SharedForCheck.Nothing -> mutable.update {
                    it.copy(reading = false, problem = "Nothing to check. Share one link, app, PDF or picture to Check this.")
                }
            }
        }
    }

    private fun readFile(file: SharedForCheck.File) {
        when (val r = SharedFileReader.read(context, file)) {
            SharedFileReader.Result.TooLarge -> mutable.update { it.copy(reading = false, problem = "Files over 32 MB can't be checked here.") }
            SharedFileReader.Result.Unreadable -> mutable.update { it.copy(reading = false, problem = "This file couldn't be read. Share it again from the app it's in.") }
            is SharedFileReader.Result.Read -> {
                bytes = r.bytes
                extension = r.name?.substringAfterLast('.', "").orEmpty()
                sha = CheckThis.sha256(r.bytes)
                val size = "%.1f MB".format(r.bytes.size / 1_048_576.0)
                mutable.update {
                    it.copy(subject = "${r.name ?: "Shared file"}, $size", reading = false, local = CheckThis.fileFindings(r.name, file.mime, r.bytes))
                }
                lookUp()
            }
        }
    }

    private fun client(): VirusTotalClient? = VirusTotalKey.read(vault)?.let { VirusTotalClient(it) }

    private fun lookUp() {
        val vt = client() ?: return mutable.update { it.copy(vtStep = VtStep.NO_KEY) }
        mutable.update { it.copy(vtStep = VtStep.LOOKING) }
        val currentLink = link
        val reply = if (currentLink != null) vt.lookupLink(currentLink) else vt.lookupFile(sha.orEmpty())
        val verdict = CheckThis.readReport(reply.status, reply.body)
        val note = if (currentLink != null) "This link was sent to VirusTotal." else "Only this file's fingerprint was sent to VirusTotal."
        mutable.update {
            it.copy(vt = verdict.finding, sentNote = note, vtStep = if (reply.status == 404) VtStep.NOT_SEEN else VtStep.DONE)
        }
    }

    /** The owner's tap: upload the whole file, or ask VirusTotal to scan the link, then wait for the result. */
    fun uploadOrScan() {
        if (mutable.value.vtStep != VtStep.NOT_SEEN) return
        val vt = client() ?: return
        mutable.update { it.copy(vtStep = VtStep.SENDING) }
        viewModelScope.launch(Dispatchers.IO) {
            val currentLink = link
            val file = bytes
            val reply = when {
                currentLink != null -> vt.scanLink(currentLink)
                file != null -> vt.uploadFile(extension, file)
                else -> return@launch
            }
            val id = CheckThis.readAnalysisId(reply.status, reply.body)
            if (id == null) {
                mutable.update { it.copy(vtStep = VtStep.DONE, vt = CheckThis.problem(reply.status)) }
                return@launch
            }
            mutable.update {
                it.copy(vtStep = VtStep.WAITING, sentNote = if (currentLink != null) "VirusTotal was asked to scan this link." else "The whole file was sent to VirusTotal.")
            }
            repeat(POLLS) {
                delay(POLL_MS)
                val a = vt.analysis(id)
                val verdict = CheckThis.readAnalysis(a.status, a.body)
                if (verdict != null) {
                    mutable.update { it.copy(vtStep = VtStep.DONE, vt = verdict.finding) }
                    return@launch
                }
            }
            mutable.update {
                it.copy(vtStep = VtStep.DONE, vt = PhoneSecurityFinding("vt", "VirusTotal", CheckResult.UNKNOWN, "VirusTotal is still scanning. Share it to Check this again in a few minutes."))
            }
        }
    }

    override fun onCleared() {
        bytes = null
        super.onCleared()
    }

    private companion object {
        const val POLLS = 8
        const val POLL_MS = 15_000L
    }
}
