package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import de.moritzf.quota.idea.ui.indicator.QuotaPercentageIndicator
import de.moritzf.quota.idea.ui.indicator.QuotaUsageColors
import de.moritzf.quota.idea.ui.indicator.scaleIconToQuotaStatusSize
import java.awt.Dimension
import javax.swing.DefaultComboBoxModel

internal class IndicatorSettingsPanel {
    private val location = ComboBox(QuotaIndicatorLocation.entries.toTypedArray())
    private val display = ComboBox(QuotaDisplayMode.entries.toTypedArray())
    private val source = ComboBox<QuotaIndicatorSource>()
    private val icon = JBLabel()
    private val percentage =
        QuotaPercentageIndicator().apply {
            update("42% • 2h 9m", 0.42, QuotaUsageColors.GREEN, periodElapsedFraction = 0.55)
        }
    private val hint = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private var preferredMode = QuotaDisplayMode.ICON_ONLY
    private var updating = false
    private var available = emptyList<QuotaIndicatorSource>()
    private var apiOnly = false

    val component = panel {
        row(message("settings.indicator.location")) { cell(location) }
        row(message("settings.indicator.display")) { cell(display) }
        row(message("settings.indicator.source")) { cell(source) }
        row { statusCell(hint) }
        group(message("settings.indicator.preview")) {
            row {
                cell(icon)
                cell(percentage)
            }
            row { comment(message("settings.indicator.help"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
    }

    init {
        listOf(location, display, source).forEach {
            it.preferredSize = Dimension(JBUI.scale(220), it.preferredSize.height)
        }
        location.addActionListener { updateDisplayModes() }
        display.addActionListener {
            if (!updating) {
                preferredMode = display.item
                updatePreview()
            }
        }
        source.addActionListener { if (!updating) updatePreview() }
    }

    fun reset(state: QuotaSettingsState) {
        preferredMode = state.displayMode()
        location.selectedItem = state.location()
        updateDisplayModes()
        updateAccounts(state.accounts, state.source())
    }

    fun updateAccounts(
        accounts: List<ProviderAccount>,
        selected: QuotaIndicatorSource = source.item,
    ) {
        available =
            accounts
                .mapNotNull { account ->
                    account
                        .providerType()
                        ?.takeIf { ProviderCatalog.get(it).capabilities.quota }
                        ?.let(QuotaIndicatorSource::forProvider)
                }
                .distinct()
        apiOnly = accounts.isNotEmpty() && available.isEmpty()
        // Keep a saved preference when its provider is temporarily absent.
        val choices = listOf(QuotaIndicatorSource.LAST_USED) + available + selected
        updating = true
        try {
            source.model = DefaultComboBoxModel(choices.distinct().toTypedArray())
            source.selectedItem = selected
        } finally {
            updating = false
        }
        updatePreview()
    }

    private fun updateDisplayModes() {
        updating = true
        try {
            display.model =
                DefaultComboBoxModel(QuotaDisplayMode.supportedFor(location.item).toTypedArray())
            display.selectedItem = QuotaDisplayMode.sanitizeFor(location.item, preferredMode)
        } finally {
            updating = false
        }
        updatePreview()
    }

    private fun updatePreview() {
        val mode = if (apiOnly) QuotaDisplayMode.ICON_ONLY else display.item
        display.isEnabled = !apiOnly
        source.isEnabled = available.isNotEmpty()
        icon.isVisible = mode != QuotaDisplayMode.PERCENTAGE_BAR
        percentage.isVisible = !icon.isVisible
        icon.icon =
            if (mode == QuotaDisplayMode.CAKE_DIAGRAM)
                scaleIconToQuotaStatusSize(QuotaIcons.CAKE_40, icon)
            else QuotaIcons.STATUS
        val selected = source.selectedItem as? QuotaIndicatorSource ?: return
        hint.text =
            wrappingHtml(
                when {
                    apiOnly -> message("settings.indicator.apiOnly")
                    available.isEmpty() -> message("settings.indicator.empty")
                    selected == QuotaIndicatorSource.LAST_USED ->
                        message("settings.indicator.lastUsed")
                    selected !in available ->
                        message("settings.indicator.fallback", selected, available.first())
                    else -> message("settings.indicator.default", selected)
                },
            )
    }

    fun isModified(state: QuotaSettingsState): Boolean =
        location.item != state.location() ||
            display.item != state.displayMode() ||
            source.item != state.source()

    fun applyTo(draft: QuotaSettingsState) {
        draft.setLocation(location.item)
        draft.setDisplayMode(display.item)
        draft.setSource(source.item)
    }
}
