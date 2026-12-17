package ai.droidcommand.termux

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubscriptionCodingAgentsTest {
    @Test
    fun `both agents are the vendors' own npm packages`() {
        assertEquals("@anthropic-ai/claude-code", SubscriptionCodingAgent.CLAUDE_CODE.npmPackage)
        assertEquals("claude", SubscriptionCodingAgent.CLAUDE_CODE.binary)
        assertEquals("@openai/codex", SubscriptionCodingAgent.CODEX.npmPackage)
        assertEquals("codex", SubscriptionCodingAgent.CODEX.binary)
    }

    @Test
    fun `install installs node and the package and waits for the owner`() {
        val script = SubscriptionCodingAgentScripts.install(SubscriptionCodingAgent.CLAUDE_CODE)
        assertTrue(script.startsWith("set -e; "))
        assertTrue("pkg install -y nodejs-lts ripgrep;" in script)
        assertTrue("npm install -g @anthropic-ai/claude-code;" in script)
        assertTrue(script.trimEnd().endsWith("read -r -p 'Press Enter to close. ' _;"))
    }

    @Test
    fun `open runs the official CLI interactively and never passes a key or token`() {
        SubscriptionCodingAgent.entries.forEach { agent ->
            val script = SubscriptionCodingAgentScripts.open(agent)
            assertTrue(script.endsWith("exec ${agent.binary}"), script)
            assertTrue("command -v ${agent.binary}" in script)
            listOf("API_KEY", "TOKEN", "--api-key", "auth login", "OAUTH").forEach {
                assertFalse(script.contains(it, ignoreCase = true), "$it in $script")
            }
        }
        assertTrue("USE_BUILTIN_RIPGREP=0" in SubscriptionCodingAgentScripts.open(SubscriptionCodingAgent.CLAUDE_CODE))
        assertFalse("USE_BUILTIN_RIPGREP" in SubscriptionCodingAgentScripts.open(SubscriptionCodingAgent.CODEX))
    }

    @Test
    fun `scripts contain only fixed text, never anything that could carry outside input`() {
        val all = SubscriptionCodingAgent.entries.flatMap {
            listOf(SubscriptionCodingAgentScripts.install(it), SubscriptionCodingAgentScripts.open(it))
        }
        all.forEach { script ->
            assertFalse("`" in script, script)
            assertFalse("\$(" in script, script)
            assertFalse("curl" in script || "wget" in script, "no piping a download into a shell: $script")
            assertFalse(" sudo " in script || " su " in script, script)
        }
    }

    @Test
    fun `a foreground request opens a visible bash session in the terminal home`() {
        val req = SubscriptionCodingAgentScripts.openRequest(SubscriptionCodingAgent.CODEX, RunCommandTargets.TERMUX)
        assertEquals("/data/data/com.termux/files/usr/bin/bash", req.path)
        assertEquals(listOf("-l", "-c", SubscriptionCodingAgentScripts.open(SubscriptionCodingAgent.CODEX)), req.arguments)
        assertEquals("/data/data/com.termux/files/home", req.workdir)
        assertEquals("com.termux.RUN_COMMAND_SESSION_ACTION", req.extraSessionAction)
        assertEquals("0", req.sessionAction)
        assertEquals("Codex CLI", req.label)
        val install = SubscriptionCodingAgentScripts.installRequest(SubscriptionCodingAgent.CLAUDE_CODE, RunCommandTargets.VICTORSUITE_REPACKAGE)
        assertEquals("/data/data/com.victorious.suite/files/usr/bin/bash", install.path)
        assertEquals("com.victorious.suite.RUN_COMMAND_SESSION_ACTION", install.extraSessionAction)
        assertEquals("Install Claude Code", install.label)
    }

    @Test
    fun `blank label or script is refused`() {
        assertFailsWith<IllegalArgumentException> { ForegroundSessionRequest("", "echo hi") }
        assertFailsWith<IllegalArgumentException> { ForegroundSessionRequest("x", " ") }
    }

    private val token = "0123456789abcdef".repeat(4)

    @Test
    fun `phone control registers the loopback endpoint with Claude Code and masks the token on screen`() {
        val req = PhoneControlForAgents.connectRequest("http://127.0.0.1:47821/mcp", token, RunCommandTargets.TERMUX)
        assertTrue(req.script.contains("claude mcp add --scope user --transport http dca-phone http://127.0.0.1:47821/mcp --header \"Authorization: Bearer $token\""))
        assertTrue(req.script.contains("claude mcp remove dca-phone -s user"))
        assertTrue(req.shownScript.contains("0123…cdef"))
        assertTrue(!req.shownScript.contains(token))
        assertEquals(listOf("-l", "-c", req.script), req.arguments)
    }

    @Test
    fun `phone control refuses anything but the loopback endpoint and a hex token`() {
        assertFailsWith<IllegalArgumentException> { PhoneControlForAgents.connectClaudeCode("http://10.0.0.2:47821/mcp", token) }
        assertFailsWith<IllegalArgumentException> { PhoneControlForAgents.connectClaudeCode("http://127.0.0.1:47821/mcp; rm -rf ~", token) }
        assertFailsWith<IllegalArgumentException> { PhoneControlForAgents.connectClaudeCode("http://127.0.0.1:47821/mcp", "\"; id; \"" + "a".repeat(60)) }
    }
}
