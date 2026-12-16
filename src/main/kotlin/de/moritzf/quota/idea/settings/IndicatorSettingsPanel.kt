package de.moritzf.quota.idea.settings

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import de.moritzf.quota.idea.common.ProviderCatalog
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import javax.swing.ButtonGroup
import javax.swing.JSlider

internal class IndicatorSettingsPanel(openAccounts: () -> Unit) {
    private var location = QuotaIndicatorLocation.STATUS_BAR
    private var preferredMode = QuotaDisplayMode.ICON_ONLY
    private var source = QuotaIndicatorSource.LAST_USED
    private var lastUsed = lazyOf(QuotaIndicatorSource.OPEN_AI)

    // A temporary move to the toolbar must not discard the status bar choice.
    private val displayMode: QuotaDisplayMode
        get() = QuotaDisplayMode.sanitizeFor(location, preferredMode)

    private val locations = WrappingChoices()
    private val locationButtons =
        locations.options(QuotaIndicatorLocation.entries) {
            location = it
            updateDisplay()
        }
    private val styles = IndicatorStyleChoices { preferredMode = it }
    private val sampleUsage = JSlider(0, 100, 40)
    private val samplePercent = JBLabel(message("settings.indicator.percent", 100))
    private val sampleLabel = JBLabel(message("settings.indicator.sample"))
    private val sources = WrappingChoices()
    private val hint = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private var apiOnly = false
    private var available = emptyMap<QuotaIndicatorSource, List<ProviderAccount>>()

    val component = panel {
        group(message("settings.indicator.location"), indent = false) {
            row { cell(locations).align(AlignX.FILL).resizableColumn() }
            indent {
                row { comment(message("settings.indicator.help"), MAX_LINE_LENGTH_WORD_WRAP) }
            }
        }
        group(message("settings.indicator.display")) {
            row { cell(styles).align(AlignX.FILL).resizableColumn() }
            row { cell(sampleRow()).align(AlignX.FILL).resizableColumn() }.topGap(TopGap.SMALL)
            row { comment(message("settings.indicator.tracks"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
        group(message("settings.indicator.source"), indent = false) {
            row { cell(sources).align(AlignX.FILL).resizableColumn() }
            indent {
                row { statusCell(hint) }
                row { link(message("settings.accounts.manage")) { openAccounts() } }
            }
        }
    }

    private fun sampleRow() =
        BorderLayoutPanel(10, 0).apply {
            isOpaque = false
            sampleLabel.labelFor = sampleUsage
            sampleUsage.isOpaque = false
            UIUtil.setSliderIsFilled(sampleUsage, true)
            sampleUsage.accessibleContext.accessibleDescription =
                message("settings.indicator.tracks")
            sampleUsage.addChangeListener { updatePreview() }
            // Reserve the widest value so the slider does not move while dragging.
            samplePercent.preferredSize = samplePercent.preferredSize
            addToLeft(sampleLabel)
            addToCenter(sampleUsage)
            addToRight(samplePercent)
        }

    fun reset(state: QuotaSettingsState) {
        location = state.location()
        locationButtons.getValue(location).isSelected = true
        preferredMode = state.displayMode()
        source = state.source()
        lastUsed = lazy(state::lastUsedSource)
        updateAccounts(state.accounts)
    }

    fun updateAccounts(accounts: List<ProviderAccount>) {
        apiOnly = accounts.hasOnlyApiConnections()
        available =
            accounts
                .mapNotNull { account ->
                    val type = account.providerType() ?: return@mapNotNull null
                    if (!ProviderCatalog.get(type).capabilities.quota) return@mapNotNull null
                    QuotaIndicatorSource.forProvider(type) to account
                }
                .groupBy({ it.first }, { it.second })
        // Keep the selected preference visible even if its provider was removed in Accounts.
        val choices = linkedSetOf(QuotaIndicatorSource.LAST_USED) + available.keys + source
        val buttons =
            sources.options(choices) {
                source = it
                updateSource()
            }
        buttons.forEach { (choice, button) ->
            val missing = choice != QuotaIndicatorSource.LAST_USED && choice !in available
            if (missing) button.text = message("settings.indicator.unavailable", choice)
            button.isEnabled = available.isNotEmpty() && !missing
            button.isSelected = choice == source
        }
        updateDisplay()
        updateSource()
    }

    private fun updateDisplay() {
        styles.showSelection(location, displayMode, apiOnly)
        sampleLabel.isEnabled = !apiOnly
        sampleUsage.isEnabled = !apiOnly
        samplePercent.isEnabled = !apiOnly
    }

    private fun updatePreview() {
        val requested = if (source == QuotaIndicatorSource.LAST_USED) lastUsed.value else source
        val preview = requested.takeIf { it in available } ?: available.keys.firstOrNull()
        samplePercent.text = message("settings.indicator.percent", sampleUsage.value)
        styles.preview(preview?.providerType, sampleUsage.value)
    }

    private fun updateSource() {
        updatePreview()
        val accounts = available[source].orEmpty()
        hint.text =
            wrappingHtml(
                when {
                    apiOnly -> message("settings.indicator.apiOnly")
                    available.isEmpty() -> message("settings.indicator.empty")
                    source == QuotaIndicatorSource.LAST_USED ->
                        message("settings.indicator.lastUsed.help")
                    accounts.isEmpty() ->
                        message("settings.indicator.fallback", source, available.keys.first())
                    accounts.size == 1 -> message("settings.indicator.default", source)
                    else -> {
                        val default = accounts.firstOrNull { it.isDefault } ?: accounts.first()
                        message("settings.indicator.named", source, default.name)
                    }
                },
            )
    }

    fun isModified(state: QuotaSettingsState): Boolean =
        location != state.location() ||
            displayMode != state.displayMode() ||
            source != state.source()

    fun applyTo(draft: QuotaSettingsState) {
        draft.setLocation(location)
        draft.setDisplayMode(displayMode)
        draft.setSource(source)
    }
}

private fun <T> WrappingChoices.options(
    values: Collection<T>,
    select: (T) -> Unit,
): Map<T, JBRadioButton> {
    removeAll()
    val group = ButtonGroup()
    val buttons = values.associateWith { value ->
        JBRadioButton(value.toString()).apply {
            group.add(this)
            addActionListener { select(value) }
            this@options.add(this)
        }
    }
    revalidate()
    repaint()
    return buttons
}
