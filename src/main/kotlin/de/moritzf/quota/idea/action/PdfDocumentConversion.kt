package de.moritzf.quota.idea.action

import de.moritzf.quota.azure.AZURE_DOCUMENT_INTELLIGENCE_LAYOUT
import de.moritzf.quota.azure.AzureCli
import de.moritzf.quota.azure.AzureCohereParseClient
import de.moritzf.quota.azure.AzureDocumentIntelligenceClient
import de.moritzf.quota.azure.AzureOcrClient
import de.moritzf.quota.azure.azureOcrDeploymentId
import de.moritzf.quota.azure.isAzureCohereSelection
import de.moritzf.quota.azure.isAzureNativePdfSelection
import de.moritzf.quota.idea.auth.QuotaAuthService
import de.moritzf.quota.idea.common.AzureQuotaProvider
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.compatible.isCompatibleConnection
import de.moritzf.quota.idea.mcp.CodexMcpClient
import de.moritzf.quota.idea.mcp.DocumentToMarkdownProvider
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.AccountResolver
import de.moritzf.quota.idea.settings.DocumentModelSelection
import de.moritzf.quota.idea.settings.ProviderTestConnection
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.zai.ZaiApiKeyStore
import de.moritzf.quota.mistral.MistralOcrClient
import de.moritzf.quota.shared.DocumentConversionProgress
import de.moritzf.quota.shared.DocumentImageExportReport
import de.moritzf.quota.shared.DocumentImageOptions
import de.moritzf.quota.shared.DocumentModels
import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.document.AltTextReport
import de.moritzf.quota.shared.document.MarkdownAltText
import de.moritzf.quota.shared.document.PdfBoxMarkdown
import de.moritzf.quota.shared.document.PdfPages
import de.moritzf.quota.supergrok.SuperGrokDocumentClient
import de.moritzf.quota.supergrok.SuperGrokQuotaException
import de.moritzf.quota.zai.ZaiOcrClient
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

/** IDE-side entry point; no dependency on the optional IntelliJ MCP server. */
internal object PdfDocumentConversion {
    fun availableConnections(): List<DocumentConnection> {
        val settings = QuotaSettingsState.getInstance()
        return DocumentToMarkdownProvider.entries.flatMap { choice ->
            val type = choice.providerType ?: return@flatMap listOf(DocumentConnection(choice))
            val multiple = settings.accountTypeHasDuplicates(type)
            settings
                .pdfAccounts(
                    type,
                    AccountCapability.DOCUMENT_TO_MARKDOWN,
                    ProviderCatalog.get(type).isDocumentConfiguredForAccount,
                )
                .mapNotNull { account ->
                    val model =
                        if (choice == DocumentToMarkdownProvider.AZURE)
                            AzureQuotaProvider.ocrDeploymentForAccount(account.id)
                                ?: return@mapNotNull null
                        else DocumentModelSelection.forAccount(type, account.id)
                    DocumentConnection(choice, account.id, account.name.takeIf { multiple }, model)
                }
        }
    }

    fun convert(
        provider: DocumentToMarkdownProvider,
        source: Path,
        output: Path,
        includeImages: Boolean,
        imageOptions: DocumentImageOptions = DocumentImageOptions(),
        progress: DocumentConversionProgress = DocumentConversionProgress.NONE,
        model: String = "",
        accountId: String? = null,
        connection: ProviderTestConnection? = null,
    ): DocumentConversionResult {
        progress.update(0, 0, "Preparing document conversion")
        require(PdfPages.isPdf(source)) { "Select a readable PDF file." }
        if (provider == DocumentToMarkdownProvider.PDFBOX) {
            return checkConversionResult(
                PdfBoxMarkdown.convert(source, output, includeImages, progress = progress),
                output,
            )
        }
        val type = checkNotNull(provider.providerType)
        require(connection == null || connection.account.providerType() == type)
        val account =
            connection?.account
                ?: if (type.isCompatibleConnection())
                    de.moritzf.quota.idea.compatible.compatibleAccount(type, accountId)
                else
                    AccountResolver.resolve(
                        type,
                        accountId,
                        capability = AccountCapability.DOCUMENT_TO_MARKDOWN,
                    )
        fun selectedModel() = DocumentModelSelection.forAccount(type, account.id, model)
        if (provider != DocumentToMarkdownProvider.AZURE && selectedModel() == DocumentModels.OFF) {
            error("Document conversion is off. Pick a model in settings.")
        }
        val response =
            when (provider) {
                DocumentToMarkdownProvider.OPENAI_COMPATIBLE,
                DocumentToMarkdownProvider.LITELLM ->
                    (connection?.compatibleClient()
                            ?: de.moritzf.quota.idea.compatible.compatibleMediaClient(account))
                        .document(selectedModel(), source, output)
                DocumentToMarkdownProvider.MISTRAL -> {
                    val key =
                        (connection?.apiKeyOverride
                                ?: MistralApiKeyStore.forAccount(account.id).loadBlocking())
                            ?.takeIf(String::isNotBlank) ?: error("Mistral API key missing.")
                    MistralOcrClient.createDefault()
                        .convertDocument(
                            key,
                            localFile = source,
                            outputFile = output,
                            includeImages = includeImages,
                            model = selectedModel(),
                            imageOptions = imageOptions,
                            progress = progress,
                        )
                }
                DocumentToMarkdownProvider.AZURE -> {
                    val selection =
                        model.trim().ifBlank {
                            AzureQuotaProvider.ocrDeploymentForAccount(account.id)
                        } ?: error("Select an Azure document model in settings.")
                    if (selection == "-")
                        error("Azure document conversion is off. Pick a model in settings.")
                    val executable =
                        AzureQuotaProvider.executableFor(account) ?: error("Azure CLI not found.")
                    val cli = AzureCli(executable)
                    val config = AzureQuotaProvider.configFor(account)
                    when {
                        isAzureNativePdfSelection(selection) ->
                            NativeDocumentConversion.azure(
                                account.id,
                                selection,
                                source,
                                output,
                                connection?.account,
                            )
                        selection == AZURE_DOCUMENT_INTELLIGENCE_LAYOUT ->
                            AzureDocumentIntelligenceClient()
                                .convertDocument(
                                    cli,
                                    config,
                                    localFile = source,
                                    outputFile = output,
                                    includeImages = includeImages,
                                    imageOptions = imageOptions,
                                    progress = progress,
                                )
                        isAzureCohereSelection(selection) ->
                            AzureCohereParseClient()
                                .convertDocument(
                                    cli,
                                    config,
                                    azureOcrDeploymentId(selection),
                                    localFile = source,
                                    outputFile = output,
                                    includeImages = includeImages,
                                    imageOptions = imageOptions,
                                    progress = progress,
                                )
                        else ->
                            AzureOcrClient()
                                .convertDocument(
                                    cli,
                                    config,
                                    selection,
                                    localFile = source,
                                    outputFile = output,
                                    includeImages = includeImages,
                                    progress = progress,
                                    imageOptions = imageOptions,
                                )
                    }
                }
                DocumentToMarkdownProvider.ZAI -> {
                    val key =
                        (connection?.apiKeyOverride
                                ?: ZaiApiKeyStore.forAccount(account.id).loadBlocking())
                            ?.takeIf(String::isNotBlank) ?: error("Z.ai API key missing.")
                    ZaiOcrClient.createDefault()
                        .convertDocument(
                            key,
                            localFile = source,
                            outputFile = output,
                            includeImages = includeImages,
                            model = selectedModel(),
                            imageOptions = imageOptions,
                            progress = progress,
                        )
                }
                DocumentToMarkdownProvider.OPEN_AI -> {
                    val auth = QuotaAuthService.getInstance()
                    val client =
                        CodexMcpClient(
                            accessTokenProvider = { auth.getAccessTokenBlocking(account.id, type) },
                            accountIdProvider = { auth.getAccountId(account.id, type) },
                            tokenRefresher = { auth.forceRefreshBlocking(account.id, type, it) },
                        )
                    client
                        .documentToMarkdown(
                            localFile = source,
                            outputFile = output,
                            includeImages = includeImages,
                            model = selectedModel(),
                        )
                        .body
                }
                DocumentToMarkdownProvider.SUPERGROK -> {
                    val auth = QuotaAuthService.getInstance()
                    val token =
                        auth.getAccessTokenBlocking(account.id, type)
                            ?: error("Grok login required.")
                    val client = SuperGrokDocumentClient()
                    try {
                        client.convertDocument(
                            token,
                            localFile = source,
                            outputFile = output,
                            includeImages = includeImages,
                            model = selectedModel(),
                        )
                    } catch (exception: SuperGrokQuotaException) {
                        if (exception.statusCode != 401 && exception.statusCode != 403)
                            throw exception
                        val refreshed =
                            auth.forceRefreshBlocking(account.id, type, token) ?: throw exception
                        client.convertDocument(
                            refreshed,
                            localFile = source,
                            outputFile = output,
                            includeImages = includeImages,
                            model = selectedModel(),
                        )
                    }
                }
                DocumentToMarkdownProvider.GITHUB ->
                    NativeDocumentConversion.github(
                        account.id,
                        selectedModel(),
                        source,
                        output,
                        connection?.account,
                    )
                DocumentToMarkdownProvider.OPEN_CODE ->
                    NativeDocumentConversion.openCode(
                        account.id,
                        selectedModel(),
                        source,
                        output,
                        connection?.account,
                    )
                DocumentToMarkdownProvider.PDFBOX ->
                    error("PDFBox is handled before account lookup.")
            }
        return checkConversionResult(response, output)
    }

    /** Replaces local image alt text in [output] with descriptions from [vision]. */
    fun describeImages(
        output: Path,
        vision: VisionConnection,
        progress: DocumentConversionProgress = DocumentConversionProgress.NONE,
    ): AltTextReport =
        MarkdownAltText.apply(output, progress) { image ->
            VisionImageAnalysis.analyze(
                vision.provider,
                image,
                MarkdownAltText.PROMPT,
                model = vision.model,
                accountId = vision.accountId,
            )
        }
}

internal data class DocumentConversionResult(
    val warnings: List<String> = emptyList(),
    val imageExport: DocumentImageExportReport? = null,
)

internal fun checkConversionResult(response: String, output: Path): DocumentConversionResult {
    val json = runCatching {
        JsonSupport.json.parseToJsonElement(response) as? JsonObject
    }
        .getOrNull()
    val error = (json?.get("error") as? JsonPrimitive)?.contentOrNull
    if (!error.isNullOrBlank()) throw IllegalStateException(error)
    val returnedFile =
        (json?.get("output_file") as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalStateException("Provider returned no Markdown output path.")
    if (Path.of(returnedFile).toAbsolutePath().normalize() != output.toAbsolutePath().normalize()) {
        throw IllegalStateException("Provider wrote Markdown to an unexpected output path.")
    }
    if (!Files.isRegularFile(output))
        throw IllegalStateException("Provider returned no Markdown output file.")
    return DocumentConversionResult(
        (json["warnings"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull
        },
        (json["image_export"] as? JsonObject)?.let {
            JsonSupport.json.decodeFromJsonElement<DocumentImageExportReport>(it)
        },
    )
}
