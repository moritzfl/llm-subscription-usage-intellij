package de.moritzf.quota.idea.common

import com.intellij.concurrency.virtualThreads.IntelliJVirtualThreads
import com.intellij.ide.ActivityTracker
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.concurrency.AppExecutorUtil
import de.moritzf.quota.claude.ClaudeResetChoice
import de.moritzf.quota.claude.ClaudeResetOutcome
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorData
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.mistral.MistralQuota
import de.moritzf.quota.shared.ProviderQuota
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Periodically fetches quota data from all registered providers and publishes updates to the IDE
 * message bus.
 */
@Service(Service.Level.APP)
class QuotaUsageService(
    providers: List<QuotaProvider> = defaultProviders(),
    private val settingsProvider: () -> QuotaSettingsState? = {
        runCatching { QuotaSettingsState.getInstance() }.getOrNull()
    },
    private val scheduler: ScheduledExecutorService =
        AppExecutorUtil.getAppScheduledExecutorService(),
    private val updatePublisher: (QuotaUsageSnapshot) -> Unit = { snapshot ->
        ApplicationManager.getApplication().invokeLater {
            val publisher =
                ApplicationManager.getApplication()
                    .messageBus
                    .syncPublisher(QuotaUsageListener.TOPIC)
            snapshot.accountEntries.forEach { (accountId, entry) ->
                val type = snapshot.accountTypes[accountId] ?: return@forEach
                publisher.onQuotaUpdated(type, entry.quota, entry.error, accountId)
            }
            ActivityTracker.getInstance().inc()
        }
    },
    scheduleOnInit: Boolean = true,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : Disposable {
    private class ProviderState(val provider: QuotaProvider) {
        @Volatile var inFlight: CompletableFuture<ProviderSnapshot>? = null
        @Volatile var refreshStart: TimeMark? = null
        @Volatile var missingReadingError: String? = null
        @Volatile var lastSuccess: Instant? = null
        var generation = 0L
        var worker: Thread? = null
        var clearError: String? = null

        fun invalidate(error: String? = null) {
            generation++
            clearError = error
            refreshStart = null
            missingReadingError = null
            lastSuccess = null
            worker?.interrupt()
            provider.clearData(error)
        }
    }

    private val lifecycleLock = Any()
    @Volatile private var disposed = false

    private val states =
        ConcurrentHashMap<String, ProviderState>().apply {
            providers.forEach { provider -> put(provider.accountId, ProviderState(provider)) }
        }
    /**
     * Sticky per-account, per-window activity baselines for "Last used" detection. Only move a
     * window baseline on significant increase (marks last-used) or significant decrease
     * (reset/decay). Sub-threshold growth must NOT move the baseline, otherwise slow usage never
     * accumulates past [MIN_USAGE_INCREASE] between polls. Windows are compared independently so
     * decay in one limit cannot cancel growth in another.
     */
    private val activityBaselines = ConcurrentHashMap<String, Map<String, Double>>()
    private var scheduled: ScheduledFuture<*>? = null

    init {
        hydrateCachedQuotas()
        if (scheduleOnInit) {
            scheduleRefresh()
        }
    }

    fun provider(type: QuotaProviderType): QuotaProvider? {
        val preferredId = settingsProvider()?.defaultAccount(type)?.id ?: type.id
        return states[preferredId]?.provider
    }

    fun providerForAccount(accountId: String): QuotaProvider? = states[accountId]?.provider

    internal fun refreshDuration(accountId: String): Duration? =
        states[accountId]?.refreshStart?.elapsedNow()

    fun getLastQuota(type: QuotaProviderType): ProviderQuota? = provider(type)?.getLastQuota()

    fun getLastQuota(accountId: String): ProviderQuota? =
        providerForAccount(accountId)?.getLastQuota()

    fun getLastError(type: QuotaProviderType): String? = provider(type)?.getLastError()

    fun getLastError(accountId: String): String? = providerForAccount(accountId)?.getLastError()

    fun getLastResponseJson(type: QuotaProviderType): String? = provider(type)?.getLastRawJson()

    fun getLastResponseJson(accountId: String): String? =
        providerForAccount(accountId)?.getLastRawJson()

    fun getResponseJsonBeforeRateLimit(accountId: String): String? =
        providerForAccount(accountId)?.getRawJsonBeforeRateLimit()

    fun getLastGoodResponseWhileRateLimited(accountId: String): String? =
        providerForAccount(accountId)?.getLastGoodRawJsonWhileRateLimited()

    /** A temporary error goes in the refresh row rather than replacing a usable reading. */
    private fun displayError(provider: QuotaProvider): String? {
        val error = provider.getLastError() ?: return null
        if (provider.isLastErrorTransient() && provider.getLastQuota() != null) {
            return null
        }
        return error
    }

    fun currentSnapshot(): QuotaUsageSnapshot {
        val accountEntries = states.mapValues { (_, state) ->
            val provider = state.provider
            val quota = provider.getLastQuota()
            val failure = state.missingReadingError
            ProviderSnapshot(
                quota,
                displayError(provider) ?: failure?.takeIf { quota == null },
                refreshError = failure ?: provider.getLastError(),
                lastSuccess = quota?.fetchedAt ?: state.lastSuccess,
            )
        }
        val accountTypes = states.mapValues { (_, state) -> state.provider.type }
        val settings = settingsProvider()
        val typeEntries =
            QuotaProviderType.entries
                .mapNotNull { type ->
                    val preferredId =
                        settings?.defaultAccount(type)?.id
                            ?: settings?.accountsOf(type)?.firstOrNull()?.id
                            ?: type.id
                    accountEntries[preferredId]?.let { type to it }
                }
                .toMap()
        return QuotaUsageSnapshot(typeEntries, accountEntries, accountTypes)
    }

    internal fun getEffectiveIndicatorData(): QuotaIndicatorData {
        val settings = settingsProvider()
        settings?.connectionOnlyAccount()?.let { account ->
            return QuotaIndicatorData(
                type = requireNotNull(account.providerType()),
                quota = null,
                error = null,
                accountId = account.id,
            )
        }
        val configured = settings?.source() ?: QuotaIndicatorSource.OPEN_AI
        val requestedType =
            configured.providerType
                ?: settings?.lastUsedSource()?.providerType
                ?: QuotaProviderType.OPEN_AI
        val quotaTypes = settings?.accounts.orEmpty().mapNotNull { it.quotaType() }
        val type =
            if (quotaTypes.isEmpty() || requestedType in quotaTypes) requestedType
            else quotaTypes.first()
        val accountId =
            when (configured) {
                QuotaIndicatorSource.LAST_USED ->
                    settings?.lastActiveAccount()?.takeIf { it.providerType() == type }?.id
                        ?: settings?.defaultAccount(type)?.id
                        ?: type.id
                else -> settings?.defaultAccount(type)?.id ?: type.id
            }
        val lastUsedWindow =
            if (configured == QuotaIndicatorSource.LAST_USED) {
                settings?.lastActiveWindow(accountId)
            } else {
                null
            }
        return indicatorData(type, accountId, lastUsedWindow)
    }

    /** One bar per provider, in Accounts order, even when its default login comes later. */
    internal fun getCompactIndicatorData(): List<QuotaIndicatorData> {
        val settings = settingsProvider() ?: return emptyList()
        return settings.accounts
            .mapNotNull { it.quotaType() }
            .distinct()
            .filter { it.id in settings.compactIndicatorProviders }
            .map { type -> indicatorData(type, settings.defaultAccount(type)?.id ?: type.id) }
    }

    private fun indicatorData(
        type: QuotaProviderType,
        accountId: String,
        lastUsedWindow: String? = null,
    ): QuotaIndicatorData {
        val accountProvider = providerForAccount(accountId)
        return QuotaIndicatorData(
            type,
            projectLastUsedWindow(type, accountProvider?.getLastQuota(), lastUsedWindow),
            accountProvider?.let(::displayError),
            accountId,
        )
    }

    private fun projectLastUsedWindow(
        type: QuotaProviderType,
        quota: ProviderQuota?,
        window: String?,
    ): ProviderQuota? {
        if (type != QuotaProviderType.MISTRAL || window == null) return quota
        val reading = quota as? MistralQuota ?: return quota
        return when (window) {
            MISTRAL_MONTHLY_WINDOW ->
                reading
                    .takeIf { it.monthlyUsage != null }
                    ?.copy(
                        includedApiUsage = null,
                        apiUsage = null,
                    ) ?: reading
            MISTRAL_INCLUDED_API_WINDOW ->
                reading.takeIf { it.includedApiUsage != null }?.copy(monthlyUsage = null) ?: reading
            else -> reading
        }
    }

    fun refreshNowAsync() {
        AppExecutorUtil.getAppExecutorService().execute(::refreshNow)
    }

    fun refreshNowBlocking() {
        refreshNow()
    }

    fun refreshAsync(type: QuotaProviderType) {
        AppExecutorUtil.getAppExecutorService().execute {
            refreshProvider(provider(type)?.accountId ?: type.id)
        }
    }

    fun refreshAsync(
        accountId: String,
        forceUpdate: Boolean = false,
    ): CompletableFuture<ProviderSnapshot?> =
        CompletableFuture.supplyAsync(
                { refreshProvider(accountId, forceUpdate) },
                AppExecutorUtil.getAppExecutorService(),
            )
            .whenComplete { _, failure ->
                if (failure != null) LOG.warn("Quota provider refresh failed", failure)
            }

    fun refreshBlocking(type: QuotaProviderType) {
        refreshProvider(provider(type)?.accountId ?: type.id)
    }

    fun refreshBlocking(accountId: String) {
        refreshProvider(accountId)
    }

    fun clearAllUsageData(openAiError: String? = null) {
        states.keys.toList().forEach { id ->
            val type = states[id]?.provider?.type
            clearUsageData(id, if (type == QuotaProviderType.OPEN_AI) openAiError else null)
        }
    }

    fun clearUsageData(type: QuotaProviderType, error: String? = null) {
        val ids = states.filter { it.value.provider.type == type }.keys
        if (ids.isEmpty()) {
            clearUsageData(type.id, error)
            return
        }
        ids.forEach { clearUsageData(it, error) }
    }

    fun clearUsageData(accountId: String, error: String? = null) =
        synchronized(lifecycleLock) {
            val state = states[accountId] ?: return@synchronized
            state.invalidate(error ?: state.provider.notConfiguredMessage)
            activityBaselines.remove(accountId)
            settingsProvider()?.setCachedQuotaJson(accountId, null)
            publishUpdate()
        }

    fun syncAccounts() =
        synchronized(lifecycleLock) {
            if (disposed) return@synchronized
            val settings = settingsProvider() ?: return@synchronized
            val accounts = settings.accounts
            if (accounts.isEmpty() && settings.settingsVersion >= 3) {
                states.values.forEach { it.invalidate() }
                states.clear()
                activityBaselines.clear()
                settings.pruneOrphanAccountData()
                publishUpdate()
                return@synchronized
            }
            if (accounts.isEmpty()) {
                return@synchronized
            }
            val desired = accounts.map { it.id }.toSet()
            val added = mutableListOf<String>()
            accounts.forEach { account ->
                if (states.containsKey(account.id)) {
                    return@forEach
                }
                val type = account.providerType() ?: return@forEach
                val provider =
                    ProviderCatalog.get(type).quotaFactory?.invoke(account) ?: return@forEach
                provider.hydrateFromCache(settings)
                states[account.id] = ProviderState(provider)
                added += account.id
            }
            states.keys
                .filter { it !in desired }
                .forEach { id ->
                    states.remove(id)?.invalidate()
                    activityBaselines.remove(id)
                }
            publishUpdate()
            added.forEach(::refreshAsync)
        }

    fun resetOpenCodeWorkspaceCache(accountId: String = QuotaProviderType.OPEN_CODE.id) {
        (providerForAccount(accountId) as? OpenCodeQuotaProvider)?.resetWorkspaceCache()
    }

    fun consumeOpenAiResetCredit(creditId: String?, accountId: String) {
        val provider = providerForAccount(accountId) as? OpenAiQuotaProvider ?: return
        provider.consumeResetCredit(creditId)
        refreshProvider(accountId, forceUpdate = true)
    }

    /** Uses one Claude reset, then refreshes, since even a refused claim may reflect new limits. */
    fun redeemClaudeReset(
        choice: ClaudeResetChoice,
        accountId: String,
    ): ClaudeResetOutcome? {
        val provider = providerForAccount(accountId) as? ClaudeQuotaProvider ?: return null
        val outcome = provider.redeemReset(choice)
        refreshProvider(accountId, forceUpdate = true)
        return outcome
    }

    fun consumeSuperGrokReset(tokenId: String?, accountId: String) {
        val provider = providerForAccount(accountId) as? SuperGrokQuotaProvider ?: return
        provider.consumeReset(tokenId)
        sleeper(SUPERGROK_RESET_PROPAGATION_MS)
        refreshProvider(accountId, forceUpdate = true)
    }

    private fun scheduleRefresh() {
        val minutes = maxOf(1, settingsProvider()?.refreshMinutes ?: 5)
        scheduled =
            scheduler.scheduleWithFixedDelay(::refreshNow, 0, minutes.toLong(), TimeUnit.MINUTES)
    }

    private fun hydrateCachedQuotas() {
        val settings = settingsProvider() ?: return
        states.values.forEach { it.provider.hydrateFromCache(settings) }
    }

    @Suppress("UnstableApiUsage")
    private fun refreshNow() {
        val futures =
            states.keys.map { accountId ->
                CompletableFuture.runAsync(
                    {
                        runCatching { refreshProvider(accountId) }
                            .onFailure { LOG.warn("Quota provider refresh failed", it) }
                    },
                    { command -> IntelliJVirtualThreads.ofVirtual().start(command) },
                )
            }
        futures.forEach { future -> runCatching { future.join() } }
    }

    private fun refreshProvider(
        accountId: String,
        forceUpdate: Boolean = false,
    ): ProviderSnapshot? {
        while (true) {
            val state = states[accountId] ?: return null
            val ownedFuture: CompletableFuture<ProviderSnapshot>?
            val waitFuture: CompletableFuture<ProviderSnapshot>?
            val generation: Long
            synchronized(lifecycleLock) {
                if (disposed || states[accountId] !== state) return null
                generation = state.generation
                val existing = state.inFlight
                if (existing != null) {
                    ownedFuture = null
                    waitFuture = existing
                } else {
                    val created = CompletableFuture<ProviderSnapshot>()
                    state.inFlight = created
                    state.refreshStart = TimeSource.Monotonic.markNow()
                    state.worker = Thread.currentThread()
                    ownedFuture = created
                    waitFuture = null
                }
            }
            if (waitFuture != null) {
                val result = runCatching { waitFuture.get() }
                if (!forceUpdate) return result.getOrNull()
                continue
            }
            val future = ownedFuture ?: return null

            try {
                val provider = state.provider
                val previous = provider.getLastQuota()
                val previousTime = previous?.fetchedAt
                val settings = settingsProvider()
                if (forceUpdate) {
                    when (provider) {
                        is SuperGrokQuotaProvider -> provider.refresh(forceUpdate = true)
                        is OpenAiQuotaProvider -> provider.refresh(forceUpdate = true)
                        else -> provider.refresh()
                    }
                } else {
                    provider.refresh()
                }
                synchronized(lifecycleLock) {
                    if (disposed || states[accountId] !== state || state.generation != generation) {
                        provider.clearData(state.clearError)
                        future.complete(ProviderSnapshot(null, state.clearError))
                        return null
                    }
                    val quota = provider.getLastQuota()
                    val error = provider.getLastError()?.takeIf(String::isNotBlank)
                    // SuperGrok can retain its previous reading on an incomplete response. The
                    // same percentage in a new reading is still a successful refresh.
                    val retained =
                        quota == null || (quota === previous && quota.fetchedAt == previousTime)
                    state.missingReadingError =
                        if (retained && error == null) QuotaBundle.message("quota.refresh.noUpdate")
                        else null
                    val refreshError = error ?: state.missingReadingError
                    if (quota != null && refreshError == null) {
                        noteActivity(accountId, provider, settings)
                        settings?.let(provider::persistToCache)
                        if (!AccountResolver.isHardStop(quota)) {
                            AccountResolver.clearRateLimited(accountId)
                        }
                        state.lastSuccess = quota.fetchedAt ?: Clock.System.now()
                    } else {
                        // Some CLI providers drop the reading on failure, even after a success.
                        state.lastSuccess = previousTime ?: state.lastSuccess
                    }
                    // Manual refresh feedback needs the real error even for a cached reading.
                    val result =
                        ProviderSnapshot(quota, refreshError, lastSuccess = state.lastSuccess)
                    state.refreshStart = null
                    publishUpdate()
                    future.complete(result)
                    return result
                }
            } catch (exception: Exception) {
                future.completeExceptionally(exception)
                exception.rethrowIfCancellation()
                synchronized(lifecycleLock) {
                    if (
                        state.refreshStart != null &&
                            !disposed &&
                            states[accountId] === state &&
                            state.generation == generation
                    ) {
                        state.refreshStart = null
                        state.missingReadingError = QuotaBundle.message("quota.refresh.failed")
                        publishUpdate()
                    }
                }
                throw exception
            } finally {
                synchronized(lifecycleLock) {
                    if (state.inFlight === future) {
                        state.inFlight = null
                        state.refreshStart = null
                        state.worker = null
                    }
                }
            }
        }
    }

    private fun noteActivity(
        accountId: String,
        provider: QuotaProvider,
        settings: QuotaSettingsState?,
    ) {
        if (settings == null) return
        val current = provider.currentActivityWindows()
        if (current.isEmpty()) {
            // A gap must not compare the next reading with stale pre-gap baselines.
            activityBaselines[accountId] = emptyMap()
            return
        }

        val previous =
            activityBaselines[accountId]
                ?: provider.cachedActivityWindows(settings).takeIf { it.isNotEmpty() }
        if (previous == null) {
            activityBaselines[accountId] = current
            return
        }

        var lastIncreasedWindow: String? = null
        val increasedMistralAllowances = mutableSetOf<String>()
        val nextBaseline = LinkedHashMap<String, Double>(current.size)
        for ((name, newValue) in current) {
            val oldValue = previous[name]
            if (oldValue == null) {
                // New window appeared — seed only; a mid-life appearance at a high
                // value is not proof of a fresh request from this poll cycle.
                nextBaseline[name] = newValue
                continue
            }
            val delta = newValue - oldValue
            when {
                delta >= MIN_USAGE_INCREASE -> {
                    lastIncreasedWindow = name
                    if (
                        provider.type == QuotaProviderType.MISTRAL &&
                            (name == MISTRAL_MONTHLY_WINDOW || name == MISTRAL_INCLUDED_API_WINDOW)
                    ) {
                        increasedMistralAllowances += name
                    }
                    nextBaseline[name] = newValue
                }
                delta <= -MIN_USAGE_INCREASE -> {
                    // Window reset or natural decay — drop baseline so later growth counts.
                    nextBaseline[name] = newValue
                }
                else -> {
                    // Sub-threshold change: keep old baseline so slow growth accumulates.
                    nextBaseline[name] = oldValue
                }
            }
        }
        // Drop baselines for windows that disappeared from the payload.
        activityBaselines[accountId] = nextBaseline
        when {
            provider.type != QuotaProviderType.MISTRAL -> {
                if (lastIncreasedWindow != null) settings.setLastActiveAccount(accountId)
            }
            increasedMistralAllowances.size == 1 -> {
                settings.setLastActiveAccount(accountId, increasedMistralAllowances.first())
            }
            lastIncreasedWindow != null -> {
                // Per-minute activity cannot erase the allowance choice. If both allowances grew
                // in one poll there is no ordering information, so preserve the previous choice.
                settings.setLastActiveAccount(accountId)
            }
        }
    }

    private fun publishUpdate() {
        updatePublisher(currentSnapshot())
    }

    override fun dispose() =
        synchronized(lifecycleLock) {
            disposed = true
            states.values.forEach { it.invalidate() }
            scheduled?.cancel(true)
            scheduled = null
        }

    companion object {
        private val LOG = Logger.getInstance(QuotaUsageService::class.java)
        internal const val MIN_USAGE_INCREASE = 0.005
        private const val MISTRAL_MONTHLY_WINDOW = "monthly"
        private const val MISTRAL_INCLUDED_API_WINDOW = "includedApi"
        private const val SUPERGROK_RESET_PROPAGATION_MS = 2_000L

        @JvmStatic
        fun getInstance(): QuotaUsageService {
            return ApplicationManager.getApplication().getService(QuotaUsageService::class.java)
        }

        private fun defaultProviders(): List<QuotaProvider> {
            val settings = runCatching { QuotaSettingsState.getInstance() }.getOrNull()
            val accounts = settings?.accounts.orEmpty()
            if (accounts.isNotEmpty()) {
                return ProviderCatalog.createAccountProviders(accounts)
            }
            if (settings != null && settings.settingsVersion >= 3) {
                return emptyList()
            }
            return ProviderCatalog.createQuotaProviders()
        }
    }
}
