package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.inline.completion.session.InlineCompletionSession
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.DataManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiFile
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.CompletionPolicy
import de.moritzf.quota.idea.settings.QuotaSettingsListener
import de.moritzf.quota.idea.settings.QuotaSettingsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Public VcsDataKeys.COMMIT_MESSAGE_DOCUMENT. VCS moved out of the platform in 2026.3.
// Query by its action-system name so editors without that plugin can still use completion.
private val commitDocument = DataKey.create<Document>("COMMIT_MESSAGE_DOCUMENT")

internal fun Editor.isCommitMessage(context: DataContext? = null): Boolean {
    if (isDisposed || editorKind != EditorKind.UNTYPED) return false
    val data =
        if (ApplicationManager.getApplication().isDispatchThread)
            DataManager.getInstance().getDataContext(contentComponent)
        else context ?: return false
    return commitDocument.getData(data) === document
}

/** A commit draft belongs to the project, but has no single content root or source file. */
internal class CommitMessageOrigin(private val editor: Editor) : CompletionOrigin {
    // Capture field identity on the EDT. Never query Swing from background read actions.
    private val confirmed = editor.isCommitMessage()
    private val document = editor.document
    private val stamp = document.modificationStamp

    override fun current() =
        confirmed &&
            !editor.isDisposed &&
            editor.document === document &&
            document.modificationStamp == stamp

    override suspend fun attached() =
        withContext(Dispatchers.EDT) {
            current() && editor.isCommitMessage()
        }

    override fun allowed(project: Project, rules: CompletionFiles): Boolean {
        if (!rules.commitMessages || editor.project !== project || project.isDefault || !current())
            return false
        val roots = ProjectRootManager.getInstance(project).contentRoots
        val base = project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }
        return (base != null || roots.isNotEmpty()) &&
            base?.findChild(".noai") == null &&
            roots.none { it.findChild(".noai") != null }
    }

    fun capture(position: Int, budget: Int, rules: CompletionFiles): EditorSnapshot? {
        val project = editor.project ?: return null
        if (
            project.isDisposed ||
                project.completionPaused() ||
                !TrustedProjects.isProjectTrusted(project) ||
                position !in 0..document.textLength ||
                !allowed(project, rules)
        )
            return null
        val context =
            FimContext(
                FimSchema.UNKNOWN_CHAT,
                document.getText(TextRange(maxOf(0, position - budget), position)),
                document.getText(
                    TextRange(position, minOf(document.textLength, position + budget / 3)),
                ),
                isCommitMessage = true,
            )
        return EditorSnapshot(context, "", position, this, emptyList())
    }
}

/** Only actual typing should trigger inference. A VCS operation can populate the draft itself. */
internal class CommitMessageTyping : TypedHandlerDelegate() {
    override fun charTyped(c: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (enabled(editor, manual = false))
            project.service<CommitMessageCompletion>().request(editor, manual = false)
        return Result.CONTINUE
    }
}

internal class CallCommitMessageCompletion(private val original: EditorActionHandler) :
    EditorActionHandler() {
    override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?) =
        enabled(editor, manual = true, dataContext) ||
            original.isEnabled(editor, caret, dataContext)

    override fun doExecute(editor: Editor, caret: Caret?, dataContext: DataContext?) {
        if (enabled(editor, manual = true))
            editor.project?.service<CommitMessageCompletion>()?.request(editor, manual = true)
        else original.execute(editor, caret, dataContext)
    }
}

private fun enabled(editor: Editor, manual: Boolean, context: DataContext? = null): Boolean {
    if (editor.isDisposed || editor.editorKind != EditorKind.UNTYPED || editor.isViewer)
        return false
    val state = QuotaSettingsState.getInstance()
    val prefs = state.inlinePreferences
    if (!prefs.commitMessages || (!manual && !prefs.automatic)) return false
    val project = editor.project ?: return false
    return state.completionProfile.config().enabled &&
        editor.isCommitMessage(context) &&
        !project.isDisposed &&
        !project.isDefault &&
        !project.completionPaused() &&
        TrustedProjects.isProjectTrusted(project) &&
        editor.caretModel.caretCount == 1 &&
        !editor.selectionModel.hasSelection() &&
        editor.document.isWritable
}

/** The public inline provider contract accepts main editors only. Reuse its renderer in VCS. */
@Service(Service.Level.PROJECT)
internal class CommitMessageCompletion(private val scope: CoroutineScope) : Disposable {
    private var active: CommitSuggestion? = null

    init {
        ApplicationManager.getApplication()
            .messageBus
            .connect(this)
            .subscribe(
                QuotaSettingsListener.TOPIC,
                QuotaSettingsListener { scope.launch(Dispatchers.EDT) { cancel() } },
            )
    }

    fun request(editor: Editor, manual: Boolean) {
        if (!enabled(editor, manual)) return
        cancel()
        val state = QuotaSettingsState.getInstance()
        val profile = state.completionProfile
        val prefs = state.inlinePreferences
        val rules = CompletionFiles.forPreferences(prefs) ?: return
        val service = service<EditorCompletionService>()
        val origin = CommitMessageOrigin(editor)
        val session = open(editor)
        fun valid() =
            active === session &&
                origin.current() &&
                state.completionProfile === profile &&
                state.inlinePreferences === prefs &&
                enabled(editor, manual) &&
                InlineCompletionSession.getOrNull(editor) == null &&
                LookupManager.getActiveLookup(editor) == null
        session.job =
            scope.launch(Dispatchers.EDT) {
                try {
                    delay(
                        service.pacing.delayMillis(
                            manual,
                            prefs.policy == CompletionPolicy.CREATIVE,
                        ),
                    )
                    if (!valid()) return@launch
                    val snapshot =
                        withContext(Dispatchers.Default) {
                            readAction {
                                origin.capture(
                                    session.position,
                                    profile.config().maxPromptChars,
                                    rules,
                                )
                            }
                        } ?: return@launch
                    val context = snapshot.context
                    if (
                        !valid() ||
                            (!manual &&
                                !InsertionFilter.shouldRequest(
                                    context.prefix,
                                    context.suffix,
                                    prefs.policy,
                                ))
                    )
                        return@launch
                    val result =
                        service
                            .suggest(
                                editor,
                                profile,
                                prefs,
                                snapshot,
                                rules,
                                manual,
                                cacheOnly = false,
                            )
                            .lastOrNull()
                    if (!valid()) return@launch
                    when (result) {
                        is CompletionUpdate.Insert -> session.show(result.text)
                        is CompletionUpdate.Issue ->
                            if (manual)
                                HintManager.getInstance()
                                    .showInformationHint(
                                        editor,
                                        message("settings.completion.issue.${result.name}"),
                                    )
                        null -> Unit
                    }
                } finally {
                    if (active === session && !session.visible) cancel()
                }
            }
    }

    private fun open(editor: Editor): CommitSuggestion {
        val session =
            CommitSuggestion(editor, onClose = { if (active === it) active = null }) {
                if (active == null && enabled(editor, manual = true)) open(editor).show(it)
            }
        active = session
        return session
    }

    fun cancel() {
        active?.let(Disposer::dispose)
    }

    override fun dispose() = cancel()
}
