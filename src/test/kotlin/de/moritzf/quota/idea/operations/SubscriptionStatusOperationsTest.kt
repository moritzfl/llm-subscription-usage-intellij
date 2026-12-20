package de.moritzf.quota.idea.operations

import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.mock.MockApplication
import com.intellij.openapi.util.Disposer
import de.moritzf.quota.idea.MemoryPasswordSafe
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.minimax.MiniMaxApiKeyStore
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.mistral.MistralSessionCookieStore
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.shared.JsonSupport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SubscriptionStatusOperationsTest {
    @Test
    fun miniMaxCreditsLoginAloneDoesNotConfigureInference() {
        withSettings { settings ->
            val type = QuotaProviderType.MINIMAX
            val account =
                settings.addAccount(type).apply {
                    id = ProviderAccount.newId()
                    setExtra(ProviderAccount.EXTRA_VISION_MODEL, "vision")
                }
            val descriptor = ProviderCatalog.get(type).copy(isQuotaConfiguredForAccount = { true })
            val operations = SubscriptionOperations()
            fun status(capability: AccountCapability) =
                operations.accountStatus(
                    account.id,
                    type,
                    "Test",
                    "Test",
                    true,
                    false,
                    descriptor,
                    capability,
                    null,
                )
            val capabilities =
                listOf(
                    AccountCapability.IMAGE_GENERATION,
                    AccountCapability.SPEECH_TO_TEXT,
                    AccountCapability.TEXT_TO_SPEECH,
                    AccountCapability.LIST_VOICES,
                    AccountCapability.VISION,
                    AccountCapability.PROXY,
                    AccountCapability.WEB_SEARCH,
                )
            assertEquals(true, status(AccountCapability.QUOTA).operationConfigured)
            for (capability in capabilities) {
                val result = status(capability)
                assertEquals(false, result.operationConfigured, capability.name)
                assertFalse(
                    result.imageGenerationAvailable ||
                        result.textToSpeechAvailable ||
                        result.visionAvailable,
                )
                assertNull(result.quotaAvailable)
            }
            MiniMaxApiKeyStore.forAccount(account.id).save("test-key")
            for (capability in capabilities) {
                assertEquals(true, status(capability).operationConfigured, capability.name)
            }
            account.setExtra(ProviderAccount.EXTRA_VISION_MODEL, "-")
            assertEquals(false, status(AccountCapability.VISION).operationConfigured)
            assertEquals(false, status(AccountCapability.IMAGE_EDIT).operationConfigured)
        }
    }

    @Test
    fun requestedOperationChecksEachLoginWithoutImplyingQuotaOrEntitlement() {
        withSettings { settings ->
            fun add() =
                settings.addAccount(QuotaProviderType.MISTRAL).apply {
                    id = ProviderAccount.newId()
                }
            val session = add()
            val audio = add()
            MistralSessionCookieStore.forAccount(session.id).save("test-session")
            MistralApiKeyStore.forAccount(audio.id).save("test-key")
            val operations = SubscriptionOperations()
            fun statuses(capability: AccountCapability?) =
                JsonSupport.json
                    .parseToJsonElement(operations.subscription_tools_status(capability))
                    .jsonObject
                    .getValue("accounts")
                    .jsonArray
                    .map { it.jsonObject }
            for (capability in listOf(AccountCapability.LIST_VOICES, AccountCapability.PROXY)) {
                val rows = statuses(capability)
                assertEquals(
                    listOf("false", "true"),
                    rows.map { it.getValue("operation_configured").jsonPrimitive.content },
                )
                assertEquals(
                    listOf("true", "false"),
                    rows.map { it.getValue("quota_configured").jsonPrimitive.content },
                )
                assertTrue(rows.none { "reason" in it || "quota_available" in it })
            }
            assertTrue(statuses(null).none { "operation_configured" in it })
        }
    }

    private fun withSettings(test: (QuotaSettingsState) -> Unit) {
        val disposable = Disposer.newDisposable()
        val app = MockApplication.setUp(disposable)
        val settings = QuotaSettingsState()
        app.registerService(QuotaSettingsState::class.java, settings)
        app.registerService(PasswordSafe::class.java, MemoryPasswordSafe())
        try {
            test(settings)
        } finally {
            Disposer.dispose(disposable)
        }
    }
}
