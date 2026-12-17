package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaProviderType
import java.util.UUID

/** Use the same popup mode for unsaved account lists and the running indicator. */
internal fun List<ProviderAccount>.hasOnlyApiConnections(): Boolean =
    isNotEmpty() &&
        all { account ->
            account.providerType()?.let { !ProviderCatalog.get(it).capabilities.quota } == true
        }

data class ProviderAccount(
    var id: String = "",
    var typeId: String = "",
    var name: String = "",
    var isDefault: Boolean = false,
    var allowFailover: Boolean = false,
    var hiddenFromPopup: Boolean = false,
    var extras: MutableMap<String, String> = mutableMapOf(),
) {
    fun providerType(): QuotaProviderType? = QuotaProviderType.fromId(typeId)

    internal fun quotaType(): QuotaProviderType? =
        providerType()?.takeIf { ProviderCatalog.get(it).capabilities.quota }

    fun extra(key: String): String? = extras[key]?.trim()?.takeIf { it.isNotEmpty() }

    fun setExtra(key: String, value: String?) {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) extras.remove(key) else extras[key] = trimmed
    }

    fun snapshot(): ProviderAccount = copy(extras = extras.toMutableMap())

    fun jetBrainsUsesCli(): Boolean = extra(EXTRA_JETBRAINS_METHOD) != "login"

    companion object {
        const val EXTRA_COMPATIBLE_BASE_URL = "compatibleBaseUrl"
        const val EXTRA_COMPATIBLE_MODELS = "compatibleModels"
        const val EXTRA_AGY_EXECUTABLE = "agyExecutable"
        const val EXTRA_JETBRAINS_METHOD = "jetBrainsMethod"
        const val EXTRA_JETBRAINS_EXECUTABLE = "jetBrainsExecutable"
        const val EXTRA_JETBRAINS_SOURCE = "jetBrainsSource"
        const val EXTRA_AZURE_EXECUTABLE = "azureExecutable"
        const val EXTRA_AZURE_SUBSCRIPTION = "azureSubscriptionId"
        const val EXTRA_AZURE_RESOURCE = "azureResourceName"
        const val EXTRA_AZURE_ENDPOINT = "azureEndpoint"
        const val EXTRA_AZURE_LOCATION = "azureLocation"
        const val EXTRA_AZURE_DEPLOYMENTS = "azureDeployments"
        const val EXTRA_AZURE_OCR_DEPLOYMENT = "azureOcrDeployment"
        const val EXTRA_OPENCODE_WORKSPACE = "openCodeWorkspaceId"
        const val EXTRA_GITHUB_HOST = "githubEnterpriseHost"
        const val EXTRA_MINIMAX_REGION = "minimaxRegionPreference"
        const val EXTRA_OLLAMA_MONTHLY_RESET = "ollamaMonthlyResetAt"
        const val EXTRA_DOCUMENT_MODEL = "documentModel"
        const val EXTRA_VISION_MODEL = "visionModel"

        fun newId(): String = UUID.randomUUID().toString()

        fun create(type: QuotaProviderType, name: String, isFirstOfType: Boolean): ProviderAccount {
            return ProviderAccount(
                id = if (isFirstOfType) type.id else newId(),
                typeId = type.id,
                name = name,
                isDefault = isFirstOfType,
                allowFailover = false,
            )
        }
    }
}
