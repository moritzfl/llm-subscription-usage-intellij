package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaProviderType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsApplyCoordinatorTest {
    @Test
    fun additionalJetBrainsAccountsDefaultToBuiltInLoginWhenCliIsAlreadyUsed() {
        val state = QuotaSettingsState()
        val first = state.addAccount(QuotaProviderType.JETBRAINS)
        val second = state.addAccount(QuotaProviderType.JETBRAINS)
        val third = state.addAccount(QuotaProviderType.JETBRAINS)
        assertTrue(first.jetBrainsUsesCli())
        assertFalse(second.jetBrainsUsesCli())
        assertFalse(third.jetBrainsUsesCli())
        QuotaSettingsDraft.from(state).validate()
    }

    @Test
    fun jetBrainsMethodSwitchInvalidatesWithoutDeletingLoginAndRejectsDuplicateCli() {
        val state =
            QuotaSettingsState().apply {
                accounts = mutableListOf(ProviderAccount("j", "jetbrains", "JetBrains"))
            }
        val events = mutableListOf<String>()
        val draft = QuotaSettingsDraft.from(state)
        draft.accounts.single().setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, "login")
        coordinator(state, events).apply(draft)
        assertEquals(listOf("sync", "clear:j", "refresh:j", "publish"), events)
        events.clear()
        val invalid = QuotaSettingsDraft.from(state)
        invalid.accounts.single().setExtra(ProviderAccount.EXTRA_JETBRAINS_METHOD, null)
        val second = ProviderAccount("k", "jetbrains", "Second")
        assertFailsWith<IllegalArgumentException> {
            coordinator(state, events).apply(invalid.copy(accounts = invalid.accounts + second))
        }
        assertTrue(events.isEmpty())
        assertEquals("login", state.accounts.single().extra(ProviderAccount.EXTRA_JETBRAINS_METHOD))
    }

    @Test
    fun compatibleValidationPrecedesSecretWritesAndRemovalClearsOnlyRemovedAccount() {
        val row =
            ProviderAccount("api", "openai-compatible", "Custom").apply {
                setExtra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL, "https://example.com/v1")
            }
        val state = QuotaSettingsState().apply { accounts = mutableListOf(row) }
        val invalid =
            QuotaSettingsDraft.from(state).also {
                it.accounts
                    .single()
                    .setExtra(
                        ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
                        "https://example.com/v1/models",
                    )
            }
        val events = mutableListOf<String>()
        val coordinator = coordinator(state, events)
        assertFailsWith<IllegalArgumentException> {
            coordinator.apply(
                invalid,
                credentialsChanged = true,
                saveCredentials = { events += "save" },
            )
        }
        assertTrue(events.isEmpty())
        assertEquals(
            "https://example.com/v1",
            state.accounts.single().extra(ProviderAccount.EXTRA_COMPATIBLE_BASE_URL),
        )
        coordinator.apply(
            QuotaSettingsDraft.from(state),
            credentialsChanged = true,
            saveCredentials = { events += "save" },
        )
        assertEquals(listOf("save", "sync", "publish"), events)
        events.clear()
        coordinator.apply(QuotaSettingsDraft.from(state).copy(accounts = emptyList()))
        assertEquals(listOf("delete:api", "clear:api", "sync", "publish"), events)
        assertTrue(state.accounts.isEmpty())
    }

    @Test
    fun settingsEventReloadsEachServiceExactlyOnce() {
        val calls = mutableListOf<String>()
        SettingsServicesListener({ calls += "proxy" }, { calls += "mcp" }).onSettingsChanged()
        assertEquals(listOf("proxy", "mcp"), calls)
    }

    @Test
    fun applyPublishesOnceAndPreservesConcurrentQuotaUpdates() {
        val state =
            QuotaSettingsState().apply {
                accounts = mutableListOf(ProviderAccount("a", "openai", "A"))
            }
        val draft = QuotaSettingsDraft.from(state).copy(proxyEnabled = true)
        state.storeQuotaSnapshot("a", "new quota")
        val events = mutableListOf<String>()
        val coordinator = coordinator(state, events)
        assertTrue(coordinator.apply(draft))
        assertEquals(listOf("sync", "publish"), events)
        assertEquals("new quota", state.cachedQuotaJson("a"))
        events.clear()
        assertFalse(coordinator.apply(QuotaSettingsDraft.from(state)))
        assertTrue(events.isEmpty())
    }

    @Test
    fun remainingQuotaChangeCommitsAndPublishesExactlyOnce() {
        val state = QuotaSettingsState()
        val events = mutableListOf<String>()
        val coordinator = coordinator(state, events)
        val draft = QuotaSettingsDraft.from(state).copy(showRemainingQuota = true)

        assertTrue(coordinator.apply(draft))
        assertTrue(state.showRemainingQuota)
        assertEquals(listOf("sync", "publish"), events)

        events.clear()
        assertFalse(coordinator.apply(QuotaSettingsDraft.from(state)))
        assertTrue(events.isEmpty())
    }

    @Test
    fun invalidDraftHasNoSideEffectsAndResetDiscardsEdits() {
        val state =
            QuotaSettingsState().apply {
                accounts = mutableListOf(ProviderAccount("a", "openai", "A"))
            }
        val original = QuotaSettingsDraft.from(state)
        val draft = QuotaSettingsDraft.from(state)
        draft.accounts.single().name = ""
        val events = mutableListOf<String>()
        assertFailsWith<IllegalArgumentException> { coordinator(state, events).apply(draft) }
        assertEquals(original, QuotaSettingsDraft.from(state))
        assertTrue(events.isEmpty())
    }

    @Test
    fun passwordSafeWorkRunsThroughTheRunnerOutsideTheStateLock() {
        val state =
            QuotaSettingsState().apply {
                accounts =
                    mutableListOf(
                        ProviderAccount("a", "zai", "A"),
                        ProviderAccount("b", "zai", "B"),
                    )
            }
        val events = mutableListOf<String>()
        val coordinator =
            SettingsApplyCoordinator(
                state,
                clearSecrets = { events += "delete:${it.id} locked=${Thread.holdsLock(state)}" },
                runSecrets = {
                    events += "runner"
                    it()
                },
                syncAccounts = {},
                clearUsage = {},
                refresh = {},
                publish = {},
            )
        val draft = QuotaSettingsDraft.from(state).let { it.copy(accounts = it.accounts.take(1)) }
        coordinator.apply(
            draft,
            credentialsChanged = true,
            saveCredentials = { events += "save locked=${Thread.holdsLock(state)}" },
        )
        assertEquals(listOf("runner", "save locked=false", "delete:b locked=false"), events)

        events.clear()
        coordinator.apply(QuotaSettingsDraft.from(state).copy(proxyEnabled = true))
        assertTrue(events.isEmpty(), "no progress dialog without Password Safe work")
    }

    @Test
    fun anInvalidOllamaResetIsAnApplyErrorNotAnAccountSwitchError() {
        val state =
            QuotaSettingsState().apply {
                accounts = mutableListOf(ProviderAccount("o", "ollama", "Ollama"))
            }
        val draft = QuotaSettingsDraft.from(state)
        val account = draft.accounts.single()
        // The panel keeps unparseable text in the draft instead of throwing.
        account.setExtra(ProviderAccount.EXTRA_OLLAMA_MONTHLY_RESET, "next tuesday")
        val failure =
            assertFailsWith<InvalidAccountSettings> {
                coordinator(state, mutableListOf()).apply(draft)
            }
        assertEquals(account.id, failure.accountId)
        assertTrue(failure.message.orEmpty().contains("monthly reset"))
        assertTrue(failure.message.orEmpty().contains("ISO-8601 UTC"))
        assertTrue(state.accounts.single().extras.isEmpty())

        account.setExtra(ProviderAccount.EXTRA_OLLAMA_MONTHLY_RESET, "2026-10-02T18:08:50Z")
        assertTrue(coordinator(state, mutableListOf()).apply(draft))
    }

    @Test
    fun removalAndProviderChangesAreHandledOutsideUi() {
        val state =
            QuotaSettingsState().apply {
                accounts =
                    mutableListOf(
                        ProviderAccount("a", "azure", "Azure"),
                        ProviderAccount("b", "openai", "B"),
                    )
            }
        val draft =
            QuotaSettingsDraft.from(state).let {
                it.copy(
                    accounts =
                        listOf(
                            it.accounts.first().apply {
                                setExtra(
                                    ProviderAccount.EXTRA_AZURE_ENDPOINT,
                                    "https://example.com",
                                )
                            },
                        ),
                )
            }
        val events = mutableListOf<String>()
        coordinator(state, events).apply(draft)
        assertEquals(
            listOf("delete:b", "clear:b", "sync", "clear:a", "refresh:a", "publish"),
            events,
        )
    }

    private fun coordinator(state: QuotaSettingsState, events: MutableList<String>) =
        SettingsApplyCoordinator(
            state,
            clearSecrets = { events += "delete:${it.id}" },
            syncAccounts = { events += "sync" },
            clearUsage = { events += "clear:$it" },
            refresh = { events += "refresh:$it" },
            publish = { events += "publish" },
        )
}
