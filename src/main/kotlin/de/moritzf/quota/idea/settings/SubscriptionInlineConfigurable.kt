package de.moritzf.quota.idea.settings

import com.intellij.lang.Language
import com.intellij.openapi.options.UnnamedConfigurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.MAX_LINE_LENGTH_WORD_WRAP
import com.intellij.ui.dsl.builder.panel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.CompletionFiles
import java.util.regex.PatternSyntaxException
import javax.swing.event.DocumentEvent

class SubscriptionInlineConfigurable : UnnamedConfigurable {
    private val policy = ComboBox(CompletionPolicy.entries.map { it.name }.toTypedArray())
    private val automatic = JBCheckBox(message("settings.completion.automatic"))
    private val multiline = JBCheckBox(message("settings.completion.multiline"))
    private val comments = JBCheckBox(message("settings.completion.comments"))
    private val lookup = JBCheckBox(message("settings.completion.lookup"))
    private val related = JBCheckBox(message("settings.completion.related"))
    private val exclusions = JBTextField()
    private val search = JBTextField()
    private val languages =
        Language.getRegisteredLanguages()
            .filter { it.associatedFileType != null && it.id.isNotBlank() }
            .sortedBy { it.displayName.lowercase() }
            .associate { it.id to JBCheckBox(it.displayName) }
    private var unavailable = emptySet<String>()

    init {
        policy.renderModels { message("settings.completion.policy.$it") }
        search.document.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    val query = search.text.trim()
                    languages.forEach { (id, box) ->
                        box.isVisible = box.text.contains(query, true) || id.contains(query, true)
                    }
                }
            },
        )
    }

    override fun createComponent() = panel {
        group(message("settings.displayName")) {
            row {
                link(message("settings.completion.configure")) {
                    JetBrainsAiSettingsNavigator.openCompletion(policy)
                }
            }
            row { cell(automatic) }
            row(message("settings.completion.policy")) { cell(policy) }
            row { comment(message("settings.completion.policy.help"), MAX_LINE_LENGTH_WORD_WRAP) }
            row { cell(multiline) }
            row { cell(comments) }
            row { cell(lookup) }
            row { comment(message("settings.completion.lookup.help"), MAX_LINE_LENGTH_WORD_WRAP) }
            row { cell(related) }
            row { comment(message("settings.completion.related.help"), MAX_LINE_LENGTH_WORD_WRAP) }
            row(message("settings.completion.exclusions")) {
                cell(exclusions).align(AlignX.FILL).resizableColumn()
            }
            row {
                comment(message("settings.completion.exclusions.help"), MAX_LINE_LENGTH_WORD_WRAP)
            }
            collapsibleGroup(message("settings.completion.languages")) {
                row(message("settings.completion.filter")) {
                    cell(search).align(AlignX.FILL).resizableColumn()
                    link(message("settings.completion.all")) { selectVisible(true) }
                    link(message("settings.completion.none")) { selectVisible(false) }
                }
                row {
                    cell(WrappingChoices().apply { languages.values.forEach(::add) })
                        .align(AlignX.FILL)
                        .resizableColumn()
                }
            }
        }
    }

    private fun selectVisible(selected: Boolean) {
        languages.values.filter { it.isVisible }.forEach { it.isSelected = selected }
    }

    override fun reset() {
        search.text = ""
        val settings = QuotaSettingsState.getInstance().inlinePreferences
        policy.selectedItem = settings.policy.name
        automatic.isSelected = settings.automatic
        multiline.isSelected = settings.multiline
        comments.isSelected = settings.comments
        lookup.isSelected = settings.syncLookup
        related.isSelected = settings.relatedFiles
        exclusions.text = settings.exclusions
        val excluded = settings.disabledLanguages.split(',').filter(String::isNotEmpty).toSet()
        unavailable = excluded - languages.keys
        languages.forEach { (id, box) -> box.isSelected = id !in excluded }
    }

    private fun current() =
        InlinePreferences(
            policy = CompletionPolicy.valueOf(policy.selectedItem as String),
            automatic = automatic.isSelected,
            multiline = multiline.isSelected,
            comments = comments.isSelected,
            syncLookup = lookup.isSelected,
            relatedFiles = related.isSelected,
            disabledLanguages =
                (unavailable + languages.filterValues { !it.isSelected }.keys)
                    .sorted()
                    .joinToString(","),
            exclusions = exclusions.text.trim(),
        )

    override fun isModified() = current() != QuotaSettingsState.getInstance().inlinePreferences

    override fun apply() {
        val next = current()
        try {
            CompletionFiles(next)
        } catch (failure: PatternSyntaxException) {
            settingsError(
                message("settings.completion.exclusions.invalid", failure.pattern),
                exclusions,
            )
        }
        val state = QuotaSettingsState.getInstance()
        SettingsApplyCoordinator(state)
            .apply(QuotaSettingsDraft.from(state).copy(inlinePreferences = next))
    }
}
