package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionSanitizer
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.CompletionsGuard
import de.moritzf.proxy.fim.CompletionsRequest
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.fim.FimPayload
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyRequest
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.proxy.subscription.callDirect
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.settings.InlinePreferences
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A proxy preview uses only advertised routes. Editor previews use the actual editor policy. */
internal sealed interface CompletionTarget {
    data object Proxy : CompletionTarget

    data class Editor(
        val format: CompletionFormat = CompletionFormat.AUTO,
        val preferences: InlinePreferences = InlinePreferences(),
    ) : CompletionTarget
}

internal data class FimResult(val status: Int, val text: String, val detail: String)

/** Both preview and editor use this path for model selection, streaming and final insertion. */
internal class DirectFim(
    catalog: SubscriptionModelCatalog,
    private val config: CompletionsConfig,
    private val target: CompletionTarget = CompletionTarget.Editor(),
) {
    val model =
        FimModels.resolve(catalog, config.modelLocalId)
            ?: error(message("modelTest.completion.unavailable"))
    private val format =
        when (target) {
            CompletionTarget.Proxy ->
                if (FimModels.isNativeFimId(model)) CompletionFormat.PREFIX_SUFFIX
                else CompletionFormat.CHAT
            is CompletionTarget.Editor -> target.format.resolve(model)
        }
    val route =
        if (format == CompletionFormat.CHAT) SubscriptionProxyRoute.CHAT_COMPLETIONS
        else SubscriptionProxyRoute.COMPLETIONS

    init {
        require(FimModels.isEligible(model)) { message("modelTest.completion.ineligible") }
        require(
            CompletionFormat.isCustom(model) || format == CompletionFormat.AUTO.resolve(model),
        ) {
            message("modelTest.completion.ineligible")
        }
    }

    private val provider =
        checkNotNull(catalog.providerFor(model)) {
            message("modelTest.completion.configureAccount")
        }

    suspend fun complete(context: FimContext, onLines: ((String) -> Unit)? = null): FimResult {
        currentCoroutineContext().ensureActive()
        val request = prepare(context, onLines != null)
        val stream = FimStream(request, context, target, onLines)
        val job = currentCoroutineContext()
        val response =
            try {
                provider.callDirect(
                    request.upstream,
                    if (onLines == null) null
                    else
                        { data ->
                            job.ensureActive()
                            stream.event(data)
                        },
                )
            } catch (failure: Exception) {
                failure.rethrowIfCancellation()
                throw failure
            }
        val detail = response.body.take(2000)
        if (response.status !in 200..299) return FimResult(response.status, "", detail)
        if (response.streamed && onLines == null) {
            response.body
                .lineSequence()
                .filter { it.startsWith("data:") }
                .forEach { stream.event(it.substringAfter(':').trim()) }
        }
        val text = stream.finish(if (response.streamed) null else response.body)
        return FimResult(response.status, text, detail)
    }

    private data class Request(
        val upstream: SubscriptionProxyRequest,
        val context: FimContext,
        val stops: List<String>,
    )

    private fun prepare(context: FimContext, streaming: Boolean): Request {
        val fim: FimContext
        val limit: Int
        when (target) {
            CompletionTarget.Proxy -> {
                fim = CompletionsGuard.budget(context, config.maxPromptChars)
                limit = CompletionsGuard.clampMaxTokens(null, config)
            }
            is CompletionTarget.Editor -> {
                val limits = format.limits(config, model, target.preferences)
                fim = format.budget(context, limits.maxPromptChars)
                limit = limits.maxOutputTokens
            }
        }
        val singleLine = target is CompletionTarget.Editor && !target.preferences.multiline
        val request =
            CompletionsRequest(
                model.localId,
                fim.prefix,
                fim.suffix,
                stream = streaming,
                stop =
                    buildList {
                        if (singleLine) add("\n")
                        // Qwen can start generating another file after the insertion. Prioritize
                        // this boundary within the four stops supported by compatible endpoints.
                        if (format == CompletionFormat.QWEN) add("<|file_sep|>")
                    },
            )
        val body =
            if (route == SubscriptionProxyRoute.COMPLETIONS) {
                FimPayload.nativeBody(model.localId, request, format.encode(fim), limit)
            } else {
                FimPayload.chatBody(
                    model.localId,
                    request,
                    fim,
                    limit,
                    priorityTier = config.priorityTier && FimModels.supportsPriorityTier(model),
                    reasoningEffort = FimModels.fimReasoningEffort(model),
                )
            }
        val payload =
            if (target is CompletionTarget.Editor && CompletionFormat.isCustom(model))
                FimPayload.compatible(body)
            else body
        return Request(
            SubscriptionProxyRequest(route, UUID.randomUUID().toString(), model, payload),
            fim,
            CompletionSanitizer.effectiveStops(fim.prefix, request.stop, fim.languageHint) +
                listOf("<|endoftext|>", "<|file_sep|>", "<EOT>", "</s>"),
        )
    }

    private class FimStream(
        request: Request,
        private val original: FimContext,
        target: CompletionTarget,
        private val onLines: ((String) -> Unit)?,
    ) {
        private val preferences = (target as? CompletionTarget.Editor)?.preferences
        private val fim = request.context
        private val native = request.upstream.route == SubscriptionProxyRoute.COMPLETIONS
        private val stops = request.stops
        private val streamed = StringBuilder()
        private var done = false

        fun event(data: String) {
            if (data == "[DONE]") done = true
            if (done) return
            val delta = FimPayload.chatDeltaContent(data) ?: return
            streamed.append(delta)
            // Hold the unfinished line: it may still contain a partial stop or echo the suffix.
            if (onLines != null && preferences?.multiline != false && '\n' in delta) {
                val stable = clean(streamed.toString()).substringBeforeLast('\n', "")
                if (stable.isNotBlank()) onLines(filter(stable))
            }
        }

        fun finish(json: String?) =
            filter(
                clean(
                    if (json == null) streamed.toString() else FimPayload.chatMessageContent(json),
                ),
            )

        private fun clean(raw: String) =
            if (native) CompletionSanitizer.sanitizeNative(raw, fim.prefix, fim.suffix, stops)
            else CompletionSanitizer.sanitize(raw, fim.prefix, fim.suffix, stops, fim.languageHint)

        private fun filter(text: String) =
            if (preferences == null) text
            else InsertionFilter.apply(original, text, preferences.multiline, preferences.policy)
    }
}
