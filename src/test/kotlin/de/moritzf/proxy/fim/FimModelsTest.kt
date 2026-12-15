package de.moritzf.proxy.fim

import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FimModelsTest {
    @Test
    fun claudeChatBridgesAreEligibleButUnadaptedMessagesRoutesAreNot() {
        for ((localId, providerId) in
            listOf("gh-claude-sonnet-4.6" to "github", "oc-go-claude-haiku-5-5" to "opencode")) {
            val bridged =
                model(localId, providerId)
                    .copy(
                        supportedRoutes =
                            setOf(
                                SubscriptionProxyRoute.CHAT_COMPLETIONS,
                                SubscriptionProxyRoute.ANTHROPIC_MESSAGES,
                            ),
                    )
            assertTrue(FimModels.isEligible(bridged), localId)
            assertFalse(FimModels.isNativeFimId(bridged), localId)
            assertFalse(
                FimModels.isEligible(
                    bridged.copy(
                        supportedRoutes = setOf(SubscriptionProxyRoute.ANTHROPIC_MESSAGES),
                    ),
                ),
            )
            assertFalse(FimModels.isEligible(bridged.copy(supportedRoutes = emptySet())))
        }
    }

    @Test
    fun nativeFimIdsAreCodestralAndFimNotChatOrAudio() {
        assertTrue(FimModels.isNativeFimId("mi-codestral-latest"))
        assertTrue(FimModels.isNativeFimId("mistral-code-fim-latest"))
        assertTrue(FimModels.isNativeFimId("codestral-latest"))
        assertFalse(FimModels.isNativeFimId("qwen2.5-coder"))
        assertFalse(FimModels.isNativeFimId("mistral-small-latest"))
        assertFalse(FimModels.isNativeFimId("voxtral-mini-tts-2603"))
        assertFalse(FimModels.isNativeFimId("codestral-embed"))
        assertFalse(FimModels.isNativeFimId(model("sg-grok-4.6", "supergrok")))
        assertFalse(
            FimModels.isNativeFimId(model("api-custom/codestral-latest", "openai-compatible")),
        )
        assertTrue(
            FimModels.isNativeFimId(
                model("mi-codestral-latest", "mistral")
                    .copy(supportedRoutes = setOf(SubscriptionProxyRoute.FIM_COMPLETIONS)),
            ),
        )
    }

    @Test
    fun priorityTierOnlyForGrokAndCodex() {
        assertTrue(FimModels.supportsPriorityTier("sg-grok-4.6", "supergrok"))
        assertTrue(FimModels.supportsPriorityTier("oa-gpt-5.6-luna", "openai"))
        assertTrue(FimModels.supportsPriorityTier("sg-grok-4.6"))
        assertTrue(FimModels.supportsPriorityTier("oa-gpt-5.5"))
        assertFalse(FimModels.supportsPriorityTier("mi-codestral-latest", "mistral"))
        assertFalse(FimModels.supportsPriorityTier("ol-glm-5.3", "ollama"))
        assertTrue(FimModels.supportsPriorityTier(model("sg-grok-4", "supergrok")))
        assertFalse(FimModels.supportsPriorityTier(model("mi-codestral-latest", "mistral")))
    }

    @Test
    fun fimReasoningEffortUsesTheLeastReasoningEachModelAccepts() {
        assertEquals("low", FimModels.fimReasoningEffort("sg-grok-4.6", "grok-4.6", "supergrok"))
        assertEquals("low", FimModels.fimReasoningEffort("oa-gpt-6-astra", "gpt-6-astra", "openai"))
        assertEquals(
            "low",
            FimModels.fimReasoningEffort("oa-gpt-6.3-astra", "gpt-6.3-astra", "openai"),
        )
        assertEquals("low", FimModels.fimReasoningEffort("oa-gpt-6.2-sol", "gpt-6.2-sol", "openai"))
        assertEquals("none", FimModels.fimReasoningEffort("oa-gpt-6-sol", "gpt-6-sol", "openai"))
        assertEquals("none", FimModels.fimReasoningEffort("oa-gpt-6-luna", "gpt-6-luna", "openai"))
        assertEquals("low", FimModels.fimReasoningEffort("oa-gpt-5.6-sol", "gpt-5.6-sol", "openai"))
        assertNull(
            FimModels.fimReasoningEffort(
                "sg-grok-4.20-0309-non-reasoning",
                "grok-4.20-0309-non-reasoning",
                "supergrok",
            ),
        )
        assertNull(
            FimModels.fimReasoningEffort(
                "mi-mistral-small-latest",
                "mistral-small-latest",
                "mistral",
            ),
        )
        assertEquals(
            "none",
            FimModels.fimReasoningEffort("ol-deepseek-v4.1-flash", "deepseek-v4.1-flash", "ollama"),
        )
        assertEquals(
            "none",
            FimModels.fimReasoningEffort(
                "ol-deepseek-v4-pro:0813",
                "deepseek-v4-pro:0813",
                "ollama",
            ),
        )
        assertEquals("none", FimModels.fimReasoningEffort("ol-kimi-k3", "kimi-k3", "ollama"))
        assertNull(
            FimModels.fimReasoningEffort("ol-kimi-k3", "kimi-k3", "ollama", emptyList()),
            "a model that takes no reasoning gets none",
        )
        assertEquals("low", FimModels.fimReasoningEffort("ol-glm-5.3", "glm-5.3", "ollama"))
        assertEquals(
            "low",
            FimModels.fimReasoningEffort("oc-claude-sonnet-4-6", "claude-sonnet-4-6", "opencode"),
        )
        assertNull(
            FimModels.fimReasoningEffort(
                "api-custom/deepseek-v4",
                "deepseek-v4",
                "openai-compatible",
            ),
        )
    }

    @Test
    fun nativeCompletionRoutesAreProviderScoped() {
        val ollama = model("ol-deepseek-v4.1-flash", "ollama")
        assertTrue(
            FimModels.isNativeFimId(
                ollama.copy(
                    supportedRoutes = ollama.supportedRoutes + SubscriptionProxyRoute.COMPLETIONS,
                ),
            ),
        )
        assertFalse(FimModels.isNativeFimId(ollama))
        assertFalse(FimModels.isNativeFimId(model("oc-go-deepseek-v4.1-flash", "opencode")))
        assertFalse(FimModels.isNativeFimId("deepseek-v4.1-flash"))
    }

    private fun model(localId: String, providerId: String): SubscriptionProxyModel {
        return SubscriptionProxyModel(
            localId = localId,
            upstreamId = localId.substringAfter("-"),
            providerId = providerId,
            providerName = providerId,
            litellmProvider = providerId,
            supportedRoutes = setOf(SubscriptionProxyRoute.CHAT_COMPLETIONS),
        )
    }
}
