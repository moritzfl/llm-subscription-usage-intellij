package de.moritzf.quota.idea.openai

import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.CompletionFormat
import de.moritzf.quota.idea.completion.DirectFim
import de.moritzf.quota.idea.completion.InsertionFilter
import de.moritzf.quota.idea.settings.InlinePreferences
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

data class CompletionsFimTestResult(
    val ok: Boolean,
    val status: String,
    val elapsedMs: Long? = null,
    val sample: String? = null,
    val insert: String? = null,
    val assembled: String? = null,
    val detail: String? = null,
)

object CompletionsFimTester {
    const val SAMPLE_PROMPT = "fun add(a: Int, b: Int): Int {\n    return "
    const val SAMPLE_SUFFIX = "\n}\n"
    const val SAMPLE_WITH_CURSOR = "fun add(a: Int, b: Int): Int {\n    return |\n}\n"

    suspend fun test(
        catalog: SubscriptionModelCatalog,
        config: CompletionsConfig,
        format: CompletionFormat? = null,
        preferences: InlinePreferences = InlinePreferences(),
    ): CompletionsFimTestResult =
        try {
            withTimeout(config.timeoutMillis.milliseconds) {
                execute(catalog, config, format, preferences)
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            CompletionsFimTestResult(
                false,
                message("modelTest.completion.timeout"),
                detail = message("modelTest.completion.timeout.detail"),
            )
        }

    private suspend fun execute(
        catalog: SubscriptionModelCatalog,
        config: CompletionsConfig,
        format: CompletionFormat?,
        preferences: InlinePreferences,
    ): CompletionsFimTestResult {
        val started = System.nanoTime()
        val context =
            FimContext(
                FimSchema.UNKNOWN_CHAT,
                SAMPLE_PROMPT,
                SAMPLE_SUFFIX,
                "Example.kt",
                languageHint = "kt",
            )
        val result =
            DirectFim.complete(
                catalog,
                config,
                context,
                format = format,
                preferences = preferences,
                onLines = if (format == null) null else { _ -> },
            )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        if (result.status !in 200..<300) {
            return CompletionsFimTestResult(
                ok = false,
                status = message("modelTest.completion.httpError", result.status),
                elapsedMs = elapsedMs,
                detail = result.detail.ifBlank { message("modelTest.completion.emptyError") },
            )
        }
        val insert =
            if (format == null) result.text
            else
                InsertionFilter.apply(
                    context,
                    result.text,
                    preferences.multiline,
                    preferences.policy,
                )
        return formatSuccess(insert, elapsedMs, result.detail)
    }

    internal fun formatSuccess(
        insert: String?,
        elapsedMs: Long,
        raw: String = "",
    ): CompletionsFimTestResult {
        if (insert.isNullOrBlank()) {
            return CompletionsFimTestResult(
                ok = false,
                status = message("modelTest.completion.empty"),
                elapsedMs = elapsedMs,
                sample = SAMPLE_WITH_CURSOR.trimEnd(),
                detail =
                    buildString {
                        append(message("modelTest.completion.empty.detail"))
                        if (raw.isNotBlank()) {
                            append("\n\n")
                            append(raw.take(2000))
                        }
                    },
            )
        }
        val assembled = (SAMPLE_PROMPT + insert + SAMPLE_SUFFIX).trimEnd()
        val expression =
            insert.filterNot(Char::isWhitespace).removeSuffix(";").removeSurrounding("(", ")")
        val usable = expression == "a+b" || expression == "b+a"
        return CompletionsFimTestResult(
            ok = usable,
            status =
                if (usable) message("modelTest.completion.usable")
                else message("modelTest.completion.unexpected"),
            elapsedMs = elapsedMs,
            sample = SAMPLE_WITH_CURSOR.trimEnd(),
            insert = insert,
            assembled = assembled,
            detail = if (usable) null else message("modelTest.completion.unexpected.detail"),
        )
    }
}
