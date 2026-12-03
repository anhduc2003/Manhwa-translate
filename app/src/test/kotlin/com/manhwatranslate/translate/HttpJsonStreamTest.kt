package com.manhwatranslate.translate

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HttpJsonStreamTest {

    private fun sse(vararg frames: String): String = frames.joinToString("") { "data: $it\n\n" }

    @Test
    fun `assembles the answer from event-stream frames and reports every step`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sse(
                        """{"choices":[{"delta":{"content":"Khung 1 "}}]}""",
                        """{"choices":[{"delta":{"content":"đã được "}}]}""",
                        """{"choices":[{"delta":{"content":"nới ra."}}]}""",
                        "[DONE]",
                    ),
                ),
        )
        server.start()
        val seen = mutableListOf<String>()
        try {
            val answer = HttpJson.streamAi(
                url = server.url("/chat/completions").toString(),
                body = "{}",
                onDelta = { seen += it },
            )
            assertEquals("Khung 1 đã được nới ra.", answer.content)
            assertEquals(listOf("Khung 1 ", "Khung 1 đã được ", "Khung 1 đã được nới ra."), seen)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a separate reasoning field is kept out of the visible answer`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sse(
                        """{"choices":[{"delta":{"reasoning_content":"cân nhắc"}}]}""",
                        """{"choices":[{"delta":{"content":"Xong."}}]}""",
                        "[DONE]",
                    ),
                ),
        )
        server.start()
        try {
            val answer = HttpJson.streamAi(
                url = server.url("/chat/completions").toString(),
                body = "{}",
                onDelta = {},
            )
            assertEquals("Xong.", answer.content)
            assertEquals("cân nhắc", answer.reasoning)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a provider that ignores stream true still answers from one json body`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"content":"Một câu trả lời trọn vẹn."}}]}"""),
        )
        server.start()
        val seen = mutableListOf<String>()
        try {
            val answer = HttpJson.streamAi(
                url = server.url("/chat/completions").toString(),
                body = "{}",
                onDelta = { seen += it },
            )
            assertEquals("Một câu trả lời trọn vẹn.", answer.content)
            assertEquals(listOf("Một câu trả lời trọn vẹn."), seen)
        } finally {
            server.shutdown()
        }
    }
}
