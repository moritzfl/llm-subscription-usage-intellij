package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.AutoCompletionPolicy
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Key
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
        val completion = service<EditorCompletionService>()
        if (!completion.hasHistory(editor)) return
        val rules = CompletionFiles.forPreferences(prefs) ?: return
        val pos = parameters.offset
        val context = rules.localContext(psi, editor.document, pos, config.maxPromptChars) ?: return
        val insert = completion.lookup(editor, context, pos) ?: return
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
