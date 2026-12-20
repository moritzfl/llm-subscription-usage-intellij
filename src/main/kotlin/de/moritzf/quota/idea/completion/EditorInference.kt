package de.moritzf.quota.idea.completion

import com.intellij.openapi.progress.ProcessCanceledException
import de.moritzf.proxy.fim.CompletionsGuard
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.GuardDecision
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.completion.CompletionUpdate.Issue
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.OperationQuota
import de.moritzf.quota.shared.ProviderQuota
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Only insertions and fixed diagnostics cross into the editor. Provider errors can echo code. */
internal sealed interface CompletionUpdate {
    class Insert(val text: String) : CompletionUpdate

    enum class Issue : CompletionUpdate {
        LIMIT,
        QUOTA,
        AUTH,
        TIMEOUT,
        EMPTY,
        FAILED,
    }
}

/** Applies editor-only request limits. The application service owns cancellation and caching. */
internal class EditorInference(
    private val catalog: suspend (CompletionProfile) -> SubscriptionModelCatalog,
    private val cachedQuota: (String) -> ProviderQuota?,
    private val guard: CompletionsGuard = CompletionsGuard(),
) {
    suspend fun request(
        profile: CompletionProfile,
        preferences: InlinePreferences,
        context: FimContext,
        manual: Boolean,
        pacing: CompletionPacing,
        canSend: suspend () -> Boolean,
        onPartial: (String) -> Unit,
    ): CompletionUpdate {
        val config = profile.config()
        val key = profile.accountId
        if (!manual && AccountResolver.isRateLimited(key)) return Issue.QUOTA
        return try {
            withTimeoutOrNull(config.timeoutMillis) {
                val fim =
                    DirectFim(
                        catalog(profile),
                        config,
                        CompletionTarget.Editor(profile.format, preferences),
                    )
                if (
                    !manual &&
                        OperationQuota.blocksAutomaticCompletion(
                            cachedQuota(key),
                            fim.model.upstreamId,
                            fim.route,
                        )
                )
                    return@withTimeoutOrNull Issue.QUOTA
                if (!canSend()) throw CancellationException("Completion context changed")
                val decision =
                    guard.tryStart(
                        key,
                        if (manual) config.copy(minIntervalMillis = 0) else config,
                        job = null,
                        coalesce = false,
                    )
                if (decision is GuardDecision.Skip) {
                    return@withTimeoutOrNull if (decision.reason == "circuit-open") Issue.QUOTA
                    else Issue.LIMIT
                }
                val start = System.nanoTime()
                val result = fim.complete(context, onPartial)
                when (result.status) {
                    429 -> {
                        guard.noteQuotaError(key)
                        AccountResolver.markRateLimited(key)
                        Issue.QUOTA
                    }
                    401,
                    403 -> Issue.AUTH
                    408,
                    504 -> Issue.TIMEOUT
                    in 200..299 -> {
                        guard.noteSuccess(key)
                        pacing.observe((System.nanoTime() - start) / 1_000_000)
                        if (result.text.isBlank()) Issue.EMPTY
                        else CompletionUpdate.Insert(result.text)
                    }
                    else -> Issue.FAILED
                }
            } ?: Issue.TIMEOUT
        } catch (cancelled: ProcessCanceledException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            failure.rethrowIfCancellation()
            Issue.FAILED
        }
    }
}
