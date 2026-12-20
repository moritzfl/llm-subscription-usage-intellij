package de.moritzf.proxy.fim

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

class FimPayloadTest {
    @Test
    fun includesServiceTierOnlyWhenPriorityRequested() {
        val fim = FimContext(FimSchema.QWEN, prefix = "fun add() {\n    ", suffix = "\n}")
        val off =
            FimPayload.chatBody(
                "sg-grok-4.6",
                fim,
                64,
                stream = true,
                priorityTier = false,
                reasoningEffort = "low",
            )
        val on =
            FimPayload.chatBody(
                "sg-grok-4.6",
                fim,
                64,
                stream = true,
                priorityTier = true,
                reasoningEffort = "low",
            )
        val mistral = FimPayload.chatBody("mi-mistral-small-latest", fim, 64, stream = false)

        assertNull(off["service_tier"])
        assertEquals(
            CompletionsConfig.SERVICE_TIER_PRIORITY,
            on["service_tier"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals("low", (on["reasoning_effort"] as JsonPrimitive).content)
        assertNull(mistral["reasoning_effort"])
        assertEquals(
            ChatFimPromptBuilder.PROMPT_CACHE_KEY,
            off["prompt_cache_key"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals(2, (off["messages"] as JsonArray).size)
    }

    @Test
    fun nativeBodyPreservesPrefixAndSuffixWhitespace() {
        val fim =
            FimContext(
                FimSchema.QWEN,
                prefix = "fun add(a: Int, b: Int): Int {\n    return ",
                suffix = "\n}\n",
            )
        val body = FimPayload.nativeBody("mi-codestral-latest", fim, 48, stream = false)

        assertEquals(
            "fun add(a: Int, b: Int): Int {\n    return ",
            body["prompt"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals("\n}\n", body["suffix"]?.jsonPrimitive?.contentOrNull)
        assertEquals("48", body["max_tokens"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun decodesNativeTextChatMessagesAndOllamaResponses() {
        assertEquals(
            "a + b",
            FimPayload.chatDeltaContent("""{"choices":[{"text":"a + b"}]}"""),
        )
        assertEquals(
            "a + b",
            FimPayload.chatDeltaContent(
                """{"choices":[{"message":{"content":"a + b"}}]}""",
            ),
        )
        assertEquals("a + b", FimPayload.chatDeltaContent("""{"response":"a + b"}"""))
    }

    @Test
    fun chatMessageContentIgnoresNonJsonBody() {
        assertEquals("", FimPayload.chatMessageContent("<html>error</html>"))
    }
}
