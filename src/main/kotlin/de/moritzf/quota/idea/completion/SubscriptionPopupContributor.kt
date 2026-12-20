package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.AutoCompletionPolicy
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.QuotaSettingsState

/** Reuse an existing insert when IntelliJ builds a lookup. Never block the popup on inference. */
class SubscriptionPopupContributor : CompletionContributor() {
    override fun fillCompletionVariants(
        parameters: CompletionParameters,
        result: CompletionResultSet,
    ) {
        val state = QuotaSettingsState.getInstance()
        val prefs = state.inlinePreferences
        if (!prefs.syncLookup || parameters.completionType != CompletionType.BASIC) return
        val config = state.completionProfile.config()
        if (!config.enabled) return
        val editor = parameters.editor
        val psi = parameters.originalFile
        val file = psi.virtualFile ?: return
        val rules = CompletionFiles.forPreferences(prefs) ?: return
        if (
            psi.project.completionPaused() ||
                !TrustedProjects.isProjectTrusted(psi.project) ||
                !rules.accepts(psi.project, file, psi.language.id)
        )
            return
        val document = editor.document
        val pos = parameters.offset
        if (pos !in 0..document.textLength) return
        val budget = config.maxPromptChars
        val context =
            FimContext(
                FimSchema.UNKNOWN_CHAT,
                document.getText(TextRange(maxOf(0, pos - budget), pos)),
                document.getText(TextRange(pos, minOf(document.textLength, pos + budget / 3))),
                file.name,
                languageHint = file.extension ?: psi.language.id,
            )
        val insert = service<EditorCompletionService>().lookup(editor, context, pos) ?: return
        val prefix = result.prefixMatcher.prefix
        if (!context.prefix.endsWith(prefix)) return
        val item =
            LookupElementBuilder.create(prefix + insert)
                .withPresentableText(prefix + insert.substringBefore('\n'))
                .withTypeText(message("settings.displayName"), true)
                .withAutoCompletionPolicy(AutoCompletionPolicy.NEVER_AUTOCOMPLETE)
        item.putUserData(OWN_ITEM, true)
        result.addElement(item)
    }

    internal companion object {
        val OWN_ITEM = Key.create<Boolean>("de.moritzf.subscriptionCompletion")
    }
}
