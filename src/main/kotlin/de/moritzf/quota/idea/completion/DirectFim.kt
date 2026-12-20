package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionSanitizer
import de.moritzf.proxy.fim.CompletionsConfig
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

internal data class FimResult(val status: Int, val text: String, val detail: String)

/** Both preview and editor use this path for model selection, streaming and final insertion. */
internal class DirectFim(
    catalog: SubscriptionModelCatalog,
    private val config: CompletionsConfig,
    schema: CompletionFormat = CompletionFormat.AUTO,
    private val preferences: InlinePreferences = InlinePreferences(),
) {
    val model =
        FimModels.resolve(catalog, config.modelLocalId)
            ?: error(message("modelTest.completion.unavailable"))
    private val format = schema.resolve(model)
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
        val stream = FimStream(request, context, preferences, onLines)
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
        val limits = format.limits(config, model, preferences)
        val fim = format.budget(context, limits.maxPromptChars)
        val stops = buildList {
            if (!preferences.multiline) add("\n")
            // Prioritize file boundaries within the four stops supported by compatible endpoints.
            if (format == CompletionFormat.QWEN) add("<|file_sep|>")
        }
        val body =
            if (route == SubscriptionProxyRoute.COMPLETIONS) {
                FimPayload.nativeBody(
                    model.localId,
                    format.encode(fim),
                    limits.maxOutputTokens,
                    streaming,
                    stops,
                )
            } else {
                FimPayload.chatBody(
                    model.localId,
                    fim,
                    limits.maxOutputTokens,
                    streaming,
                    stops,
                    priorityTier = config.priorityTier && FimModels.supportsPriorityTier(model),
                    reasoningEffort = FimModels.fimReasoningEffort(model),
                )
            }
        val payload = if (CompletionFormat.isCustom(model)) FimPayload.compatible(body) else body
        return Request(
            SubscriptionProxyRequest(route, UUID.randomUUID().toString(), model, payload),
            fim,
            CompletionSanitizer.effectiveStops(fim.prefix, stops, fim.languageHint) +
                listOf("<|endoftext|>", "<|file_sep|>", "<EOT>", "</s>"),
        )
    }

    private class FimStream(
        request: Request,
        private val original: FimContext,
        private val preferences: InlinePreferences,
        private val onLines: ((String) -> Unit)?,
    ) {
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
            if (onLines != null && preferences.multiline && '\n' in delta) {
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
            InsertionFilter.apply(original, text, preferences.multiline, preferences.policy)
    }
}
