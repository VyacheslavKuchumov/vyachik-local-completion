package io.github.vyacheslavkuchumov.completion

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal const val MODEL_ID = "qwen2.5-coder-base"
internal const val PREFIX_LIMIT = 4000
internal const val SUFFIX_LIMIT = 1000
private const val PREFIX = "<|fim_prefix|>"
private const val SUFFIX = "<|fim_suffix|>"
private const val MIDDLE = "<|fim_middle|>"
private val STOP = listOf("<|endoftext|>", "<|im_end|>", PREFIX, SUFFIX, MIDDLE)
private val DEFAULT_ENDPOINT = URI.create("http://127.0.0.1:17808/v1/completions")

internal fun fimPrompt(buffer: CharSequence, caret: Int): String? {
    if (caret !in 0..buffer.length) return null
    val before = buffer.subSequence((caret - PREFIX_LIMIT).coerceAtLeast(0), caret).toString()
    val after = buffer.subSequence(caret, (caret + SUFFIX_LIMIT).coerceAtMost(buffer.length)).toString()
    if (before.isBlank() || STOP.any { it in before || it in after }) return null
    return PREFIX + before + SUFFIX + after + MIDDLE
}

internal fun isLocalEndpoint(uri: URI): Boolean =
    uri.scheme == "http" && uri.host == "127.0.0.1" &&
        uri.port in 1..65535 && uri.rawPath == "/v1/completions" &&
        uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null

internal fun requestJson(prompt: String): String = JsonObject().apply {
    addProperty("model", MODEL_ID)
    addProperty("prompt", prompt)
    addProperty("stream", false)
    addProperty("max_tokens", 64)
    addProperty("temperature", 0.1)
    add("stop", JsonArray().apply { STOP.forEach { add(it) } })
}.toString()

internal fun suggestionText(status: Int, body: String): String? {
    if (status != 200) return null
    val text = try {
        val choice = JsonParser.parseString(body).asJsonObject.getAsJsonArray("choices")
        val element = choice?.firstOrNull()?.asJsonObject?.getAsJsonPrimitive("text")
        if (element == null || !element.isString) return null
        element.asString
    } catch (_: RuntimeException) {
        return null
    }
    return text.takeIf { it.isNotBlank() && it.length <= 2048 &&
        STOP.none { marker -> marker in it } &&
        it.none { ch -> ch.isISOControl() && ch !in "\r\n\t" }
    }
}

internal class LocalCompletionClient(private val endpoint: URI = DEFAULT_ENDPOINT) {
    init { require(isLocalEndpoint(endpoint)) { "Completion endpoint must be loopback HTTP" } }

    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(750))
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(ProxySelector.of(null))
        .build()

    suspend fun complete(prompt: String): String? = withTimeoutOrNull(2000L) {
        suspendCancellableCoroutine { continuation ->
            val request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(1800))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestJson(prompt)))
                .build()
            val future = client.sendAsync(request,
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), 32_768))
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { response, failure ->
                continuation.resume(if (failure == null && response != null)
                    suggestionText(response.statusCode(), response.body()) else null)
            }
        }
    }
}
