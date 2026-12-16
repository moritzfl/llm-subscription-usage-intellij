package de.moritzf.quota.idea.ui.indicator

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/** Central icon references used by the plugin UI. */
object QuotaIcons {
    @JvmField val LITELLM: Icon = IconLoader.getIcon("/icons/litellm.svg", QuotaIcons::class.java)
    @JvmField
    val COMPATIBLE: Icon = IconLoader.getIcon("/icons/compatible.svg", QuotaIcons::class.java)
    @JvmField
    val ANTIGRAVITY: Icon = IconLoader.getIcon("/icons/antigravity.svg", QuotaIcons::class.java)
    @JvmField val AZURE: Icon = IconLoader.getIcon("/icons/azure.svg", QuotaIcons::class.java)
    @JvmField val STATUS: Icon = IconLoader.getIcon("/icons/quota.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_0: Icon = IconLoader.getIcon("/icons/clock_loader_0.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_5: Icon = IconLoader.getIcon("/icons/clock_loader_5.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_10: Icon = IconLoader.getIcon("/icons/clock_loader_10.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_15: Icon = IconLoader.getIcon("/icons/clock_loader_15.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_20: Icon = IconLoader.getIcon("/icons/clock_loader_20.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_25: Icon = IconLoader.getIcon("/icons/clock_loader_25.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_30: Icon = IconLoader.getIcon("/icons/clock_loader_30.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_35: Icon = IconLoader.getIcon("/icons/clock_loader_35.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_40: Icon = IconLoader.getIcon("/icons/clock_loader_40.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_45: Icon = IconLoader.getIcon("/icons/clock_loader_45.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_50: Icon = IconLoader.getIcon("/icons/clock_loader_50.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_55: Icon = IconLoader.getIcon("/icons/clock_loader_55.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_60: Icon = IconLoader.getIcon("/icons/clock_loader_60.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_65: Icon = IconLoader.getIcon("/icons/clock_loader_65.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_70: Icon = IconLoader.getIcon("/icons/clock_loader_70.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_75: Icon = IconLoader.getIcon("/icons/clock_loader_75.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_80: Icon = IconLoader.getIcon("/icons/clock_loader_80.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_85: Icon = IconLoader.getIcon("/icons/clock_loader_85.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_90: Icon = IconLoader.getIcon("/icons/clock_loader_90.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_95: Icon = IconLoader.getIcon("/icons/clock_loader_95.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_100: Icon = IconLoader.getIcon("/icons/clock_loader_100.svg", QuotaIcons::class.java)
    @JvmField
    val CAKE_UNKNOWN: Icon =
        IconLoader.getIcon("/icons/clock_loader_unknown.svg", QuotaIcons::class.java)

    /** Round up to the next five percent, reserving the full circle for an exhausted quota. */
    internal fun cake(percent: Int): Icon =
        when {
            percent < 0 -> CAKE_UNKNOWN
            percent == 0 -> CAKE_0
            percent <= 5 -> CAKE_5
            percent <= 10 -> CAKE_10
            percent <= 15 -> CAKE_15
            percent <= 20 -> CAKE_20
            percent <= 25 -> CAKE_25
            percent <= 30 -> CAKE_30
            percent <= 35 -> CAKE_35
            percent <= 40 -> CAKE_40
            percent <= 45 -> CAKE_45
            percent <= 50 -> CAKE_50
            percent <= 55 -> CAKE_55
            percent <= 60 -> CAKE_60
            percent <= 65 -> CAKE_65
            percent <= 70 -> CAKE_70
            percent <= 75 -> CAKE_75
            percent <= 80 -> CAKE_80
            percent <= 85 -> CAKE_85
            percent <= 90 -> CAKE_90
            percent < 100 -> CAKE_95
            else -> CAKE_100
        }

    @JvmField val CLAUDE: Icon = IconLoader.getIcon("/icons/claude.svg", QuotaIcons::class.java)
    @JvmField val CURSOR: Icon = IconLoader.getIcon("/icons/cursor.svg", QuotaIcons::class.java)
    @JvmField val OPENAI: Icon = IconLoader.getIcon("/icons/openai.svg", QuotaIcons::class.java)
    @JvmField val OPENCODE: Icon = IconLoader.getIcon("/icons/opencode.svg", QuotaIcons::class.java)
    @JvmField val OLLAMA: Icon = IconLoader.getIcon("/icons/ollama.svg", QuotaIcons::class.java)
    @JvmField val ZAI: Icon = IconLoader.getIcon("/icons/zai.svg", QuotaIcons::class.java)
    @JvmField val MINIMAX: Icon = IconLoader.getIcon("/icons/minimax.svg", QuotaIcons::class.java)
    @JvmField val MISTRAL: Icon = IconLoader.getIcon("/icons/mistral.svg", QuotaIcons::class.java)
    @JvmField val KIMI: Icon = IconLoader.getIcon("/icons/kimi.svg", QuotaIcons::class.java)
    @JvmField val GITHUB: Icon = IconLoader.getIcon("/icons/github.svg", QuotaIcons::class.java)
    @JvmField
    val JETBRAINS: Icon = IconLoader.getIcon("/icons/jetbrains.svg", QuotaIcons::class.java)
    @JvmField
    val SUPERGROK: Icon = IconLoader.getIcon("/icons/supergrok.svg", QuotaIcons::class.java)
}
