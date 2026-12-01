package dev.voxt.android.llm

import com.sun.net.httpserver.HttpServer
import dev.voxt.android.dictionary.DictionaryEntry
import dev.voxt.android.dictionary.InMemoryDictionaryRepository
import dev.voxt.android.history.HistoryExporter
import dev.voxt.android.history.HistoryFilter
import dev.voxt.android.history.InMemoryHistoryRepository
import dev.voxt.android.history.RetryKind
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleClientTest {
    private val config = LlmEndpointConfig("https://example.com/v1", "model")
    private val request = ChatCompletionRequest("model", listOf(ChatMessage(ChatRole.USER, "你好")))
    private val keys = InMemoryApiKeyStore()

    @Test fun realHttpTransportSendsOneOpenAiCompatibleRequest() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var body = ""
        var authorization = ""
        var count = 0
        server.createContext("/v1/chat/completions") { exchange ->
            count++
            authorization = exchange.requestHeaders.getFirst("Authorization")
            body = exchange.requestBody.bufferedReader().use { it.readText() }
            val response = """{"choices":[{"message":{"content":"你好！"},"finish_reason":"stop"}]}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            keys.put("default", "test-secret")
            val response = OpenAiCompatibleClient(keys).complete(config.copy(baseUrl = "http://127.0.0.1:${server.address.port}"), request, CancellationToken())
            assertEquals("你好！", response.text)
            assertEquals(1, count)
            assertEquals("Bearer test-secret", authorization)
            assertEquals("model", JSONObject(body).getString("model"))
            assertEquals("你好", JSONObject(body).getJSONArray("messages").getJSONObject(0).getString("content"))
            assertFalse(keys.toString().contains("test-secret"))
        } finally { server.stop(0) }
    }

    @Test fun diagnosticsMapHttpErrorsAndTimeoutWithoutRetries() {
        mapOf(401 to LlmErrorKind.AUTH_FAILED, 403 to LlmErrorKind.AUTH_FAILED, 404 to LlmErrorKind.MODEL_NOT_FOUND,
            429 to LlmErrorKind.RATE_LIMITED, 504 to LlmErrorKind.TIMEOUT, 503 to LlmErrorKind.NETWORK_UNREACHABLE).forEach { (status, kind) ->
            var count = 0
            val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> count++; HttpResponse(status, "private provider message") })
            val result = client.testConnection(config)
            assertFalse(result.success)
            assertEquals(kind, result.error?.kind)
            assertEquals(status, result.error?.httpStatus)
            assertEquals(1, count)
        }
        val timedOut = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> throw SocketTimeoutException("secret detail") }).testConnection(config)
        assertEquals(LlmErrorKind.TIMEOUT, timedOut.error?.kind)
        assertFalse(timedOut.toString().contains("secret detail"))
    }

    @Test fun translationJourneyComposesPersistsRetriesAndExports() {
        val requests = mutableListOf<JSONObject>()
        val transport = HttpTransport { http, _ ->
            requests.add(JSONObject(http.body))
            HttpResponse(200, """{"choices":[{"message":{"content":"Hello, SGLang."},"finish_reason":"stop"}]}""")
        }
        val dictionary = InMemoryDictionaryRepository().apply { upsert(DictionaryEntry("SGLang", listOf("s g lang"))) }
        val history = InMemoryHistoryRepository()
        val workflow = AiWorkflowOrchestrator(OpenAiCompatibleClient(keys, transport), dictionary, history)
        val result = workflow.execute(AiInput(AiMode.TRANSLATE, "你好 s g lang", targetAppPackageName = "dev.editor"), config)
        assertEquals("Hello, SGLang.", result.outputText)
        assertEquals(1, requests.size)
        assertTrue(requests.single().getJSONArray("messages").getJSONObject(0).getString("content").contains("s g lang"))
        val saved = history.search(HistoryFilter()).single()
        assertEquals("dev.editor", saved.targetAppPackageName)
        assertEquals("你好 s g lang", saved.rawAsrText)
        assertEquals(result.outputText, saved.copyText)
        val retry = history.buildRetryInput(saved.id, RetryKind.RERUN_LLM)
        val retried = workflow.execute(retry.input, retry.configuration(config))
        assertEquals(AiTurnStatus.SUCCESS, retried.status)
        assertEquals(2, requests.size)
        assertEquals(2, history.search(HistoryFilter()).size)
        assertEquals(2, HistoryExporter.jsonLines(history.search(HistoryFilter())).trimEnd().lines().size)
    }

    @Test fun streamReassemblesUnicodeAndRejectsTruncatedAnswers() {
        val body = "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"好\"},\"finish_reason\":\"stop\"}]}\n\n" + "data: [DONE]\n\n"
        val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> HttpResponse(200, body, "text/event-stream") })
        assertEquals("你好", client.complete(config, request.copy(stream = true), CancellationToken()).text)
        val truncated = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> HttpResponse(200,
            "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n", "text/event-stream") })
        assertEquals(LlmErrorKind.INVALID_RESPONSE, truncated.complete(config, request, CancellationToken()).error?.kind)
    }

    @Test fun malformedEmptyAndLengthLimitedAnswersAreInvalid() {
        listOf("not json", "{}", """{"choices":[]}""", """{"choices":[{"message":{"content":""}}]}""",
            """{"choices":[{"message":{"content":null}}]}""", """{"choices":[{"message":{"content":123}}]}""",
            """{"choices":[{"message":{"content":"partial"},"finish_reason":"length"}]}""").forEach { body ->
            val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> HttpResponse(200, body) })
            assertEquals(LlmErrorKind.INVALID_RESPONSE, client.complete(config, request, CancellationToken()).error?.kind)
        }
    }

    @Test fun activeCancellationUnblocksTransportAndSuppressesLateResponse() {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val transport = HttpTransport { _, cancellation ->
            cancellation.onCancel { released.countDown() }.use {
                entered.countDown()
                check(released.await(5, TimeUnit.SECONDS))
                cancellation.throwIfCancelled()
                HttpResponse(200, "{}")
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        val token = CancellationToken()
        try {
            val result = executor.submit<LlmCompletion> { OpenAiCompatibleClient(keys, transport).complete(config, request, token) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            token.cancel()
            assertEquals(LlmErrorKind.CANCELLED, result.get(5, TimeUnit.SECONDS).error?.kind)
        } finally { token.cancel(); executor.shutdownNow() }
    }

    @Test fun totalDeadlineCancelsAnOtherwiseStalledTransport() {
        val transport = HttpTransport { _, cancellation ->
            val released = CountDownLatch(1)
            cancellation.onCancel { released.countDown() }.use {
                check(released.await(5, TimeUnit.SECONDS))
                cancellation.throwIfCancelled()
                HttpResponse(200, "{}")
            }
        }
        val client = OpenAiCompatibleClient(keys, transport)
        assertEquals(LlmErrorKind.TIMEOUT, client.complete(config.copy(requestTimeoutMillis = 25), request, CancellationToken()).error?.kind)
    }

    @Test fun baseUrlsPreserveProviderPrefixesAndRejectEmbeddedCredentials() {
        mapOf("https://api.openai.com" to "https://api.openai.com/v1/chat/completions",
            "https://api.deepseek.com/v1/" to "https://api.deepseek.com/v1/chat/completions",
            "http://localhost:11434/v1" to "http://localhost:11434/v1/chat/completions",
            "https://example.com/proxy/openai/v1" to "https://example.com/proxy/openai/v1/chat/completions",
            "http://192.168.1.10:30000/v1/chat/completions" to "http://192.168.1.10:30000/v1/chat/completions").forEach { (base, expected) ->
            assertEquals(expected, config.copy(baseUrl = base).chatCompletionsUrl())
        }
        val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> throw AssertionError("Invalid URL must not be sent") })
        assertEquals(LlmErrorKind.INVALID_RESPONSE, client.testConnection(config.copy(baseUrl = "https://key:secret@example.com")).error?.kind)
    }
}
