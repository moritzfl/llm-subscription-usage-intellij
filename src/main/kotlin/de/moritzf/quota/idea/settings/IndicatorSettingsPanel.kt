package de.moritzf.quota.idea.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaProviderRegistry
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.ComboTextRenderer
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorLocation
import de.moritzf.quota.idea.ui.indicator.QuotaIndicatorSource
import javax.swing.ButtonGroup
import javax.swing.DefaultComboBoxModel

internal class IndicatorSettingsPanel(openAccounts: () -> Unit) {
    private var location = QuotaIndicatorLocation.STATUS_BAR
    private var preferredMode = QuotaDisplayMode.ICON_ONLY
    private var apiOnly = false
    private var available = emptyMap<QuotaIndicatorSource, List<ProviderAccount>>()

    // A temporary move to the toolbar must not discard the status bar choice.
    private val displayMode: QuotaDisplayMode
        get() = QuotaDisplayMode.sanitizeFor(location, preferredMode)

    private val multipleProviders: Boolean
        get() =
            location == QuotaIndicatorLocation.STATUS_BAR &&
                displayMode == QuotaDisplayMode.COMPACT_BARS

    private val locations = WrappingChoices()
    private val locationGroup = ButtonGroup()
    private val locationButtons =
        QuotaIndicatorLocation.entries.associateWith { choice ->
            JBRadioButton(choice.toString()).apply {
                locationGroup.add(this)
                locations.add(this)
                addActionListener {
                    this@IndicatorSettingsPanel.location = choice
                    updateDisplay()
                }
            }
        }
    private val styles = IndicatorStyleChoices {
        preferredMode = it
        updateDisplay()
    }
    private val remainingQuota =
        JBCheckBox(message("settings.indicator.remaining")).apply {
            addActionListener { styles.showRemainingQuota(isSelected) }
        }
    private val monochromeQuota =
        JBCheckBox(message("settings.indicator.monochrome")).apply {
            addActionListener { styles.showMonochromeQuota(isSelected) }
        }
    private val source =
        ComboBox(arrayOf(QuotaIndicatorSource.LAST_USED)).apply {
            accessibleContext.accessibleName = message("settings.indicator.source")
            renderer =
                ComboTextRenderer<QuotaIndicatorSource> { choice ->
                    if (choice != QuotaIndicatorSource.LAST_USED && choice !in available)
                        message("settings.indicator.unavailable", choice)
                    else choice.toString()
                }
            addActionListener { updateSource() }
        }
    private val compactChecks =
        QuotaProviderRegistry.defaultProviderOrder().associate { type ->
            type.id to JBCheckBox(type.displayName).apply { addActionListener { updateSource() } }
        }
    private val manage = ActionLink(message("settings.accounts.manage")) { openAccounts() }
    private val controls = WrappingChoices()
    private val hint = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }

    val component = panel {
        group(message("settings.indicator.location"), indent = false) {
            row { cell(locations).align(AlignX.FILL).resizableColumn() }
            indent {
                row { comment(message("settings.indicator.help"), MAX_LINE_LENGTH_WORD_WRAP) }
            }
        }
        group(message("settings.indicator.display")) {
            row { cell(styles).align(AlignX.FILL).resizableColumn() }
            row { cell(remainingQuota) }
            row {
                comment(message("settings.indicator.remaining.help"), MAX_LINE_LENGTH_WORD_WRAP)
            }
            row { cell(monochromeQuota) }
            row {
                comment(message("settings.indicator.monochrome.help"), MAX_LINE_LENGTH_WORD_WRAP)
            }
            row { comment(message("settings.indicator.tracks"), MAX_LINE_LENGTH_WORD_WRAP) }
        }
        group(message("settings.indicator.source"), indent = false) {
            row { cell(controls).align(AlignX.FILL).resizableColumn() }
            indent { row { statusCell(hint) } }
        }
    }

    fun reset(state: QuotaSettingsState) {
        location = state.location()
        locationButtons.getValue(location).isSelected = true
        preferredMode = state.displayMode()
        remainingQuota.isSelected = state.showRemainingQuota
        monochromeQuota.isSelected = state.monochromeQuotaDisplay
        styles.showRemainingQuota(state.showRemainingQuota)
        styles.showMonochromeQuota(state.monochromeQuotaDisplay)
        compactChecks.forEach { (id, box) ->
            box.isSelected = id in state.compactIndicatorProviders
        }
        updateAccounts(state.accounts, state.source())
    }

    fun updateAccounts(
        accounts: List<ProviderAccount>,
        selected: QuotaIndicatorSource = source.item,
    ) {
        apiOnly = accounts.hasOnlyApiConnections()
        available =
            accounts
                .mapNotNull { account ->
                    val type = account.quotaType() ?: return@mapNotNull null
                    QuotaIndicatorSource.forProvider(type) to account
                }
                .groupBy({ it.first }, { it.second })
        // Show a saved but unavailable pin without offering it as a new choice.
        val choices = listOf(QuotaIndicatorSource.LAST_USED) + available.keys
        source.model =
            DefaultComboBoxModel(choices.toTypedArray()).apply { selectedItem = selected }
        source.prototypeDisplayValue = selected.takeUnless { it in choices }
        source.isEnabled = available.isNotEmpty()
        updateDisplay()
    }

    private fun updateDisplay() {
        styles.showSelection(location, displayMode, apiOnly)
        controls.removeAll()
        if (multipleProviders && !apiOnly) {
            available.keys.forEach { controls.add(compactChecks.getValue(it.storageId)) }
        } else {
            controls.add(source)
        }
        controls.add(manage)
        controls.revalidate()
        controls.repaint()
        updateSource()
    }

    private fun updateSource() {
        val selected = source.item
        styles.showSource(selected.providerType)
        val accounts = available[selected].orEmpty()
        val description =
            when {
                apiOnly -> message("settings.indicator.apiOnly")
                available.isEmpty() -> message("settings.indicator.empty")
                multipleProviders ->
                    if (available.keys.any { compactChecks.getValue(it.storageId).isSelected })
                        message("settings.indicator.compact.source")
                    else message("settings.indicator.compact.empty")
                selected == QuotaIndicatorSource.LAST_USED ->
                    message(
                        "settings.indicator.lastUsed.help",
                        QuotaUsageService.MIN_USAGE_INCREASE * 100,
                    )
                accounts.isEmpty() ->
                    message("settings.indicator.fallback", selected, available.keys.first())
                accounts.size == 1 -> message("settings.indicator.default", selected)
                else -> {
                    val default = accounts.firstOrNull { it.isDefault } ?: accounts.first()
                    message("settings.indicator.named", selected, default.name)
                }
            }
        hint.text = wrappingHtml(description)
        source.accessibleContext.accessibleDescription = description
    }

    private fun compactProviders() = compactChecks.filterValues { it.isSelected }.keys.toList()

    fun isModified(state: QuotaSettingsState): Boolean =
        location != state.location() ||
            displayMode != state.displayMode() ||
            remainingQuota.isSelected != state.showRemainingQuota ||
            monochromeQuota.isSelected != state.monochromeQuotaDisplay ||
            source.item != state.source() ||
            compactProviders() != state.compactIndicatorProviders

    fun applyTo(draft: QuotaSettingsState) {
        draft.setLocation(location)
        draft.setDisplayMode(displayMode)
        draft.showRemainingQuota = remainingQuota.isSelected
        draft.monochromeQuotaDisplay = monochromeQuota.isSelected
        draft.setSource(source.item)
        draft.compactIndicatorProviders = compactProviders().toMutableList()
    }

    fun dispose() = styles.dispose()
}
