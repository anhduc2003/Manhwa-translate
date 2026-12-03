package com.manhwatranslate.translate

import com.manhwatranslate.core.translate.TranslationFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * A translation backend failed. [transient] marks the failures worth retrying: a timeout or a
 * connection reset may pass on the next try, while a bad key, a spent quota or a 404 will fail
 * exactly the same way and should go straight to the backup provider.
 */
class TranslationException(
    message: String,
    cause: Throwable? = null,
    transient: Boolean = false,
) : TranslationFailure(message, cause, transient)

/** What a streamed completion said: the visible answer, and the model's separate reasoning. */
data class StreamedAnswer(
    val content: String,
    val reasoning: String = "",
)

internal object HttpJson {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val sharedPool = ConnectionPool(10, 2, TimeUnit.MINUTES)

    private fun pooledDispatcher() = Dispatcher().apply {
        maxRequests = 16
        maxRequestsPerHost = 8
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .dispatcher(pooledDispatcher())
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Longer budget for conversational AI reasoning / agent planning endpoints. */
    val aiClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .dispatcher(pooledDispatcher())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(105, TimeUnit.SECONDS)
        .build()

    /**
     * The keyless public endpoints get a tighter budget: a free source that hangs must lose its
     * turn to the next one quickly instead of stalling the page for the full read timeout.
     */
    val fastClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .dispatcher(pooledDispatcher())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** Limits concurrent translation API HTTP calls across web reader pages to prevent 429 bursts. */
    private val translationGate = Semaphore(6)

    suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject = postWithClient(url, body, headers, client)

    suspend fun postAi(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject = postWithClient(url, body, headers, aiClient)

    private suspend fun postWithClient(
        url: String,
        body: String,
        headers: Map<String, String>,
        httpClient: OkHttpClient,
    ): JsonObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMedia))
        headers.forEach { (key, value) -> builder.header(key, value) }
        val raw = execute(builder.build(), httpClient)
        runCatching { json.parseToJsonElement(raw).jsonObject }
            .getOrElse { throw TranslationException("Phản hồi không phải JSON hợp lệ") }
    }

    /** Raw body, for services whose answer is a bare list. */
    suspend fun postRaw(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMedia))
        headers.forEach { (key, value) -> builder.header(key, value) }
        execute(builder.build(), client)
    }

    /**
     * Streams an OpenAI-compatible `chat/completions` answer, handing each new piece of text to
     * [onDelta] as it arrives, and returns everything that was said.
     *
     * The point is the first token: without this the chat shows a spinner for the whole generation,
     * which on a deep-thinking model is most of a minute. A server that ignores `stream: true` and
     * answers with one JSON body still works — the body is parsed as a single delta — because a
     * provider silently declining to stream must not break the call.
     */
    suspend fun streamAi(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        onDelta: suspend (String) -> Unit,
    ): StreamedAnswer = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMedia))
            .header("Accept", "text/event-stream")
        headers.forEach { (key, value) -> builder.header(key, value) }
        val response = try {
            aiClient.newCall(builder.build()).execute()
        } catch (error: Exception) {
            throw TranslationException("Không kết nối được tới máy chủ AI: ${error.message}", error, transient = true)
        }
        response.use { result ->
            val source = result.body?.source() ?: throw TranslationException("Máy chủ AI trả về nội dung rỗng")
            if (!result.isSuccessful) {
                val raw = runCatching { source.readUtf8() }.getOrDefault("")
                throw TranslationException(messageFor(result.code, raw), transient = transientFor(result.code))
            }
            if (result.header("content-type")?.contains("event-stream") != true) {
                val raw = source.readUtf8()
                val answer = runCatching { parseCompletion(json.parseToJsonElement(raw).jsonObject) }.getOrNull()
                    ?: throw TranslationException("Phản hồi không phải JSON hợp lệ")
                onDelta(answer.content)
                return@use answer
            }
            val content = StringBuilder()
            val reasoning = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank() || !line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload == "[DONE]") break
                val chunk = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                val delta = parseDelta(chunk)
                if (delta.first.isNotEmpty()) {
                    content.append(delta.first)
                    onDelta(content.toString())
                }
                reasoning.append(delta.second)
            }
            StreamedAnswer(content.toString(), reasoning.toString())
        }
    }

    private data class Delta(val content: String, val reasoning: String)

    private fun parseDelta(chunk: JsonObject): Pair<String, String> {
        val delta = chunk["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("delta")
            ?.jsonObject
        val content = delta?.get("content")?.stringOrEmpty().orEmpty()
        val reasoning = (delta?.get("reasoning_content")?.stringOrEmpty()
            ?: delta?.get("reasoning")?.stringOrEmpty()).orEmpty()
        return content to reasoning
    }

    private fun parseCompletion(response: JsonObject): StreamedAnswer {
        val message = response["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
        val content = message?.get("content")?.stringOrEmpty().orEmpty()
        val reasoning = (message?.get("reasoning_content")?.stringOrEmpty()
            ?: message?.get("reasoning")?.stringOrEmpty()).orEmpty()
        if (content.isBlank() && reasoning.isBlank()) throw TranslationException("AI không trả về nội dung")
        return StreamedAnswer(content.ifBlank { reasoning }, reasoning)
    }

    private fun JsonElement?.stringOrEmpty(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Form-encoded POST, for endpoints that reject a JSON body. */
    suspend fun postForm(
        url: String,
        fields: List<Pair<String, String>>,
    ): String = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
        fields.forEach { (name, value) -> form.add(name, value) }
        execute(Request.Builder().url(url).post(form.build()).build(), fastClient)
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (key, value) -> builder.header(key, value) }
        execute(builder.build(), fastClient)
    }

    private suspend fun execute(request: Request, client: OkHttpClient): String = translationGate.withPermit {
        withContext(Dispatchers.IO) {
            val response = try {
                client.newCall(request).execute()
            } catch (error: Exception) {
                throw TranslationException(
                    "Không kết nối được tới máy chủ dịch: ${error.message}",
                    error,
                    transient = true,
                )
            }
            response.use { result ->
                val raw = result.body?.string().orEmpty()
                if (!result.isSuccessful) {
                    throw TranslationException(
                        messageFor(result.code, raw),
                        transient = transientFor(result.code),
                    )
                }
                return@withContext raw
            }
        }
    }

    private fun transientFor(code: Int): Boolean = code == 429 || code in 500..599

    private fun messageFor(code: Int, raw: String): String {
        val detail = runCatching {
            val element = json.parseToJsonElement(raw).jsonObject
            element["error"]?.let { error ->
                (error as? JsonObject)?.get("message")?.toString()?.trim('"')
            } ?: element["message"]?.toString()?.trim('"')
        }.getOrNull()
        return when (code) {
            401, 403 -> "API key không hợp lệ hoặc không đủ quyền (HTTP $code)" +
                (if (detail.isNullOrBlank()) "" else ": $detail")
            429 -> "Đã vượt hạn mức gọi API, thử lại sau ít phút (HTTP 429)"
            in 500..599 -> "Máy chủ dịch đang lỗi (HTTP $code)"
            else -> "Lỗi dịch HTTP $code${if (detail.isNullOrBlank()) "" else ": $detail"}"
        }
    }
}
