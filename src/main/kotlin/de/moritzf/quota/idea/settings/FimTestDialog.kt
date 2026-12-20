package de.moritzf.quota.idea.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.CompletionsFimTestResult
import de.moritzf.quota.idea.completion.CompletionsFimTester
import de.moritzf.quota.idea.settings.TestDialogUi.clear
import de.moritzf.quota.idea.settings.TestDialogUi.note
import de.moritzf.quota.idea.settings.TestDialogUi.replace
import de.moritzf.quota.idea.settings.TestDialogUi.slot
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.JComponent

/** Capture the editor profile and unsaved account credentials on the EDT before each attempt. */
internal class FimTestDialog(
    parent: JComponent,
    private val prepare: () -> ProxyTestSettings,
) : DialogWrapper(parent, true) {
    private val task = TestDialogTask { isDisposed }
    private val status = JBLabel().apply { font = font.deriveFont(Font.BOLD) }
    private val latency = note("")
    private val insertSlot = slot()
    private val resultSlot = slot()
    private val detailSlot = slot()
    private val abortAction =
        object : DialogWrapperAction(message("modelTest.action.abort")) {
            override fun doAction(event: ActionEvent) {
                task.cancel()
                status.icon = AllIcons.Actions.Cancel
                status.text = message("modelTest.status.aborted")
                showPending(false)
            }
        }
    private val retryAction =
        object : DialogWrapperAction(message("modelTest.action.retry")) {
            override fun doAction(event: ActionEvent) = start()
        }

    init {
        title = message("modelTest.completion.title")
        setOKButtonText(message("modelTest.action.close"))
        init()
        start()
    }

    override fun createCenterPanel(): JComponent = panel {
        row {
            cell(status)
            cell(latency)
        }
        group(message("modelTest.completion.sample")) {
            row {
                cell(codeBlock(CompletionsFimTester.SAMPLE_WITH_CURSOR.trimEnd()))
                    .resizableColumn()
                    .align(AlignX.FILL)
            }
        }
        group(message("modelTest.completion.inserted")) {
            row { cell(insertSlot).resizableColumn().align(AlignX.FILL) }
        }
        group(message("modelTest.completion.result")) {
            row { cell(resultSlot).resizableColumn().align(AlignX.FILL) }
        }
        row { cell(detailSlot).resizableColumn().align(AlignX.FILL) }
    }
        .apply { preferredSize = Dimension(JBUI.scale(520), JBUI.scale(480)) }

    override fun createActions(): Array<Action> = arrayOf(abortAction, retryAction, okAction)

    override fun dispose() {
        task.cancel()
        super.dispose()
    }

    private fun start() {
        status.icon = AnimatedIcon.Default.INSTANCE
        status.text = message("modelTest.status.running")
        showPending(true)
        val draft =
            try {
                prepare()
            } catch (failure: Exception) {
                showResult(errorResult(failure))
                return
            }
        task.start { gen ->
            val result =
                try {
                    draft.testCompletion()
                } catch (failure: Exception) {
                    errorResult(failure)
                }
            task.checkActive(gen)
            task.onEdt(gen) { showResult(result) }
        }
    }

    private fun errorResult(failure: Exception): CompletionsFimTestResult {
        if (TestDialogTask.isCancellation(failure)) throw failure
        return CompletionsFimTestResult(
            false,
            message("modelTest.failed"),
            detail = failure.message,
        )
    }

    private fun showPending(running: Boolean) {
        latency.text = ""
        replace(
            insertSlot,
            note(if (running) message("modelTest.waiting") else message("modelTest.aborted")),
        )
        if (running) replace(resultSlot, note(message("modelTest.waiting"))) else clear(resultSlot)
        clear(detailSlot)
        abortAction.isEnabled = running
        retryAction.isEnabled = !running
    }

    private fun showResult(result: CompletionsFimTestResult) {
        status.icon = if (result.ok) AllIcons.General.InspectionsOK else AllIcons.General.Error
        status.text = result.status
        latency.text = result.elapsedMs?.let { message("modelTest.latency", it) }.orEmpty()
        replace(
            insertSlot,
            result.insert?.let(::codeBlock) ?: note(message("modelTest.completion.noInsert")),
        )
        if (result.assembled != null) replace(resultSlot, codeBlock(result.assembled))
        else clear(resultSlot)
        if (!result.detail.isNullOrBlank())
            replace(detailSlot, TestDialogUi.codeBlock(result.detail, height = 72))
        abortAction.isEnabled = false
        retryAction.isEnabled = true
    }

    private fun codeBlock(text: String) = TestDialogUi.codeBlock(text, wrapWords = false)
}
