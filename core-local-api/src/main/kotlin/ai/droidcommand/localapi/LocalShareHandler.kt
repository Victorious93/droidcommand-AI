package ai.droidcommand.localapi

import ai.droidcommand.security.AuditEvent
import ai.droidcommand.security.AuditEventType
import ai.droidcommand.security.AuditLog
import java.util.UUID

data class LocalShareHttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
    val remoteLoopback: Boolean,
)

data class LocalShareHttpReply(
    val status: Int,
    val reason: String,
    val contentType: String,
    val body: ByteArray,
    val extraHeaders: Map<String, String> = emptyMap(),
    val sseChunks: List<String>? = null,
) {
    companion object {
        fun json(status: Int, reason: String, body: String, extra: Map<String, String> = emptyMap()): LocalShareHttpReply =
            LocalShareHttpReply(status, reason, "application/json", body.toByteArray(), extra)
    }
}

/**
 * OpenAI-compatible routes, minus tools and cloud. Every request is authenticated, size-capped,
 * rate-limited, and either served from the loaded on-phone model or refused.
 */
class LocalShareHandler(
    private val settings: LocalShareSettingsStore,
    private val tokens: LocalShareTokenStore,
    private val completer: LocalShareCompleter,
    private val limits: LocalShareLimits = LocalShareLimits(),
    private val rateLimiter: LocalShareRateLimiter = LocalShareRateLimiter(limits),
    private val gate: LocalShareGate = LocalShareGate(),
    private val audit: AuditLog? = null,
    private val receipts: LocalShareReceiptStore? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val ids: () -> String = { "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").take(24) },
) {
    fun handle(request: LocalShareHttpRequest): LocalShareHttpReply {
        if (!request.remoteLoopback) {
            return deny(403, "Forbidden", "Only apps on this phone (127.0.0.1) may call this server.", "unknown")
        }
        val host = request.headers["host"]
        if (host != null && !LocalShareBind.isLoopbackHost(host)) {
            return deny(403, "Forbidden", "Only 127.0.0.1 is accepted.", "unknown")
        }
        val presented = LocalShareAuth.bearerFrom(request.headers["authorization"])
        val token = tokens.authenticate(presented)
        if (token == null) {
            audit(AuditEventType.ACCESS_DENIED, "local-share", "missing or wrong token")
            return LocalShareHttpReply.json(
                401,
                "Unauthorized",
                LocalShareCodec.errorJson("A valid bearer token is required.", "authentication_error"),
                mapOf("WWW-Authenticate" to "Bearer"),
            )
        }
        if (!settings.load().enabled) {
            return deny(403, "Forbidden", LocalSharePolicy.DISABLED, token.appName)
        }
        if (request.body.size > limits.maxBodyBytes) {
            return deny(413, "Payload Too Large", "Request body is too large.", token.appName)
        }
        val path = request.path.substringBefore('?').trimEnd('/').ifEmpty { "/" }
        val method = request.method.uppercase()
        return when {
            method == "GET" && path == "/v1/models" -> models(token)
            method == "POST" && path == "/v1/chat/completions" -> complete(request, token)
            method == "GET" && path == "/v1/chat/completions" ->
                deny(405, "Method Not Allowed", "Use POST /v1/chat/completions.", token.appName, mapOf("Allow" to "POST"))
            else -> deny(404, "Not Found", "Unknown path.", token.appName)
        }
    }

    private fun models(token: LocalShareTokenRecord): LocalShareHttpReply {
        val model = completer.loadedModel()
        receipt(token.appName, "GET", "/v1/models", 200, 0, 0, "list models")
        audit(AuditEventType.ACCESS_GRANTED, "local-share:${token.appName}", "GET /v1/models")
        return LocalShareHttpReply.json(200, "OK", LocalShareCodec.modelsJson(model?.id))
    }

    private fun complete(request: LocalShareHttpRequest, token: LocalShareTokenRecord): LocalShareHttpReply {
        if (!rateLimiter.allow(token.id)) {
            return deny(429, "Too Many Requests", "Too many requests. Wait a minute and try again.", token.appName, mapOf("Retry-After" to "60"))
        }
        val body = request.body.toString(Charsets.UTF_8)
        when (val parsed = LocalShareCodec.parseChatRequest(body, limits.maxCompletionTokens)) {
            is LocalShareParse.Invalid ->
                return deny(400, "Bad Request", parsed.message, token.appName)
            is LocalShareParse.ToolsRefused ->
                return deny(400, "Bad Request", parsed.message, token.appName)
            is LocalShareParse.Ok -> {
                if (!gate.tryEnter()) {
                    return deny(429, "Too Many Requests", "The on-phone model is busy with another request.", token.appName, mapOf("Retry-After" to "1"))
                }
                try {
                    val model = completer.loadedModel()
                        ?: return deny(503, "Service Unavailable", LocalSharePolicy.NO_MODEL, token.appName)
                    val turn = LocalShareTurn(
                        systemPrompt = parsed.request.systemPrompt,
                        messages = parsed.request.messages,
                        maxTokens = parsed.request.maxTokens ?: limits.maxCompletionTokens,
                        temperature = parsed.request.temperature,
                    )
                    val id = ids()
                    val created = nowMs() / 1000
                    if (parsed.request.stream) {
                        val chunks = mutableListOf<String>()
                        val completion = completer.complete(turn) { delta ->
                            chunks += LocalShareCodec.sseData(LocalShareCodec.streamChunk(id, model.id, created, delta, null))
                        }
                        return finishStream(token, model.id, id, created, chunks, completion)
                    }
                    val completion = completer.complete(turn)
                    return finishJson(token, model.id, id, created, completion)
                } finally {
                    gate.leave()
                }
            }
        }
    }

    private fun finishJson(
        token: LocalShareTokenRecord,
        modelId: String,
        id: String,
        created: Long,
        completion: LocalShareCompletion,
    ): LocalShareHttpReply = when (completion) {
        is LocalShareCompletion.NoModel ->
            deny(503, "Service Unavailable", LocalSharePolicy.NO_MODEL, token.appName)
        is LocalShareCompletion.Failed ->
            deny(400, "Bad Request", completion.message, token.appName)
        is LocalShareCompletion.Text -> {
            receipt(token.appName, "POST", "/v1/chat/completions", 200, completion.promptTokens, completion.completionTokens, "completion")
            audit(
                AuditEventType.ACCESS_GRANTED,
                "local-share:${token.appName}",
                "POST /v1/chat/completions promptTokens=${completion.promptTokens} completionTokens=${completion.completionTokens}",
            )
            LocalShareHttpReply.json(
                200,
                "OK",
                LocalShareCodec.completionJson(
                    id, modelId, created, completion.content, "stop",
                    completion.promptTokens, completion.completionTokens,
                ),
            )
        }
    }

    private fun finishStream(
        token: LocalShareTokenRecord,
        modelId: String,
        id: String,
        created: Long,
        chunks: MutableList<String>,
        completion: LocalShareCompletion,
    ): LocalShareHttpReply = when (completion) {
        is LocalShareCompletion.NoModel ->
            deny(503, "Service Unavailable", LocalSharePolicy.NO_MODEL, token.appName)
        is LocalShareCompletion.Failed ->
            deny(400, "Bad Request", completion.message, token.appName)
        is LocalShareCompletion.Text -> {
            if (chunks.isEmpty() && completion.content.isNotEmpty()) {
                chunks += LocalShareCodec.sseData(LocalShareCodec.streamChunk(id, modelId, created, completion.content, null))
            }
            chunks += LocalShareCodec.sseData(LocalShareCodec.streamChunk(id, modelId, created, null, "stop"))
            chunks += LocalShareCodec.SSE_DONE
            receipt(token.appName, "POST", "/v1/chat/completions", 200, completion.promptTokens, completion.completionTokens, "stream")
            audit(
                AuditEventType.ACCESS_GRANTED,
                "local-share:${token.appName}",
                "POST /v1/chat/completions stream promptTokens=${completion.promptTokens} completionTokens=${completion.completionTokens}",
            )
            LocalShareHttpReply(
                status = 200,
                reason = "OK",
                contentType = "text/event-stream",
                body = ByteArray(0),
                sseChunks = chunks,
            )
        }
    }

    private fun deny(
        status: Int,
        reason: String,
        message: String,
        appName: String,
        extra: Map<String, String> = emptyMap(),
    ): LocalShareHttpReply {
        val type = if (status == 401) "authentication_error" else "invalid_request_error"
        receipt(appName, "DENY", "", status, 0, 0, message)
        if (status != 401) {
            audit(AuditEventType.ACCESS_DENIED, "local-share:$appName", LocalShareLog.redact(message))
        }
        return LocalShareHttpReply.json(status, reason, LocalShareCodec.errorJson(message, type), extra)
    }

    private fun audit(type: AuditEventType, subject: String, detail: String) {
        audit?.record(AuditEvent(type, subject, LocalShareLog.redact(detail)))
    }

    private fun receipt(appName: String, method: String, path: String, status: Int, promptTokens: Int, completionTokens: Int, detail: String) {
        receipts?.record(
            LocalShareReceipt(
                atMs = nowMs(),
                appName = appName,
                method = method,
                path = path,
                status = status,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                detail = LocalShareLog.redact(detail),
            ),
        )
    }
}
