package ai.droidcommand.llm.routing

import ai.droidcommand.agent.InMemoryConversationStore
import ai.droidcommand.config.InMemorySecretsVault
import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmError
import ai.droidcommand.llm.LlmProvider
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.factory.ChatResult
import ai.droidcommand.llm.factory.ChatSession
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.pchost.InMemoryPcHostSettingsStore
import ai.droidcommand.llm.pchost.PcModelFacts
import ai.droidcommand.remote.HttpUrlConnectionTransport
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A backup cloud provider behind the one picked in Chat. FAKE providers throughout: no request leaves the JVM. No
 * device model and no PC are set up, so under cloud fallback the two cloud providers are the only places left.
 */
class CloudBackupRoutingTest {
    private val anthropic = CloudProviderCatalog.byId("anthropic")!!
    private val google = CloudProviderCatalog.byId("google")!!

    private class Fake(val id: String) : LlmProvider {
        val requests = mutableListOf<LlmRequest>()
        var reply: (LlmRequest) -> LlmResponse = { LlmResponse.Text("$id reply") }
        override val config = LlmConfig(provider = id, model = "m")

        override fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return reply(request)
        }
    }

    private class World(
        policy: InferencePolicy = InferencePolicy.CLOUD_FALLBACK,
        confirmed: Boolean = true,
        backup: CloudChoice?,
        primary: CloudChoice,
        keys: Set<String>,
    ) {
        val fakes = mutableMapOf<String, Fake>()
        var backupAsked = 0
        val vault = InMemorySecretsVault().also { vault -> keys.forEach { vault.putSecret(it, "key-for-$it-1234567890") } }
        val resolver = RouteResolver(
            vault = vault,
            settings = InMemoryInferenceSettingsStore(InferenceSettings(policy, confirmed)),
            pcHosts = InMemoryPcHostSettingsStore(),
            deviceModels = { null },
            cloudChoice = { primary },
            inspectPc = { _, _ -> PcModelFacts(problem = "not used") },
            backupCloud = {
                backupAsked++
                backup
            },
        )
        val session = ChatSession(
            vault,
            InMemoryConversationStore(),
            transport = HttpUrlConnectionTransport(),
            providerFor = { spec, _ -> fakes.getOrPut(spec.id) { Fake(spec.id) } },
            router = resolver,
        )

        fun fake(id: String): Fake = fakes.getOrPut(id) { Fake(id) }
    }

    private fun world(backup: CloudChoice? = CloudChoice(google, "gemini-x"), keys: Set<String> = setOf(anthropic.secretId, google.secretId), confirmed: Boolean = true, policy: InferencePolicy = InferencePolicy.CLOUD_FALLBACK) =
        World(policy, confirmed, backup, CloudChoice(anthropic, "claude-x"), keys)

    @Test
    fun `a rate-limited primary is followed by the backup, and the reply says so`() {
        val world = world()
        world.fake("anthropic").reply = { LlmResponse.Error(LlmError.ModelUnavailable("429 rate limited")) }

        val reply = assertIs<ChatResult.Reply>(world.session.sendRouted("hello"))

        assertEquals("google reply", reply.text)
        assertEquals(1, world.fake("anthropic").requests.size)
        assertEquals(1, world.fake("google").requests.size)
        val route = assertNotNull(reply.route)
        assertEquals(RouteEndpoint(RouteEndpoint.Kind.CLOUD, "Backup cloud (${google.label})", "gemini-x"), route.chosen)
        assertTrue(route.attempts.any { it.endpoint.where == "Cloud (${anthropic.label})" && it.outcome == RouteAttempt.Outcome.FAILED }, route.attempts.toString())
        assertTrue(reply.notice.orEmpty().contains("backup cloud provider ${google.label}"), reply.notice)
    }

    @Test
    fun `a working primary answers and the backup receives nothing`() {
        val world = world()

        val reply = assertIs<ChatResult.Reply>(world.session.sendRouted("hello"))

        assertEquals("anthropic reply", reply.text)
        assertTrue(world.fake("google").requests.isEmpty())
    }

    @Test
    fun `a bad API key on the primary is not hidden by the backup`() {
        val world = world()
        world.fake("anthropic").reply = { LlmResponse.Error(LlmError.Authentication("401 bad key")) }

        assertIs<ChatResult.Failure>(world.session.sendRouted("hello"))

        assertTrue(world.fake("google").requests.isEmpty(), "an authentication error must not move on to the backup")
    }

    @Test
    fun `with no backup set (capability off) only the primary is tried`() {
        val world = world(backup = null)
        world.fake("anthropic").reply = { LlmResponse.Error(LlmError.Network("offline")) }

        val failure = assertIs<ChatResult.Failure>(world.session.sendRouted("hello"))

        assertEquals(setOf("anthropic"), world.fakes.keys, failure.message)
    }

    @Test
    fun `a backup that names the primary provider is ignored`() {
        val world = world(backup = CloudChoice(anthropic, "claude-other"))

        val plan = world.resolver.plan(RouteNeed("Chat"))

        assertEquals(1, plan.candidates.count { it is RouteCandidate.Cloud })
        assertTrue(plan.skipped.none { it.endpoint.where.startsWith("Backup") })
    }

    @Test
    fun `a backup with no saved key is skipped with a reason and receives nothing`() {
        val world = world(keys = setOf(anthropic.secretId))
        world.fake("anthropic").reply = { LlmResponse.Error(LlmError.Timeout("slow")) }

        val failure = assertIs<ChatResult.Failure>(world.session.sendRouted("hello"))

        assertNull(world.fakes["google"]?.requests?.takeIf { it.isNotEmpty() })
        val skipped = world.resolver.plan(RouteNeed("Chat")).skipped.single { it.endpoint.where == "Backup cloud (${google.label})" }
        assertTrue(skipped.reason.orEmpty().contains("no API key is saved for ${google.label}"), skipped.reason)
        assertTrue(failure.message.isNotBlank())
    }

    @Test
    fun `without confirmed cloud fallback the backup is never even asked for`() {
        val world = world(confirmed = false)

        world.session.sendRouted("hello")
        val plan = world.resolver.plan(RouteNeed("Chat"))

        assertEquals(0, world.backupAsked)
        assertTrue(plan.candidates.none { it is RouteCandidate.Cloud })
        assertTrue(world.fakes.values.all { it.requests.isEmpty() })
    }

    @Test
    fun `a policy without cloud never asks for the backup`() {
        val world = world(policy = InferencePolicy.DEVICE_ONLY)

        world.resolver.plan(RouteNeed("Chat"))

        assertEquals(0, world.backupAsked)
    }

    @Test
    fun `the backup provider id is saved and read back`() {
        val file = Files.createTempDirectory("backup-cloud").resolve("inference.properties")
        val store = FileInferenceSettingsStore(file)

        store.save(InferenceSettings(InferencePolicy.CLOUD_FALLBACK, cloudFallbackConfirmed = true, backupCloudId = "google"))

        assertEquals("google", store.load().backupCloudId)
        store.save(store.load().copy(backupCloudId = null))
        assertNull(store.load().backupCloudId)
    }
}
