package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.inline.completion.DebouncedInlineCompletionProvider
import com.intellij.codeInsight.inline.completion.InlineCompletion
import com.intellij.codeInsight.inline.completion.InlineCompletionEvent
import com.intellij.codeInsight.inline.completion.InlineCompletionProviderID
import com.intellij.codeInsight.inline.completion.InlineCompletionProviderPresentation
import com.intellij.codeInsight.inline.completion.InlineCompletionRequest
import com.intellij.codeInsight.inline.completion.elements.InlineCompletionGrayTextElement
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSingleSuggestion
import com.intellij.codeInsight.inline.completion.suggestion.InlineCompletionSuggestion
import com.intellij.codeInsight.inline.completion.tooltip.InlineCompletionTooltipFactory
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.psi.PsiDocumentManager
import de.moritzf.proxy.fim.CompletionSanitizer
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.QuotaUiUtil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val subscriptionId =
    InlineCompletionProviderID("de.moritzf.quota.idea.completion.SubscriptionInlineProvider")

@Suppress("UnstableApiUsage")
class SubscriptionInlineProvider : DebouncedInlineCompletionProvider() {
    override val id = subscriptionId
    override val providerPresentation =
        object : InlineCompletionProviderPresentation {
            override fun getTooltip(project: Project?) =
                InlineCompletionTooltipFactory.defaultProviderTooltip(
                    message(
                        "settings.completion.tooltip",
                        QuotaUiUtil.escapeHtml(
                            QuotaSettingsState.getInstance().completionProfile.modelId,
                        ),
                    ),
                    null,
                    listOfNotNull(
                            OpenCompletionSettings(),
                            ActionManager.getInstance()
                                .getAction("openai.usage.quota.pauseCompletion"),
                        )
                        .toTypedArray(),
                )
        }

    override fun isEnabled(event: InlineCompletionEvent): Boolean {
        val settings = QuotaSettingsState.getInstance()
        if (!settings.completionProfile.config().enabled) return false
        val preferences = settings.inlinePreferences
        val editor =
            when (event) {
                is InlineCompletionEvent.DirectCall -> event.editor
                is InlineCompletionEvent.ManualCall -> event.editor
                is InlineCompletionEvent.DocumentChange -> event.editor
                is InlineCompletionEvent.Backspace -> event.editor
                is InlineCompletionEvent.LookupChange ->
                    if (preferences.syncLookup) event.editor else return false
                else -> return false
            }
        if (!manual(event) && !preferences.automatic) return false
        if (
            editor.isDisposed ||
                editor.isViewer ||
                editor.caretModel.caretCount != 1 ||
                editor.selectionModel.hasSelection()
        )
            return false
        val project = editor.project ?: return false
        if (
            project.isDisposed ||
                project.completionPaused() ||
                !TrustedProjects.isProjectTrusted(project)
        )
            return false
        val document = editor.document
        val file = FileDocumentManager.getInstance().getFile(document) ?: return false
        val language =
            PsiDocumentManager.getInstance(project).getCachedPsiFile(document)?.language?.id
                ?: (file.fileType as? LanguageFileType)?.language?.id
                ?: ""
        // IntelliJ selects the first enabled provider. Leave excluded files to other providers.
        if (CompletionFiles.forPreferences(preferences)?.accepts(project, file, language) != true)
            return false
        if (
            event is InlineCompletionEvent.Backspace &&
                !service<EditorCompletionService>().hasHistory(editor)
        )
            return false
        return true
    }

    override fun restartOn(event: InlineCompletionEvent) =
        event is InlineCompletionEvent.ManualCall ||
            (event is InlineCompletionEvent.LookupChange &&
                QuotaSettingsState.getInstance().inlinePreferences.syncLookup)

    override suspend fun getDebounceDelay(request: InlineCompletionRequest): Duration =
        if (request.event is InlineCompletionEvent.Backspace) Duration.ZERO
        else
            service<EditorCompletionService>()
                .pacing
                .delayMillis(
                    manual(request.event),
                    QuotaSettingsState.getInstance().inlinePreferences.policy ==
                        CompletionPolicy.CREATIVE,
                )
                .milliseconds

    private fun manual(event: InlineCompletionEvent) =
        event is InlineCompletionEvent.DirectCall || event is InlineCompletionEvent.ManualCall

    override suspend fun getSuggestionDebounced(
        request: InlineCompletionRequest,
    ): InlineCompletionSuggestion {
        val settings = QuotaSettingsState.getInstance()
        val profile = settings.completionProfile
        val prefs = settings.inlinePreferences
        val config = profile.config()
        val explicit = manual(request.event)
        if (!config.enabled || (!explicit && !prefs.automatic))
            return InlineCompletionSuggestion.Empty
        val rules = CompletionFiles.forPreferences(prefs) ?: return InlineCompletionSuggestion.Empty
        val doc = request.document
        val stamp = doc.modificationStamp
        val snapshot =
            readAction {
                val project = request.file.project
                val file = request.file.virtualFile ?: return@readAction null
                if (
                    project.isDisposed ||
                        project.completionPaused() ||
                        !TrustedProjects.isProjectTrusted(project) ||
                        !rules.accepts(project, file, request.file.language.id)
                )
                    return@readAction null
                val pos = request.endOffset
                if (pos !in 0..doc.textLength) return@readAction null
                val budget = config.maxPromptChars
                val prefix = doc.getText(TextRange(maxOf(0, pos - budget), pos))
                val suffix = doc.getText(TextRange(pos, minOf(doc.textLength, pos + budget / 3)))
                val language = file.extension ?: request.file.language.id
                if (!prefs.comments && CompletionSanitizer.isCommentHole(prefix, language))
                    return@readAction null
                if (!explicit && !InsertionFilter.shouldRequest(prefix, suffix, prefs.policy))
                    return@readAction null
                if (
                    request.lookupElement?.getUserData(SubscriptionPopupContributor.OWN_ITEM) ==
                        true
                )
                    return@readAction null
                val lookup = request.lookupElement?.lookupString
                val continuation =
                    if (lookup != null && prefs.syncLookup) {
                        val typed = prefix.takeLastWhile { it.isJavaIdentifierPart() }
                        if (typed.isEmpty() || !lookup.startsWith(typed)) return@readAction null
                        lookup.removePrefix(typed)
                    } else ""
                val local =
                    FimContext(
                        FimSchema.UNKNOWN_CHAT,
                        prefix,
                        suffix,
                        file.name,
                        languageHint = language,
                    )
                val related =
                    if (prefs.relatedFiles)
                        project
                            .service<ProjectCompletionContext>()
                            .collect(request.file, pos, local, rules, budget)
                    else emptyList()
                local.copy(prefix = prefix + continuation, extraFiles = related) to continuation
            } ?: return InlineCompletionSuggestion.Empty
        val (context, continuation) = snapshot
        fun current() =
            doc.modificationStamp == stamp &&
                settings.completionProfile === profile &&
                settings.inlinePreferences === prefs

        suspend fun showIssue(issue: CompletionUpdate.Issue) =
            withContext(Dispatchers.EDT) {
                val editor = request.editor
                val project = editor.project ?: return@withContext
                if (
                    !editor.isDisposed &&
                        !project.isDisposed &&
                        current() &&
                        editor.caretModel.offset == request.endOffset &&
                        !project.completionPaused()
                ) {
                    HintManager.getInstance()
                        .showInformationHint(
                            editor,
                            message("settings.completion.issue.${issue.name}"),
                        )
                }
            }
        return InlineCompletionSingleSuggestion.build {
            var shown = ""
            service<EditorCompletionService>()
                .suggest(
                    request.editor,
                    profile,
                    prefs,
                    context,
                    request.endOffset + continuation.length,
                    explicit,
                    request.event is InlineCompletionEvent.Backspace,
                )
                .collect { result ->
                    if (!current()) return@collect
                    when (result) {
                        is CompletionUpdate.Issue -> if (shown.isEmpty()) showIssue(result)
                        is CompletionUpdate.Insert -> {
                            val text = continuation + result.text
                            if (text.startsWith(shown) && text.length > shown.length) {
                                emit(InlineCompletionGrayTextElement(text.substring(shown.length)))
                                shown = text
                            }
                        }
                    }
                }
        }
    }
}

@Suppress("UnstableApiUsage")
class RequestSubscriptionCompletion : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled =
            e.getData(CommonDataKeys.EDITOR) != null &&
                e.project?.completionPaused() == false &&
                QuotaSettingsState.getInstance().completionProfile.config().enabled
    }

    override fun actionPerformed(e: AnActionEvent) {
        invoke(e.getData(CommonDataKeys.EDITOR) ?: return)
    }

    internal fun invoke(editor: Editor) {
        val handler = InlineCompletion.getHandlerOrNull(editor) ?: return
        handler.cancel()
        handler.invokeEvent(
            InlineCompletionEvent.ManualCall(editor, subscriptionId, UserDataHolderBase()),
        )
    }
}
