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
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.psi.PsiDocumentManager
import de.moritzf.proxy.fim.CompletionSanitizer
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
        // IntelliJ selects the first enabled provider. Leave excluded files to other providers.
        if (
            CompletionFiles.forPreferences(preferences)
                ?.accepts(project, file, language, checkMarkers = false) != true
        )
            return false
        if (
            event is InlineCompletionEvent.Backspace &&
                !service<EditorCompletionService>().hasHistory(editor)
        )
            return false
        if (event is InlineCompletionEvent.DocumentChange) {
            val pos = event.typing.range.endOffset
            return pos > 0 &&
                InsertionFilter.allowsSuffix(document.charsSequence, pos, preferences.policy)
        }
        if (event is InlineCompletionEvent.LookupChange) {
            val item = event.event.item ?: return false
            if (item.getUserData(SubscriptionPopupContributor.OWN_ITEM) == true) return false
        }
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
                if (doc.modificationStamp != stamp || !request.file.isValid) return@readAction null
                val project = request.file.project
                val origin = request.file.virtualFile ?: return@readAction null
                val pos = request.endOffset
                val budget = config.maxPromptChars
                val local =
                    rules.localContext(request.file, doc, pos, budget) ?: return@readAction null
                val prefix = local.prefix
                if (
                    !prefs.comments && CompletionSanitizer.isCommentHole(prefix, local.languageHint)
                )
                    return@readAction null
                if (!explicit && !InsertionFilter.shouldRequest(prefix, local.suffix, prefs.policy))
                    return@readAction null
                if (
                    request.lookupElement?.getUserData(SubscriptionPopupContributor.OWN_ITEM) ==
                        true
                )
                    return@readAction null
                val lookup = request.lookupElement?.lookupString
                val continuation =
                    if (lookup != null && prefs.syncLookup) {
                        InsertionFilter.lookupContinuation(prefix, lookup) ?: return@readAction null
                    } else ""
                val related =
                    if (prefs.relatedFiles)
                        project
                            .service<ProjectCompletionContext>()
                            .collect(request.file, pos, local, rules, budget)
                    else RelatedContext()
                EditorSnapshot(
                    local.copy(prefix = prefix + continuation, extraFiles = related.slices),
                    continuation,
                    pos + continuation.length,
                    SourceVersion(origin, doc),
                    related.versions,
                )
            } ?: return InlineCompletionSuggestion.Empty
        fun current() =
            settings.completionProfile === profile &&
                settings.inlinePreferences === prefs &&
                snapshot.current()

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
                    snapshot,
                    rules,
                    explicit,
                    request.event is InlineCompletionEvent.Backspace,
                )
                .collect { result ->
                    if (!current()) return@collect
                    when (result) {
                        is CompletionUpdate.Issue -> if (shown.isEmpty()) showIssue(result)
                        is CompletionUpdate.Insert -> {
                            val text = snapshot.continuation + result.text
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
        val project = editor.project ?: return
        val preferences = QuotaSettingsState.getInstance().inlinePreferences
        val rules = CompletionFiles.forPreferences(preferences) ?: return
        if (editor.isCommitMessage()) {
            if (!rules.commitMessages) {
                HintManager.getInstance()
                    .showInformationHint(editor, message("settings.completion.commits.blocked"))
                return
            }
            project.service<CommitMessageCompletion>().request(editor, manual = true)
            return
        }
        val handler = InlineCompletion.getHandlerOrNull(editor) ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val language =
            PsiDocumentManager.getInstance(project).getCachedPsiFile(editor.document)?.language?.id
        if (!rules.acceptsLanguage(file, language)) {
            HintManager.getInstance()
                .showInformationHint(editor, message("settings.completion.languages.blocked"))
            return
        }
        handler.cancel()
        handler.invokeEvent(
            InlineCompletionEvent.ManualCall(editor, subscriptionId, UserDataHolderBase()),
        )
    }
}
