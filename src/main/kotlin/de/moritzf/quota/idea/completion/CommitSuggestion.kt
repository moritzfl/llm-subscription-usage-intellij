package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.InlineCompletion
import com.intellij.codeInsight.inline.completion.InlineCompletionEventListener
import com.intellij.codeInsight.inline.completion.InlineCompletionEventType
import com.intellij.codeInsight.inline.completion.elements.InlineCompletionGrayTextElement
import com.intellij.codeInsight.inline.completion.session.InlineCompletionSession
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.Disposer
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import kotlinx.coroutines.Job

/** One commit field, from typing until dismissal. Shortcuts are local to the visible suggestion. */
internal class CommitSuggestion(
    private val editor: Editor,
    private val onClose: (CommitSuggestion) -> Unit,
    private val onRemaining: (String) -> Unit,
) : Disposable, CaretListener, DocumentListener, SelectionListener, InlineCompletionEventListener {
    val position = editor.caretModel.offset
    var job: Job? = null
    var visible = false
        private set

    private val focus =
        object : FocusAdapter() {
            override fun focusLost(e: FocusEvent) = close()
        }
    // EditorTextField can release the editor on a later EDT turn. Cancel on detachment.
    private val hierarchy = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.PARENT_CHANGED.toLong() != 0L) close()
    }

    init {
        EditorUtil.disposeWithEditor(editor, this)
        editor.document.addDocumentListener(this, this)
        editor.caretModel.addCaretListener(this, this)
        editor.selectionModel.addSelectionListener(this, this)
        editor.contentComponent.addFocusListener(focus)
        editor.contentComponent.addHierarchyListener(hierarchy)
        InlineCompletion.getHandlerOrNull(editor)?.addEventListener(this, this)
    }

    override fun on(event: InlineCompletionEventType) {
        if (event is InlineCompletionEventType.Request) close()
    }

    override fun beforeDocumentChange(event: DocumentEvent) = close()

    override fun selectionChanged(e: SelectionEvent) = close()

    override fun caretAdded(event: CaretEvent) = close()

    override fun caretPositionChanged(event: CaretEvent) {
        if (editor.caretModel.offset != position) close()
    }

    private fun close() = Disposer.dispose(this)

    override fun dispose() {
        visible = false
        job?.cancel()
        editor.contentComponent.removeFocusListener(focus)
        editor.contentComponent.removeHierarchyListener(hierarchy)
        onClose(this)
    }

    fun show(text: String) {
        val ghost = InlineCompletionGrayTextElement(text).toPresentable()
        Disposer.register(this, ghost)
        ghost.render(editor, position)
        visible = ghost.isVisible()
        if (!visible) {
            close()
            return
        }
        shortcut("EditorEscape") {
            service<EditorCompletionService>().dismiss(editor)
            close()
        }
        shortcut(IdeActions.ACTION_INSERT_INLINE_COMPLETION) { insert(text, text.length) }
        shortcut(IdeActions.ACTION_INSERT_INLINE_COMPLETION_WORD) {
            insert(text, firstWord.find(text)?.value?.length ?: text.length)
        }
        shortcut(IdeActions.ACTION_INSERT_INLINE_COMPLETION_LINE) {
            insert(text, text.indexOf('\n', 1).takeIf { it > 0 } ?: text.length)
        }
    }

    private fun shortcut(id: String, run: () -> Unit) {
        val original = ActionManager.getInstance().getAction(id) ?: return
        fun available() =
            visible &&
                !editor.isDisposed &&
                LookupManager.getActiveLookup(editor) == null &&
                InlineCompletionSession.getOrNull(editor) == null
        val action =
            object : DumbAwareAction() {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT

                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = available()
                }

                override fun actionPerformed(e: AnActionEvent) {
                    if (available()) run()
                }
            }
        action.registerCustomShortcutSet(original.shortcutSet, editor.contentComponent, this)
    }

    private fun insert(text: String, length: Int) {
        close()
        val project = editor.project ?: return
        if (editor.isViewer || !editor.document.isWritable || editor.caretModel.offset != position)
            return
        WriteCommandAction.runWriteCommandAction(project) {
            editor.document.insertString(position, text.take(length))
            editor.caretModel.moveToOffset(position + length)
        }
        val rest = text.drop(length)
        if (rest.isNotBlank()) onRemaining(rest)
    }

    private companion object {
        val firstWord = Regex("""^\s*(?:[\p{L}\p{N}_]+|[^\s\p{L}\p{N}_]+)""")
    }
}
