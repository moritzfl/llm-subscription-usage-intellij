package de.moritzf.quota.idea.completion

import com.sun.net.httpserver.HttpServer
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimPromptParser
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.compatible.CompatibleApiKeyStore
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Decode the actual Qwen request so tests can respond using only the transmitted context. */
internal fun withEditorModel(
    preferences: InlinePreferences,
    inputTokens: Int = 4096,
    answer: (FimContext) -> String,
    test: (List<FimContext>) -> Unit,
) {
    val requests = CopyOnWriteArrayList<FimContext>()
    val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    upstream.createContext("/v1/completions") { exchange ->
        val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText())
        val prompt =
            FimPromptParser.parse(request.jsonObject.getValue("prompt").jsonPrimitive.content)
        requests += prompt
        val body = """{"choices":[{"text":${JsonPrimitive(answer(prompt))}}]}""".toByteArray()
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    val state = QuotaSettingsState.getInstance()
    val saved = state.state
    val account = ProviderAccount.create(QuotaProviderType.OPENAI_COMPATIBLE, "Fixture", false)
    val store = CompatibleApiKeyStore.forAccount(account.id)
    upstream.start()
    try {
        account.setExtra(
            ProviderAccount.EXTRA_COMPATIBLE_BASE_URL,
            "http://127.0.0.1:${upstream.address.port}/v1",
        )
        account.setExtra(ProviderAccount.EXTRA_COMPATIBLE_MODELS, "qwen2.5-coder")
        store.save("test")
        state.accounts = mutableListOf(account)
        state.openAiProxyEnabled = false
        state.completionProfile =
            CompletionProfile(
                true,
                account.id,
                "api-${account.id}/qwen2.5-coder",
                inputTokens = inputTokens,
            )
        state.inlinePreferences = preferences
        test(requests)
    } finally {
        upstream.stop(0)
        store.clear()
        state.loadState(saved)
    }
}
