package de.moritzf.quota.idea.ui.indicator

import de.moritzf.quota.idea.common.QuotaBundle.message

/** Preferred host for the quota indicator UI. */
enum class QuotaIndicatorLocation {
    STATUS_BAR,
    MAIN_TOOLBAR;

    override fun toString(): String =
        when (this) {
            STATUS_BAR -> message("settings.indicator.statusBar")
            MAIN_TOOLBAR -> message("settings.indicator.toolbar")
        }

    companion object {
        @JvmStatic
        fun fromStorageValue(value: String?): QuotaIndicatorLocation {
            if (value.isNullOrBlank()) {
                return STATUS_BAR
            }

            val normalized = value.trim()
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
                ?: STATUS_BAR
        }
    }
}
