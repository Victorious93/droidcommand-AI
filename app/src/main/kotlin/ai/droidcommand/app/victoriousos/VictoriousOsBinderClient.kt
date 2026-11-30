package ai.droidcommand.app.victoriousos

import ai.droidcommand.victoriousos.Contract
import ai.droidcommand.victoriousos.GovernorGate
import ai.droidcommand.victoriousos.VictoriousOsClient
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import os.victorious.system.IVictoriousSystem
import os.victorious.system.IVictoriousSystemListener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Best-effort, explicitly bound ROM service. No root request, no autostart.
 * Binder access is restricted by the ROM privilege allowlist and signing-cert checks.
 */
@Singleton
class VictoriousOsBinderClient @Inject constructor(
    @ApplicationContext private val context: Context,
) : VictoriousOsClient, ServiceConnection {
    @Volatile private var service: IVictoriousSystem? = null
    private var bound = false

    @Volatile private var listenerRegistered = false

    /**
     * A stable callback Binder lets the ROM detect this process's death through
     * RemoteCallbackList and release only its unfinished model-load reservations.
     * Pressure-control requests require their own audited workflow; never execute
     * an unsolicited privileged action in the callback thread.
     */
    private val deathListener =
        object : IVictoriousSystemListener.Stub() {
            override fun onPressureAction(actionJson: String?) = Unit

            override fun onProfileChanged(profile: String?) = Unit
        }

    @Volatile private var connectionLatch = CountDownLatch(0)

    @Synchronized fun bind(): Boolean {
        if (bound) return true
        connectionLatch = CountDownLatch(1)
        val intent = Intent(Contract.ACTION).setClassName(
            "os.victorious.system", "os.victorious.system.VictoriousSystemService",
        )
        val succeeded = runCatching {
            context.bindService(intent, this, Context.BIND_AUTO_CREATE).also { bound = it }
        }.getOrDefault(false)
        if (!succeeded) connectionLatch.countDown()
        return succeeded
    }

    /**
     * Used only from the background GGUF load path. The service connects asynchronously
     * on the main looper; a bounded wait avoids treating every first model load as stock Android.
     */
    fun awaitReady(timeoutMs: Long = 1_200): Boolean {
        if (available) return true
        if (!bind()) return false
        if (Looper.myLooper() == Looper.getMainLooper()) return available
        runCatching { connectionLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        return available
    }

    @Synchronized fun unbind() {
        val connected = service
        if (listenerRegistered && connected != null) {
            runCatching { connected.unregisterListener(deathListener) }
        }
        listenerRegistered = false
        if (bound) runCatching { context.unbindService(this) }
        bound = false
        service = null
        connectionLatch.countDown()
    }

    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
        val candidate = IVictoriousSystem.Stub.asInterface(binder)
        val registered = runCatching {
            candidate != null &&
                Contract.compatible(candidate.contractVersion) &&
                run {
                    // The ROM validates the caller package and signing certificate.
                    // The AIDL return is void; successful RPC establishes the listener.
                    candidate.registerListener(context.packageName, deathListener)
                    true
                }
        }.getOrDefault(false)
        listenerRegistered = registered
        // Do not start a governor-controlled load without process-death cleanup.
        // Stock Android continues to use its original RamFit path.
        service = if (registered) candidate else null
        connectionLatch.countDown()
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        service = null
        listenerRegistered = false
        connectionLatch.countDown()
    }
    override fun onBindingDied(name: ComponentName?) {
        unbind()
    }
    override fun onNullBinding(name: ComponentName?) {
        unbind()
    }

    override val available: Boolean
        get() = runCatching { service?.let { Contract.compatible(it.contractVersion) } == true }.getOrDefault(false)

    override fun contractVersion(): Int = runCatching { service?.contractVersion ?: 0 }.getOrDefault(0)
    override fun capabilityReport(): String = call { it.getCapabilityReport(context.packageName) }
    override fun resources(nonce: String, sentAtMs: Long): String =
        call { it.getResources(context.packageName, nonce, sentAtMs) }
    override fun requestModelLoad(initiator: String, nonce: String, sentAtMs: Long, modelJson: String, configJson: String, priority: String): String =
        call { it.requestModelLoad(context.packageName, initiator, nonce, sentAtMs, modelJson, configJson, priority) }
    override fun reportLoaded(nonce: String, sentAtMs: Long, modelId: String, peakBytes: Long, residentBytes: Long, loadMs: Long, tokensPerSecond: Double): String =
        call { it.reportModelLoaded(context.packageName, nonce, sentAtMs, modelId, peakBytes, residentBytes, loadMs, tokensPerSecond) }
    override fun reportLoadFailed(nonce: String, sentAtMs: Long, modelId: String, outcome: String, detail: String): String =
        call { it.reportModelLoadFailed(context.packageName, nonce, sentAtMs, modelId, outcome, detail) }
    override fun reportUnloaded(nonce: String, sentAtMs: Long, modelId: String): String =
        call { it.reportModelUnloaded(context.packageName, nonce, sentAtMs, modelId) }
    override fun setMemoryProfile(initiator: String, nonce: String, sentAtMs: Long, profile: String, persistAcrossReboot: Boolean, fleetDeviceId: String?): String =
        call { it.setMemoryProfile(context.packageName, initiator, nonce, sentAtMs, profile, persistAcrossReboot, fleetDeviceId) }

    private fun call(block: (IVictoriousSystem) -> String): String =
        runCatching { service?.let(block) ?: unavailable() }.getOrElse { unavailable() }

    /** Only emit versioned, plausible resource data to the owner-paired Fleet coordinator. */
    fun fleetResourcesOrNull(): JsonObject? {
        if (!available) return null
        return runCatching {
            val obj = Json.parseToJsonElement(resources(GovernorGate.randomNonce(), System.currentTimeMillis())).jsonObject
            val total = obj["ram_total_bytes"]?.jsonPrimitive?.longOrNull
            val available = obj["ram_available_bytes"]?.jsonPrimitive?.longOrNull
            val budget = obj["ai_budget_bytes"]?.jsonPrimitive?.longOrNull
            if (obj["schema"]?.jsonPrimitive?.intOrNull != 1 ||
                obj["inference_ready"]?.jsonPrimitive?.booleanOrNull == null ||
                total == null || total <= 0 ||
                available == null || available < 0 || available > total ||
                budget == null || budget < 0 || budget > total ||
                obj["thermal"]?.jsonPrimitive?.content !in setOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown", "unknown") ||
                obj["profile"]?.jsonPrimitive?.content !in setOf("balanced", "ai_priority", "dedicated_worker")
            ) {
                null
            } else {
                obj
            }
        }.getOrNull()
    }

    private fun unavailable() = """{"decision":"denied","code":"unavailable"}"""
}
