package ai.droidcommand.app.quickcommands

import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.quickcommands.FileQuickSkipStore
import ai.droidcommand.quickcommands.InMemoryQuickCommandReceiptStore
import ai.droidcommand.quickcommands.QuickCommandAudit
import ai.droidcommand.quickcommands.QuickCommandEngine
import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.JsonFileAuditLog
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QuickCommandRuntime @Inject constructor(
    @ApplicationContext context: Context,
    private val capabilities: AssistantCapabilitySettingsStore,
    auditLog: JsonFileAuditLog,
    ask: QuickCommandLocalAskImpl,
    runner: AndroidQuickActionRunner,
) {
    val skipStore = FileQuickSkipStore(context.filesDir.toPath().resolve("quick-offline-command-skips.txt"))
    val receipts = InMemoryQuickCommandReceiptStore()
    val engine = QuickCommandEngine(
        skipStore = skipStore,
        receipts = receipts,
        audit = QuickCommandAudit { kind, subject, detail ->
            val type = runCatching { AuditEventType.valueOf(kind) }.getOrNull() ?: return@QuickCommandAudit false
            auditLog.record(AuditEvent(type, subject, detail))
        },
        runner = runner,
        enabled = { capabilities.load().quickOfflineCommandsEnabled },
        localAsk = ask,
    )

    fun enabled(): Boolean = capabilities.load().quickOfflineCommandsEnabled

    fun applyMaster(on: Boolean) {
        if (!on) skipStore.clear()
    }
}
