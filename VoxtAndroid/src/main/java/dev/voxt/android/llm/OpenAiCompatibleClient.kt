package dev.voxt.android.llm

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.GeneralSecurityException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class CancellationToken {
    private val lock = Any()
    private val listeners = mutableSetOf<() -> Unit>()
    @Volatile var isCancelled: Boolean = false
        private set

    fun cancel() {
        val callbacks = synchronized(lock) {
            if (isCancelled) return
            isCancelled = true
            listeners.toList().also { listeners.clear() }
        }
        callbacks.forEach { it() }
    }

    fun onCancel(callback: () -> Unit): Closeable {
        val runNow = synchronized(lock) {
            if (isCancelled) true else { listeners.add(callback); false }
        }
        if (runNow) callback()
        return Closeable { synchronized(lock) { listeners.remove(callback) } }
    }

    fun throwIfCancelled() {
        if (isCancelled || Thread.currentThread().isInterrupted) throw InterruptedIOException("Request cancelled")
    }
}

// Headers may contain credentials, so this is deliberately not a data class.
class HttpRequest(
    val url: String,
    val headers: Map<String, String>,
    val body: String,
    val connectTimeoutMillis: Int,
    val readTimeoutMillis: Int,
) {
    override fun toString(): String = "HttpRequest(redacted)"
}

data class HttpResponse(val statusCode: Int, val body: String, val contentType: String = "application/json")

fun interface HttpTransport {
    fun execute(request: HttpRequest, cancellation: CancellationToken): HttpResponse
}

class UrlConnectionTransport : HttpTransport {
    override fun execute(request: HttpRequest, cancellation: CancellationToken): HttpResponse {
        cancellation.throwIfCancelled()
        val connection = URL(request.url).openConnection() as HttpURLConnection
        val registration = cancellation.onCancel { connection.disconnect() }
        try {
            cancellation.throwIfCancelled()
            connection.requestMethod = "POST"
            connection.connectTimeout = request.connectTimeoutMillis
            connection.readTimeout = request.readTimeoutMillis
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doOutput = true
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val payload = request.body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            cancellation.throwIfCancelled()
            val status = connection.responseCode
            if (status !in 200..299) return HttpResponse(status, "")
            val body = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    cancellation.throwIfCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (body.size() + count > MAX_RESPONSE_BYTES) throw InvalidResponseException()
                    body.write(buffer, 0, count)
                }
            }
            cancellation.throwIfCancelled()
            return HttpResponse(status, body.toString("UTF-8"), connection.contentType.orEmpty())
        } finally {
            registration.close()
            connection.disconnect()
        }
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    }
}

fun interface LlmClient {
    fun complete(config: LlmEndpointConfig, request: ChatCompletionRequest, cancellation: CancellationToken): LlmCompletion
}

private class InvalidResponseException : IOException("Invalid model response")

class OpenAiCompatibleClient @JvmOverloads constructor(
    private val apiKeyStore: ApiKeyStore,
    private val transport: HttpTransport = UrlConnectionTransport(),
) : LlmClient {
    override fun complete(config: LlmEndpointConfig, request: ChatCompletionRequest, cancellation: CancellationToken): LlmCompletion {
        if (cancellation.isCancelled || Thread.currentThread().isInterrupted) return failure(LlmErrorKind.CANCELLED)
        if (!config.isConfigured || request.model.isBlank()) return failure(LlmErrorKind.INVALID_RESPONSE)
        val url = try { config.chatCompletionsUrl() } catch (_: IllegalArgumentException) {
            return failure(LlmErrorKind.INVALID_RESPONSE)
        } catch (_: java.net.URISyntaxException) {
            return failure(LlmErrorKind.INVALID_RESPONSE)
        }
        val apiKey = try {
            apiKeyStore.get(config.apiKeyId)
        } catch (_: GeneralSecurityException) {
            return failure(LlmErrorKind.AUTH_FAILED)
        } catch (_: IllegalStateException) {
            return failure(LlmErrorKind.AUTH_FAILED)
        } catch (_: IllegalArgumentException) {
            return failure(LlmErrorKind.AUTH_FAILED)
        } catch (_: IOException) {
            return failure(LlmErrorKind.AUTH_FAILED)
        }
        if (apiKey != null && (apiKey.contains('\r') || apiKey.contains('\n'))) return failure(LlmErrorKind.AUTH_FAILED)
        val headers = mutableMapOf("Content-Type" to "application/json; charset=utf-8", "Accept" to if (request.stream) "text/event-stream" else "application/json")
        if (!apiKey.isNullOrBlank()) headers["Authorization"] = "Bearer $apiKey"
        val messages = JSONArray()
        request.messages.forEach { messages.put(JSONObject().put("role", it.role.wireName).put("content", it.content)) }
        val payload = JSONObject().put("model", request.model).put("messages", messages).put("stream", request.stream).toString()
        val operation = CancellationToken()
        val registration = cancellation.onCancel { operation.cancel() }
        val timedOut = AtomicBoolean(false)
        val deadline = deadlines.schedule(Runnable { timedOut.set(true); operation.cancel() }, config.requestTimeoutMillis, TimeUnit.MILLISECONDS)
        try {
            val response = transport.execute(HttpRequest(url, headers, payload, config.connectTimeoutMillis, config.readTimeoutMillis), operation)
            if (cancellation.isCancelled || Thread.currentThread().isInterrupted) return failure(LlmErrorKind.CANCELLED)
            if (timedOut.get()) return failure(LlmErrorKind.TIMEOUT)
            val errorKind = when (response.statusCode) {
                in 200..299 -> null
                401, 403 -> LlmErrorKind.AUTH_FAILED
                404 -> LlmErrorKind.MODEL_NOT_FOUND
                408, 504 -> LlmErrorKind.TIMEOUT
                429 -> LlmErrorKind.RATE_LIMITED
                in 500..599 -> LlmErrorKind.NETWORK_UNREACHABLE
                else -> LlmErrorKind.INVALID_RESPONSE
            }
            if (errorKind != null) return LlmCompletion(error = LlmError(errorKind, response.statusCode))
            val text = if (response.contentType.contains("text/event-stream", ignoreCase = true) || response.body.trimStart().startsWith("data:")) {
                parseEventStream(response.body)
            } else {
                val root = JSONObject(response.body)
                if (root.has("error")) throw InvalidResponseException()
                val choice = root.getJSONArray("choices").getJSONObject(0)
                rejectIncomplete(choice)
                choice.getJSONObject("message").get("content") as? String ?: throw InvalidResponseException()
            }
            if (text.isBlank()) return failure(LlmErrorKind.INVALID_RESPONSE)
            if (cancellation.isCancelled) return failure(LlmErrorKind.CANCELLED)
            if (timedOut.get()) return failure(LlmErrorKind.TIMEOUT)
            return LlmCompletion(text.trim())
        } catch (_: SocketTimeoutException) {
            return failure(if (cancellation.isCancelled) LlmErrorKind.CANCELLED else LlmErrorKind.TIMEOUT)
        } catch (_: JSONException) {
            return failure(LlmErrorKind.INVALID_RESPONSE)
        } catch (_: InvalidResponseException) {
            return failure(LlmErrorKind.INVALID_RESPONSE)
        } catch (_: IOException) {
            return failure(when {
                cancellation.isCancelled || Thread.currentThread().isInterrupted -> LlmErrorKind.CANCELLED
                timedOut.get() -> LlmErrorKind.TIMEOUT
                else -> LlmErrorKind.NETWORK_UNREACHABLE
            })
        } catch (_: SecurityException) {
            return failure(LlmErrorKind.NETWORK_UNREACHABLE)
        } finally {
            deadline.cancel(false)
            registration.close()
        }
    }

    @JvmOverloads
    fun testConnection(config: LlmEndpointConfig, cancellation: CancellationToken = CancellationToken()): ConnectionTestResult {
        val response = complete(config, ChatCompletionRequest(config.modelName,
            listOf(ChatMessage(ChatRole.USER, "Reply with OK."))), cancellation)
        return ConnectionTestResult(response.isSuccess, response.error)
    }

    private fun parseEventStream(body: String): String {
        val answer = StringBuilder()
        var complete = false
        var event = StringBuilder()
        fun consumeEvent() {
            val payload = event.toString().trim()
            event = StringBuilder()
            if (payload.isEmpty()) return
            if (payload == "[DONE]") { complete = true; return }
            val root = JSONObject(payload)
            if (root.has("error")) throw InvalidResponseException()
            val choices = root.getJSONArray("choices")
            if (choices.length() == 0) return
            val choice = choices.getJSONObject(0)
            rejectIncomplete(choice)
            if (choice.optString("finish_reason") == "stop") complete = true
            val delta = choice.optJSONObject("delta")
            if (delta != null && !delta.isNull("content")) {
                answer.append(delta.get("content") as? String ?: throw InvalidResponseException())
            }
        }
        body.lineSequence().forEach { line ->
            if (line.isBlank()) consumeEvent()
            else if (line.startsWith("data:")) {
                if (event.isNotEmpty()) event.append('\n')
                event.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
        consumeEvent()
        if (!complete) throw InvalidResponseException()
        return answer.toString()
    }

    private fun rejectIncomplete(choice: JSONObject) {
        val finishReason = choice.optString("finish_reason")
        if (finishReason in listOf("length", "content_filter", "tool_calls", "function_call")) throw InvalidResponseException()
    }

    private fun failure(kind: LlmErrorKind): LlmCompletion = LlmCompletion(error = LlmError(kind))

    companion object {
        private val deadlines = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "voxt-llm-deadline").apply { isDaemon = true }
        }
    }
}
