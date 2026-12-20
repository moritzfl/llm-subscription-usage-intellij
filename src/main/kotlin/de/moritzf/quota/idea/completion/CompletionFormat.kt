package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.ChatFimPromptBuilder
import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.CompletionsGuard
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimModels
import de.moritzf.proxy.subscription.SubscriptionProxyModel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.CompletionProfile.Companion.CHARS_PER_TOKEN
import de.moritzf.quota.idea.settings.InlinePreferences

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
            // Prompt framing reduces the local window. Keep a full-size definition selected on
            // the first pass unless it would displace more than half the remaining source.
            var available = minOf(maxChars / 4, allowance / 2)
            val slices =
                context.extraFiles.take(3).takeWhile {
                    available -= it.path.length + it.content.length + 32
                    available >= 0
                }
            val fit = CompletionsGuard.budget(context.copy(extraFiles = slices), allowance)
            val size =
                if (this == CHAT) {
                    ChatFimPromptBuilder.systemPrompt(fit).length +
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
