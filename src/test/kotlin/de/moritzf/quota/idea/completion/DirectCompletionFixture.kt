package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.CompletionsConfig
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.proxy.subscription.SubscriptionProxyProvider
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** Exercise discovery, upstream adaptation and insertion filtering with a loopback provider. */
internal fun SubscriptionProxyProvider.completeInEditor(
    model: String,
    prefix: String,
    suffix: String,
    stream: Boolean,
    format: CompletionFormat = CompletionFormat.AUTO,
): String = runBlocking {
    val fim =
        DirectFim(
            SubscriptionModelCatalog(listOf(this@completeInEditor)),
            CompletionsConfig(enabled = true, modelLocalId = model, maxOutputTokens = 32),
            format,
        )
    val result =
        fim.complete(
            FimContext(FimSchema.UNKNOWN_CHAT, prefix, suffix),
            onLines = if (stream) { _ -> } else null,
        )
    assertEquals(200, result.status, result.detail)
    result.text
}
