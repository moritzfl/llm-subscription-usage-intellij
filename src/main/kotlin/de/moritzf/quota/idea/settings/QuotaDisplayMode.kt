package de.moritzf.quota.idea.settings

import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation

enum class QuotaColorMode {
    USAGE,
    MONOCHROME,
    IDE_PROGRESS,
}

/** Rendering mode for the quota indicator. */
enum class QuotaDisplayMode {
    ICON_ONLY,
    PERCENTAGE_BAR,
    COMPACT_BARS,
    CAKE_DIAGRAM;

    override fun toString(): String =
        when (this) {
            ICON_ONLY -> message("settings.indicator.icon")
            PERCENTAGE_BAR -> message("settings.indicator.bar")
            COMPACT_BARS -> message("settings.indicator.compact")
            CAKE_DIAGRAM -> message("settings.indicator.cake")
        }

    companion object {
        @JvmStatic
        fun supportedFor(location: QuotaIndicatorLocation): List<QuotaDisplayMode> {
            return when (location) {
                QuotaIndicatorLocation.STATUS_BAR -> entries
                QuotaIndicatorLocation.MAIN_TOOLBAR -> listOf(ICON_ONLY, COMPACT_BARS, CAKE_DIAGRAM)
            }
        }

        @JvmStatic
        fun sanitizeFor(
            location: QuotaIndicatorLocation,
            displayMode: QuotaDisplayMode,
        ): QuotaDisplayMode {
            return if (displayMode in supportedFor(location)) displayMode else ICON_ONLY
        }

        @JvmStatic
        fun fromStorageValue(value: String?): QuotaDisplayMode {
            if (value.isNullOrBlank()) {
                return ICON_ONLY
            }

            val normalized = value.trim()
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
                ?: ICON_ONLY
        }
    }
}
