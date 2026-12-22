package io.github.vyacheslavkuchumov.completion

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class LocalCompletionTest {
    @Test
    fun descriptorRegistersMatchingProviderId() {
        val descriptor = requireNotNull(javaClass.getResourceAsStream("/META-INF/plugin.xml"))
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val nodes = descriptor.use { factory.newDocumentBuilder().parse(it) }
            .getElementsByTagName("inline.completion.provider")
        assertEquals(1, nodes.length)
        val provider = nodes.item(0).attributes
        assertEquals(LocalProvider().id.id, provider.getNamedItem("id")?.nodeValue)
        assertEquals(LocalProvider::class.java.name, provider.getNamedItem("implementation")?.nodeValue)
    }

    @Test
    fun boundedContextAndRequest() {
        val raw = "a".repeat(9000) + "b".repeat(5000)
        val prompt = fimPrompt(raw, 9000)
        assertEquals("<|fim_prefix|>" + "a".repeat(4000) +
            "<|fim_suffix|>" + "b".repeat(1000) + "<|fim_middle|>", prompt)
        val body = JsonParser.parseString(requestJson(prompt!!)).asJsonObject
        assertEquals(prompt, body.get("prompt").asString)
        assertEquals(MODEL_ID, body.get("model").asString)
        assertEquals(64, body.get("max_tokens").asInt)
        assertFalse(body.get("stream").asBoolean)
        assertNull(fimPrompt(" ", 1))
        assertNull(fimPrompt("code", -1))
        assertNull(fimPrompt("code<|fim_middle|>", 4))
    }

    @Test
    fun onlyExactIPv4LoopbackIsAllowed() {
        assertTrue(isLocalEndpoint(URI.create("http://127.0.0.1:17808/v1/completions")))
        listOf(
            "http://localhost:17808/v1/completions",
            "http://0.0.0.0:17808/v1/completions",
            "http://127.0.0.1.example.org:17808/v1/completions",
            "http://user@127.0.0.1:17808/v1/completions",
            "http://127.0.0.1:17808/v1/completions?q=x",
            "http://127.0.0.1:17808/v1/chat/completions",
            "https://127.0.0.1:17808/v1/completions"
        ).forEach { assertFalse(it, isLocalEndpoint(URI.create(it))) }
    }

    @Test
    fun invalidResponsesGiveNoSuggestion() {
        val valid = """{"choices":[{"text":"    return a + b"}]}"""
        assertEquals("    return a + b", suggestionText(200, valid))
        assertNull(suggestionText(500, valid))
        assertNull(suggestionText(200, "broken JSON"))
        assertNull(suggestionText(200, """{"choices":[{"text":123}]}"""))
        assertNull(suggestionText(200, """{"choices":[{"text":"<|fim_suffix|>"}]}"""))
    }

    @Test
    fun cancellationAndRedirectDoNotProduceSuggestion() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val started = Channel<Unit>(1)
        val release = CountDownLatch(1)
        val extraRequests = AtomicInteger()
        server.createContext("/v1/completions") { exchange ->
            exchange.use {
                val data = exchange.requestBody.readAllBytes().decodeToString()
                if ("wait" in data) {
                    started.trySend(Unit)
                    release.await(5, TimeUnit.SECONDS)
                } else {
                    exchange.responseHeaders.add("Location", "/elsewhere")
                    exchange.sendResponseHeaders(302, -1)
                }
            }
        }
        server.createContext("/elsewhere") { exchange ->
            exchange.use {
                extraRequests.incrementAndGet()
                exchange.sendResponseHeaders(200, -1)
            }
        }
        server.start()
        try {
            val client = LocalCompletionClient(URI.create("http://127.0.0.1:${server.address.port}/v1/completions"))
            assertNull(client.complete("redirect"))
            assertEquals(0, extraRequests.get())
            val request = async { client.complete("wait") }
            withTimeout(1500) { started.receive() }
            request.cancelAndJoin()
            assertTrue(request.isCancelled)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
