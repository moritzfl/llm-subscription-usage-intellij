package de.moritzf.quota.idea.operations

import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.mcp.*
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.shared.McpAccountToolStatus
import de.moritzf.quota.shared.McpJson

internal fun SubscriptionOperations.subscription_quota(
    provider: QuotaProviderType,
    account: String? = null,
): String {
    return quotaResult(provider, account)
}

internal fun SubscriptionOperations.subscription_tools_status(
    capability: AccountCapability? = null,
    model: String? = null,
): String {
    val settings = runCatching { QuotaSettingsState.getInstance() }.getOrNull()
    val accounts = settings?.accounts.orEmpty()
    val statuses =
        if (accounts.isEmpty() || settings == null) {
            ProviderCatalog.all.map { descriptor ->
                accountStatus(
                    id = descriptor.type.id,
                    type = descriptor.type,
                    name = descriptor.type.displayName,
                    label = descriptor.type.displayName,
                    isDefault = true,
                    allowFailover = false,
                    descriptor = descriptor,
                    capability = capability,
                    model = model,
                )
            }
        } else {
            accounts.mapNotNull { account ->
                val type = account.providerType() ?: return@mapNotNull null
                val descriptor = ProviderCatalog.get(type)
                accountStatus(
                    id = account.id,
                    type = type,
                    name = account.name,
                    label = settings.accountListLabel(account),
                    isDefault = account.isDefault,
                    allowFailover = account.allowFailover,
                    descriptor = descriptor,
                    capability = capability,
                    model = model,
                )
            }
        }
    return McpJson.accountToolsStatus(
        statuses,
        capability = capability?.name,
        model = model?.trim()?.takeIf { it.isNotEmpty() },
    )
}

internal fun SubscriptionOperations.quotaResult(
    type: QuotaProviderType,
    accountParam: String? = null,
): String {
    val registration =
        UsageQuotaMcpRegistry.get(type)
            ?: return errorResult(
                "${type.displayName} provides proxy access without quota tracking.",
            )
    val account =
        try {
            de.moritzf.quota.idea.settings.AccountResolver.resolve(
                type,
                accountParam,
                AccountCapability.QUOTA,
            )
        } catch (exception: de.moritzf.quota.idea.settings.AccountResolveException) {
            exception.rethrowIfCancellation()
            return errorResult(exception.message ?: "Account not found")
        }
    val usageService = QuotaUsageService.getInstance()
    usageService.refreshBlocking(account.id)

    val provider = usageService.providerForAccount(account.id)
    val error = provider?.getLastError()?.takeIf { it.isNotBlank() }
    if (provider?.isLastRefreshRateLimited() == true) {
        val message = error ?: "${type.displayName} quota request rate limited."
        return rateLimitedFallback(usageService, registration, account.id, message)
            ?: errorResult(message)
    }
    if (error != null && !provider.hasResponseForLastRefresh()) {
        return errorResult(error)
    }

    val payload = registration.jsonForAccount(usageService, type, account.id)
    if (payload.isNullOrBlank()) {
        return errorResult(error ?: registration.emptyMessage)
    }
    return payload
}

/** While the provider rate-limits usage reads, the last good response marked as stale. */
private fun rateLimitedFallback(
    usageService: QuotaUsageService,
    registration: UsageQuotaMcpRegistration,
    accountId: String,
    error: String,
): String? {
    val good = usageService.getLastGoodResponseWhileRateLimited(accountId) ?: return null
    return try {
        McpJson.rateLimitedQuota(
            registration.exportJson(good),
            error,
            usageService.getLastQuota(accountId)?.fetchedAt,
        )
    } catch (failure: Exception) {
        failure.rethrowIfCancellation()
        null
    }
}

internal fun SubscriptionOperations.accountStatus(
    id: String,
    type: QuotaProviderType,
    name: String,
    label: String,
    isDefault: Boolean,
    allowFailover: Boolean,
    descriptor: de.moritzf.quota.idea.common.ProviderDescriptor,
    capability: AccountCapability?,
    model: String?,
): McpAccountToolStatus {
    val caps = descriptor.capabilities
    val searchType = descriptor.webSearchType
    val webSearchAvailable = searchType != null && descriptor.isWebSearchConfiguredForAccount(id)
    val quotaConfigured = descriptor.isQuotaConfiguredForAccount(id)
    val image = caps.imageGeneration && descriptor.isImageGenerationConfiguredForAccount(id)
    val video = caps.videoGeneration && quotaConfigured
    val voice =
        (caps.speechToText || caps.textToSpeech) && descriptor.isVoiceConfiguredForAccount(id)
    val document = caps.documentToMarkdown && descriptor.isDocumentConfiguredForAccount(id)
    val vision = caps.vision && descriptor.isVisionConfiguredForAccount(id)
    val configured =
        when (capability) {
            null -> null
            AccountCapability.QUOTA -> caps.quota && quotaConfigured
            AccountCapability.WEB_SEARCH -> webSearchAvailable
            AccountCapability.WEB_FETCH -> caps.webFetch && webSearchAvailable
            AccountCapability.IMAGE_GENERATION -> image
            AccountCapability.IMAGE_EDIT -> caps.imageEdit && image
            AccountCapability.VIDEO_GENERATION -> video
            AccountCapability.SPEECH_TO_TEXT -> caps.speechToText && voice
            AccountCapability.TEXT_TO_SPEECH,
            AccountCapability.LIST_VOICES -> caps.textToSpeech && voice
            AccountCapability.DOCUMENT_TO_MARKDOWN -> document
            AccountCapability.VISION -> vision
            AccountCapability.PROXY ->
                caps.subscriptionProxy && descriptor.isProxyConfiguredForAccount(id)
        }
    val reason =
        when {
            capability != AccountCapability.WEB_SEARCH || webSearchAvailable -> null
            searchType == null -> "Web search is not offered for this provider."
            else -> descriptor.webSearchMissingReason
        }
    val quota = runCatching { QuotaUsageService.getInstance().getLastQuota(id) }.getOrNull()
    val op =
        de.moritzf.quota.idea.settings.OperationQuota.status(
            quota,
            capability ?: AccountCapability.QUOTA,
            model,
        )
    val now = kotlin.time.Clock.System.now()
    val snapshotAgeMs =
        op.fetchedAt?.let { fetched -> (now - fetched).inWholeMilliseconds.coerceAtLeast(0) }
    return McpAccountToolStatus(
        id = id,
        type = type.id,
        name = name,
        label = label,
        isDefault = isDefault,
        allowFailover = allowFailover,
        quotaConfigured = quotaConfigured,
        quotaSupported = caps.quota,
        proxySupported = caps.subscriptionProxy,
        webSearchAvailable = webSearchAvailable,
        webSearchType = searchType,
        webFetchAvailable = caps.webFetch && webSearchAvailable,
        imageGenerationAvailable = image,
        imageEditAvailable = caps.imageEdit && image,
        videoGenerationAvailable = video,
        speechToTextAvailable = caps.speechToText && voice,
        textToSpeechAvailable = caps.textToSpeech && voice,
        documentToMarkdownAvailable = document,
        visionAvailable = vision,
        operationConfigured = configured,
        reason = reason,
        snapshotAgeMs = snapshotAgeMs,
        fetchedAt = op.fetchedAt?.toString(),
        quotaAvailable =
            when {
                configured == false || quota is de.moritzf.quota.jetbrains.JetBrainsQuota -> null
                op.exhausted -> false
                op.usagePercent != null -> true
                else -> null
            },
        limitingPool = op.limitingPool.takeUnless { configured == false },
        usagePercent = op.usagePercent.takeUnless { configured == false },
        resetsAt = op.resetsAt?.toString().takeUnless { configured == false },
        exhaustionReason = op.reason.takeIf { configured != false && op.exhausted },
    )
}
