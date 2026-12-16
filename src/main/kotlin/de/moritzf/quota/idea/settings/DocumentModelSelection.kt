package de.moritzf.quota.idea.settings

import de.moritzf.quota.azure.AZURE_DOCUMENT_INTELLIGENCE_LAYOUT
import de.moritzf.quota.azure.azureNativePdfDeploymentId
import de.moritzf.quota.azure.azureOcrDeploymentId
import de.moritzf.quota.azure.isAzureCohereSelection
import de.moritzf.quota.azure.isAzureNativePdfSelection
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.openai.proxy.OpenAiProxyServer
import de.moritzf.quota.shared.DocumentModels
import de.moritzf.quota.zai.ZaiOcrClient

internal object DocumentModelSelection {
    fun forAccount(type: QuotaProviderType, accountId: String, explicit: String = ""): String {
        val requested = explicit.trim()
        if (requested == DocumentModels.OFF) return DocumentModels.OFF
        if (requested.isNotEmpty()) return requested
        val saved = runCatching {
            QuotaSettingsState.getInstance()
                .account(accountId)
                ?.extra(ProviderAccount.EXTRA_DOCUMENT_MODEL)
        }
            .getOrNull()
        if (saved == DocumentModels.OFF) return DocumentModels.OFF
        return when (type) {
            QuotaProviderType.MISTRAL ->
                DocumentModels.resolveDetected(
                    saved,
                    DocumentModels.MISTRAL_DEFAULT,
                    DocumentModels::isMistralOcrModel,
                )
            QuotaProviderType.ZAI ->
                DocumentModels.resolveDetected(
                    saved,
                    ZaiOcrClient.DEFAULT_MODEL,
                    DocumentModels::isZaiOcrModel,
                )
            QuotaProviderType.OPEN_AI ->
                saved
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let {
                        DocumentModels.resolve(
                            it,
                            DocumentModels.openAiVisionModels(OpenAiProxyServer.advertisedModels()),
                            DocumentModels.OPEN_AI_DEFAULT,
                        )
                    } ?: DocumentModels.OFF
            QuotaProviderType.SUPERGROK ->
                saved
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let {
                        DocumentModels.resolveDetected(
                            it,
                            DocumentModels.SUPERGROK_DEFAULT,
                            DocumentModels::isSuperGrokDocumentModel,
                        )
                    } ?: DocumentModels.OFF
            QuotaProviderType.GITHUB,
            QuotaProviderType.OPENAI_COMPATIBLE,
            QuotaProviderType.LITELLM,
            QuotaProviderType.OPEN_CODE ->
                saved?.trim()?.takeIf { it.isNotEmpty() } ?: DocumentModels.OFF
            else -> saved?.trim().orEmpty()
        }
    }

    fun azureLabel(selection: String): String =
        when {
            selection == AZURE_DOCUMENT_INTELLIGENCE_LAYOUT ->
                message("settings.azure.document.layout")
            isAzureCohereSelection(selection) -> azureOcrDeploymentId(selection)
            isAzureNativePdfSelection(selection) -> azureNativePdfDeploymentId(selection)
            else -> selection
        }
}
