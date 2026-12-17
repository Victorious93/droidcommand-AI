package ai.droidcommand.termux

/**
 * The official command-line coding agents that sign in with a plan the owner already pays for, run inside the phone's
 * Termux / VictorSuite terminal.
 *
 * Why this shape: DroidCommand stays API-key only for its own Chat (see the 2026-10-19 audit addendum: a Claude
 * subscription login may not be used inside a third-party product). Running the vendor's **own** CLI is different:
 * the owner signs in to Claude Code or Codex itself, in a visible terminal, and accepts that vendor's terms there.
 * DroidCommand only opens the terminal with a fixed script. It never reads, stores or forwards the login, and nothing
 * here routes Chat through the CLI.
 *
 * Package names and sign-in plans are from the vendors' public install instructions as known to this session; they
 * were not re-read from the vendors' pages here, and neither CLI has been run on a phone from this repo.
 */
enum class SubscriptionCodingAgent(
    val displayName: String,
    val npmPackage: String,
    val binary: String,
    val signInPlans: String,
) {
    CLAUDE_CODE(
        displayName = "Claude Code",
        npmPackage = "@anthropic-ai/claude-code",
        binary = "claude",
        signInPlans = "a Claude Pro or Max plan, or an Anthropic Console account",
    ),
    CODEX(
        displayName = "Codex CLI",
        npmPackage = "@openai/codex",
        binary = "codex",
        signInPlans = "a ChatGPT plan that includes Codex, or an OpenAI API key",
    ),
}

/**
 * A request to open a **visible** terminal session (RUN_COMMAND with `RUN_COMMAND_BACKGROUND=false`), so the owner
 * watches the command and types into it. Unlike [RunCommandRequest] there is no result Bundle: the terminal shows
 * the output. The script is passed to bash as one argument and is always one of the fixed scripts below.
 */
data class ForegroundSessionRequest(
    val label: String,
    val script: String,
    val target: RunCommandTarget = RunCommandContract.target(),
    /** What the owner is shown before Run. Differs from [script] only where a secret is masked. */
    val shownScript: String = script,
) {
    init {
        require(label.isNotBlank()) { "label is required" }
        require(script.isNotBlank()) { "script is required" }
    }

    val path: String get() = target.bashPath
    val arguments: List<String> get() = listOf("-l", "-c", script)
    val workdir: String get() = target.homeDir

    /** `RUN_COMMAND_SESSION_ACTION` value 0: open the new session and bring the terminal to the front. */
    val sessionAction: String get() = SESSION_ACTION_SWITCH_AND_OPEN

    val extraSessionAction: String get() = target.extra("RUN_COMMAND_SESSION_ACTION")

    companion object {
        const val SESSION_ACTION_SWITCH_AND_OPEN = "0"
    }
}

object SubscriptionCodingAgentScripts {
    /**
     * Installs Node.js and the agent's npm package. Termux's ripgrep is installed and Claude Code is told to use it,
     * because the ripgrep bundled in the npm package is not built for Android. Ends by waiting for Enter so the owner
     * can read the result before the session closes.
     */
    fun install(agent: SubscriptionCodingAgent): String = buildString {
        append("set -e; ")
        append("echo 'Installing ${agent.displayName} (${agent.npmPackage}) with Node.js from your terminal packages.'; ")
        append("pkg install -y nodejs-lts ripgrep; ")
        append("npm install -g ${agent.npmPackage}; ")
        append("echo; echo '${agent.displayName} is installed. Open it from DroidCommand Settings.'; ")
        append(PAUSE)
    }

    /**
     * Starts the agent interactively. The first run asks the owner to sign in inside the official CLI. If the CLI is
     * missing, says so and waits instead of failing silently.
     */
    fun open(agent: SubscriptionCodingAgent): String = buildString {
        append("if ! command -v ${agent.binary} >/dev/null 2>&1; then ")
        append("echo '${agent.displayName} is not installed yet. Use Install in DroidCommand Settings first.'; ")
        append(PAUSE)
        append(" exit 1; fi; ")
        if (agent == SubscriptionCodingAgent.CLAUDE_CODE) append("export USE_BUILTIN_RIPGREP=0; ")
        append("cd \"\$HOME\" && exec ${agent.binary}")
    }

    fun installRequest(agent: SubscriptionCodingAgent, target: RunCommandTarget = RunCommandContract.target()) =
        ForegroundSessionRequest("Install ${agent.displayName}", install(agent), target)

    fun openRequest(agent: SubscriptionCodingAgent, target: RunCommandTarget = RunCommandContract.target()) =
        ForegroundSessionRequest(agent.displayName, open(agent), target)

    private const val PAUSE = "read -r -p 'Press Enter to close. ' _;"
}

/**
 * "Phone control for coding agents": registers DroidCommand's loopback MCP endpoint with Claude Code, so Claude Code in
 * this terminal can read the screen and propose steps; the owner allows the session and every step in DroidCommand.
 * Uses Claude Code's own `claude mcp add` (user scope, so it works in every folder). Only Claude Code is wired: Codex's
 * MCP settings for an HTTP server with a bearer token were not checked from here.
 */
object PhoneControlForAgents {
    const val SERVER_NAME = "dca-phone"
    private val URL = Regex("^http://127\\.0\\.0\\.1:[0-9]{1,5}/mcp$")
    private val TOKEN = Regex("^[0-9a-f]{64}$")

    fun connectClaudeCode(url: String, token: String, mask: Boolean = false): String {
        require(URL.matches(url)) { "phone control only connects to this phone's loopback address" }
        require(TOKEN.matches(token)) { "the token must be 64 hex characters" }
        val shown = if (mask) token.take(4) + "…" + token.takeLast(4) else token
        return buildString {
            append("if ! command -v claude >/dev/null 2>&1; then ")
            append("echo 'Claude Code is not installed yet. Use Install in DroidCommand Settings first.'; ")
            append(PAUSE)
            append(" exit 1; fi; ")
            append("claude mcp remove $SERVER_NAME -s user >/dev/null 2>&1; ")
            append("claude mcp add --scope user --transport http $SERVER_NAME $url --header \"Authorization: Bearer $shown\" && ")
            append("echo && echo 'Connected. In Claude Code, ask it to use the phone; DroidCommand asks you before it reads the screen and before every step.'; ")
            append(PAUSE)
        }
    }

    fun connectRequest(url: String, token: String, target: RunCommandTarget = RunCommandContract.target()) =
        ForegroundSessionRequest(
            label = "Connect Claude Code to phone control",
            script = connectClaudeCode(url, token),
            target = target,
            shownScript = connectClaudeCode(url, token, mask = true),
        )

    private const val PAUSE = "read -r -p 'Press Enter to close. ' _;"
}
