package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.ChatFimPromptBuilder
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
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.CompletionProfile.Companion.CHARS_PER_TOKEN
import de.moritzf.quota.idea.settings.InlinePreferences
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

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

    /** Same limits for settings, preview and editor. Chat may need tokens for reasoning. */
    internal fun limits(
        config: CompletionsConfig,
        model: SubscriptionProxyModel,
        preferences: InlinePreferences,
    ): CompletionsConfig {
        val ceiling =
            when {
                resolve(model) == CHAT -> config.maxOutputTokens
                !preferences.multiline -> 64
                preferences.policy == CompletionPolicy.FOCUSED -> 128
                preferences.policy == CompletionPolicy.BALANCED -> 256
                else -> config.maxOutputTokens
            }
        // Some catalogs report the combined context window as maxInputTokens. Reserve output
        // conservatively, without sending extra source when the output allowance shrinks.
        val window = model.maxInputTokens?.takeIf { it > 0 } ?: Int.MAX_VALUE
        val output =
            minOf(
                config.maxOutputTokens,
                ceiling,
                model.maxOutputTokens?.takeIf { it > 0 } ?: Int.MAX_VALUE,
                (window / 4).coerceAtLeast(1),
            )
        return config.copy(
            maxPromptChars =
                minOf(config.maxPromptChars / CHARS_PER_TOKEN, window - output) * CHARS_PER_TOKEN,
            maxOutputTokens = output,
        )
    }

    internal fun encode(context: FimContext): FimContext {
        val files = buildString {
            if (context.extraFiles.isNotEmpty()) {
                val separator = if (this@CompletionFormat == QWEN) "<|file_sep|>" else "\n\n"
                for (slice in context.extraFiles) {
                    append(separator).append(slice.path).append('\n').append(slice.content)
                }
                append(separator).append(context.filePath.orEmpty()).append('\n')
            }
        }
        val p = context.prefix
        val s = context.suffix
        val prompt =
            when (this) {
                QWEN -> "$files<|fim_prefix|>$p<|fim_suffix|>$s<|fim_middle|>"
                DEEPSEEK -> "<｜fim▁begin｜>$files$p<｜fim▁hole｜>$s<｜fim▁end｜>"
                CODESTRAL -> "[SUFFIX]$s[PREFIX]$files$p"
                STARCODER -> "<fim_prefix>$files$p<fim_suffix>$s<fim_middle>"
                CODE_LLAMA -> "<PRE> $files$p <SUF>$s <MID>"
                else -> return context.copy(prefix = files + p)
            }
        return context.copy(prefix = prompt, suffix = "")
    }

    /** Count the actual prompt, including file separators, the chat instructions and preview. */
    internal fun budget(context: FimContext, maxChars: Int): FimContext {
        var allowance = maxChars
        for (attempt in 1..3) {
            var available = allowance / 4
            val slices =
                context.extraFiles.take(3).takeWhile {
                    available -= it.path.length + it.content.length + 32
                    available >= 0
                }
            val fit = CompletionsGuard.budget(context.copy(extraFiles = slices), allowance)
            val size =
                if (this == CHAT) {
                    ChatFimPromptBuilder.SYSTEM_PROMPT.length +
                        ChatFimPromptBuilder.userPrompt(fit).length
                } else encode(fit).let { it.prefix.length + it.suffix.length }
            if (size <= maxChars) return fit
            allowance -= size - maxChars
            if (allowance <= 0) break
        }
        error(message("settings.completion.promptTooSmall"))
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
        preferences: InlinePreferences = InlinePreferences(),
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
        val limits = format?.limits(config, model, preferences) ?: config
        val multiline = preferences.multiline
        val fim =
            if (format == null) CompletionsGuard.budget(context, config.maxPromptChars)
            else resolved.budget(context, limits.maxPromptChars)
        val request =
            CompletionsRequest(
                model.localId,
                fim.prefix,
                fim.suffix,
                stream = onLines != null,
                stop = if (multiline) emptyList() else listOf("\n"),
            )
        val limit =
            if (format == null) CompletionsGuard.clampMaxTokens(null, config)
            else limits.maxOutputTokens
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
        // Strict OpenAI-compatible servers accept at most four stop strings. Keep filtering
        // the complete set locally, and omit optional chat caching extensions for custom URLs.
        val payload =
            if (format != null && CompletionFormat.isCustom(model)) {
                val params = body.toMutableMap()
                params.remove("prompt_cache_key")
                (params["stop"] as? JsonArray)?.let { params["stop"] = JsonArray(it.take(4)) }
                JsonObject(params)
            } else body
        try {
            provider.handle(
                response,
                SubscriptionProxyRequest(route, UUID.randomUUID().toString(), model, payload),
            )
        } catch (failure: Exception) {
            // JDK HttpClient can wrap interruption of a streaming read in an IOException.
            job.ensureActive()
            failure.rethrowIfCancellation()
            throw failure
        }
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
