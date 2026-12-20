package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionSanitizer
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.CompletionsGuard
import de.moritzf.proxy.fim.CompletionsRequest
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.server.BufferedProxyCall
import de.moritzf.proxy.server.CompletionsHandler
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.proxy.subscription.SubscriptionProxyRequest
import de.moritzf.proxy.subscription.SubscriptionProxyRoute
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class CompletionFormat {
    AUTO,
    CHAT,
    PREFIX_SUFFIX,
    QWEN,
    DEEPSEEK,
    CODESTRAL,
    STARCODER,
    CODE_LLAMA;

    fun resolve(model: SubscriptionProxyModel): CompletionFormat {
        if (this != AUTO) return this
        if (FimModels.isNativeFimId(model)) return PREFIX_SUFFIX
        if (!isCustom(model)) return CHAT
        val name = model.upstreamId.lowercase()
        return when {
            "qwen" in name && "coder" in name && "instruct" !in name -> QWEN
            "deepseek-coder" in name && "instruct" !in name -> DEEPSEEK
            "codestral" in name -> CODESTRAL
            "starcoder" in name -> STARCODER
            "codellama" in name && "instruct" !in name -> CODE_LLAMA
            else -> CHAT
        }
    }

    internal fun encode(context: FimContext): FimContext {
        val p = context.prefix
        val s = context.suffix
        val prompt =
            when (this) {
                QWEN -> "<|fim_prefix|>$p<|fim_suffix|>$s<|fim_middle|>"
                DEEPSEEK -> "<｜fim▁begin｜>$p<｜fim▁hole｜>$s<｜fim▁end｜>"
                CODESTRAL -> "[SUFFIX]$s[PREFIX]$p"
                STARCODER -> "<fim_prefix>$p<fim_suffix>$s<fim_middle>"
                CODE_LLAMA -> "<PRE> $p <SUF>$s <MID>"
                else -> return context
            }
        return context.copy(prefix = prompt, suffix = "")
    }

    companion object {
        fun isCustom(model: SubscriptionProxyModel) =
            model.providerId == QuotaProviderType.OPENAI_COMPATIBLE.id ||
                model.providerId == QuotaProviderType.LITELLM.id
    }
}

internal data class FimResult(val status: Int, val text: String, val detail: String)

/** Direct provider transport shared by the live editor and the settings preview. */
internal object DirectFim {
    suspend fun complete(
        catalog: SubscriptionModelCatalog,
        config: CompletionsConfig,
        context: FimContext,
        format: CompletionFormat? = CompletionFormat.AUTO,
        multiline: Boolean = true,
        onLines: ((String) -> Unit)? = null,
    ): FimResult {
        val model =
            CompletionsHandler.resolveSelectedModel(catalog, config.modelLocalId)
                ?: error(message("modelTest.completion.unavailable"))
        require(FimModels.isEligible(model)) { message("modelTest.completion.ineligible") }
        val provider =
            checkNotNull(catalog.providerFor(model)) {
                message("modelTest.completion.configureAccount")
            }
        // Legacy proxy tests must use the routes the server advertises, never infer a new route.
        val resolved =
            format?.resolve(model)
                ?: if (FimModels.isNativeFimId(model)) CompletionFormat.PREFIX_SUFFIX
                else CompletionFormat.CHAT
        val native = resolved != CompletionFormat.CHAT
        require(
            CompletionFormat.isCustom(model) ||
                format == null ||
                resolved == CompletionFormat.AUTO.resolve(model),
        ) {
            message("modelTest.completion.ineligible")
        }
        val fim = CompletionsGuard.budget(context, config.maxPromptChars)
        val request =
            CompletionsRequest(
                model.localId,
                fim.prefix,
                fim.suffix,
                stream = onLines != null,
                stop = if (multiline) emptyList() else listOf("\n"),
            )
        val limit = CompletionsGuard.clampMaxTokens(null, config)
        val route =
            if (native) SubscriptionProxyRoute.COMPLETIONS
            else SubscriptionProxyRoute.CHAT_COMPLETIONS
        val body =
            if (native) {
                CompletionsHandler.nativeBody(model.localId, request, resolved.encode(fim), limit)
            } else {
                CompletionsHandler.chatBody(
                    model.localId,
                    request,
                    fim,
                    limit,
                    priorityTier = config.priorityTier && FimModels.supportsPriorityTier(model),
                    reasoningEffort = FimModels.fimReasoningEffort(model),
                )
            }
        val stops =
            CompletionSanitizer.effectiveStops(fim.prefix, request.stop, fim.languageHint) +
                listOf("<|endoftext|>", "<|file_sep|>", "<EOT>", "</s>")
        fun clean(raw: String): String =
            if (native) CompletionSanitizer.sanitizeNative(raw, fim.prefix, fim.suffix, stops)
            else CompletionSanitizer.sanitize(raw, fim.prefix, fim.suffix, stops, fim.languageHint)

        val job = currentCoroutineContext()
        val streamed = StringBuilder()
        var done = false
        fun event(data: String) {
            job.ensureActive()
            if (data == "[DONE]") done = true
            if (done) return
            val delta = CompletionsHandler.chatDeltaContent(data) ?: return
            streamed.append(delta)
            // Hold the unfinished line: it may still contain a partial stop or echo the suffix.
            if (multiline && onLines != null && '\n' in delta) {
                val stable = clean(streamed.toString()).substringBeforeLast('\n', "")
                if (stable.isNotBlank()) onLines(stable)
            }
        }
        val response =
            BufferedProxyCall(route.normalizedPath, if (onLines == null) null else ::event)
        provider.handle(
            response,
            SubscriptionProxyRequest(route, UUID.randomUUID().toString(), model, body),
        )
        job.ensureActive()
        val status = response.responseStatus()
        val raw = response.body
        if (status !in 200..299) return FimResult(status, "", raw.take(2000))
        if (response.contentType?.contains("text/event-stream", true) == true) {
            if (onLines == null)
                raw.lineSequence()
                    .filter { it.startsWith("data:") }
                    .forEach { event(it.substringAfter(':').trim()) }
        } else streamed.append(CompletionsHandler.chatMessageContent(raw))
        return FimResult(status, clean(streamed.toString()), raw.take(2000))
    }
}
