package ai.droidcommand.app.supervised

import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.screen.supervised.FileRecordingStore
import ai.droidcommand.screen.supervised.FileSupervisedStepLog
import ai.droidcommand.screen.supervised.FirstAvailablePhoneScreenAccess
import ai.droidcommand.screen.supervised.PhoneScreenAccess
import ai.droidcommand.screen.supervised.PhoneStepExecutor
import ai.droidcommand.screen.supervised.RecordingStore
import ai.droidcommand.screen.supervised.SupervisedStepLog
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.shizuku.PrivilegedShell
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SupervisedRuntime @Inject constructor(
    @ApplicationContext context: Context,
    shell: PrivilegedShell,
    val capabilities: AssistantCapabilitySettingsStore,
    val auditLog: JsonFileAuditLog,
    val ask: SupervisedAsk,
) {
    /**
     * The accessibility service comes first: it is the lower-privilege path and needs no Shizuku or ADB.
     * Both backends sit behind the same per-step approval in SupervisedRun.
     */
    val access: PhoneScreenAccess = FirstAvailablePhoneScreenAccess(
        listOf(
            AccessibilityPhoneScreenAccess(context),
            ShizukuPhoneScreenAccess(context, shell),
        ),
    )

    val executor = PhoneStepExecutor(access)

    val stepLog: SupervisedStepLog = FileSupervisedStepLog(
        context.filesDir.toPath().resolve("supervised").resolve("steps.tsv"),
    )

    val recordings: RecordingStore = FileRecordingStore(
        context.filesDir.toPath().resolve("supervised").resolve("recordings"),
    )

    fun enabled(): Boolean = capabilities.load().supervisedPhoneControlEnabled

    /** Trusted autonomy needs supervised phone control on as well; both are default-off. */
    fun trustedAutonomyEnabled(): Boolean {
        val settings = capabilities.load()
        return settings.supervisedPhoneControlEnabled && settings.trustedAutonomyEnabled
    }

    fun recordAndReplayEnabled(): Boolean =
        capabilities.load().supervisedPhoneControlEnabled &&
            capabilities.load().recordAndReplayEnabled
}
