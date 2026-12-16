package de.moritzf.quota.idea.ui.indicator

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderType

enum class QuotaIndicatorSource(val providerType: QuotaProviderType? = null) {
    ANTIGRAVITY(QuotaProviderType.ANTIGRAVITY),
    AZURE(QuotaProviderType.AZURE),
    CLAUDE(QuotaProviderType.CLAUDE),
    CURSOR(QuotaProviderType.CURSOR),
    GITHUB(QuotaProviderType.GITHUB),
    JETBRAINS(QuotaProviderType.JETBRAINS),
    KIMI(QuotaProviderType.KIMI),
    LITELLM(QuotaProviderType.LITELLM),
    MINIMAX(QuotaProviderType.MINIMAX),
    MISTRAL(QuotaProviderType.MISTRAL),
    OPEN_AI(QuotaProviderType.OPEN_AI),
    OPEN_CODE(QuotaProviderType.OPEN_CODE),
    OLLAMA(QuotaProviderType.OLLAMA),
    SUPERGROK(QuotaProviderType.SUPERGROK),
    ZAI(QuotaProviderType.ZAI),
    LAST_USED;

    val storageId: String
        get() = providerType?.id ?: LAST_USED_ID

    override fun toString(): String =
        providerType?.displayName ?: message("settings.indicator.lastUsed")

    companion object {
        const val LAST_USED_ID: String = "last_used"

        fun forProvider(type: QuotaProviderType): QuotaIndicatorSource = entries.first {
            it.providerType == type
        }

        @JvmStatic
        fun fromStorageValue(value: String?): QuotaIndicatorSource {
            if (value.isNullOrBlank()) return OPEN_AI
            val trimmed = value.trim()
            val key = trimmed.lowercase()
            return entries.firstOrNull { it.storageId == key }
                ?: entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
                ?: OPEN_AI
        }
    }
}
