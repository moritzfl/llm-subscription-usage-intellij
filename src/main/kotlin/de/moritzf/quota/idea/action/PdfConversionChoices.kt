package de.moritzf.quota.idea.action

import de.moritzf.quota.azure.AZURE_DOCUMENT_INTELLIGENCE_LAYOUT
import de.moritzf.quota.azure.azureDocumentSelectionUsesVision
import de.moritzf.quota.azure.isAzureNativePdfSelection
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.compatible.isCompatibleConnection
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.mcp.VisionProvider
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.DocumentModelSelection
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.shared.DocumentModels

/** Prefer the automatic choice, but offer only accounts configured for this operation. */
internal fun QuotaSettingsState.pdfAccounts(
    type: QuotaProviderType,
    capability: AccountCapability,
    configured: (String) -> Boolean,
): List<ProviderAccount> {
    val available = accountsOf(type).filter { configured(it.id) }
    if (available.size < 2 || type.isCompatibleConnection()) return available
    val preferred = AccountResolver.resolve(type, capability = capability, settings = this)
    return available.sortedByDescending { it.id == preferred.id }
}

internal enum class FigureExport {
    OCR,
    ESTIMATED,
    NONE,
}

/** The model shown in the dialog is the one submitted, including Azure's deployment route. */
internal data class DocumentConnection(
    val provider: DocumentToMarkdownProvider,
    val accountId: String? = null,
    val accountName: String? = null,
    val model: String = "",
) {
    val figures: FigureExport =
        when (provider) {
            DocumentToMarkdownProvider.MISTRAL,
            DocumentToMarkdownProvider.ZAI -> FigureExport.OCR
            DocumentToMarkdownProvider.AZURE ->
                if (isAzureNativePdfSelection(model)) FigureExport.NONE else FigureExport.OCR
            DocumentToMarkdownProvider.OPEN_AI,
            DocumentToMarkdownProvider.SUPERGROK -> FigureExport.ESTIMATED
            DocumentToMarkdownProvider.PDFBOX,
            DocumentToMarkdownProvider.GITHUB,
            DocumentToMarkdownProvider.OPEN_CODE,
            DocumentToMarkdownProvider.LITELLM,
            DocumentToMarkdownProvider.OPENAI_COMPATIBLE -> FigureExport.NONE
        }

    val label: String
        get() {
            val type = provider.providerType ?: return message("pdf.provider.local")
            if (
                provider == DocumentToMarkdownProvider.AZURE &&
                    model == AZURE_DOCUMENT_INTELLIGENCE_LAYOUT
            )
                return message("settings.azure.document.layout")
            val name =
                if (provider == DocumentToMarkdownProvider.OPEN_AI) "OpenAI/Codex"
                else type.displayName
            val modelName =
                if (provider == DocumentToMarkdownProvider.AZURE)
                    DocumentModelSelection.azureLabel(model)
                else model
            return connectionLabel(name, accountName, modelName)
        }

    val warning: String?
        get() =
            when {
                provider == DocumentToMarkdownProvider.PDFBOX -> DocumentModels.PDFBOX_WARNING
                provider == DocumentToMarkdownProvider.AZURE &&
                    azureDocumentSelectionUsesVision(model) ->
                    message("settings.azure.document.warning")
                figures == FigureExport.OCR -> null
                else -> message("settings.model.document.warning")
            }
}

internal data class VisionConnection(
    val provider: VisionProvider,
    val accountId: String,
    val accountName: String?,
    val model: String,
) {
    val label: String
        get() = connectionLabel(provider.providerType.displayName, accountName, model)
}

private fun connectionLabel(provider: String, account: String?, model: String) =
    listOfNotNull(provider, account, model.takeIf { it.isNotBlank() }).joinToString(" · ")
