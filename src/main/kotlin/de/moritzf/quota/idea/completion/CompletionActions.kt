package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.InlineCompletion
import com.intellij.codeInsight.inline.completion.session.InlineCompletionSession
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.QuotaSettingsConfigurable

private const val PAUSED = "de.moritzf.quota.completion.paused"

internal fun Project.completionPaused() = PropertiesComponent.getInstance(this).getBoolean(PAUSED)

/** Per-workspace override, so pausing in one project never changes another project's settings. */
class PauseSubscriptionCompletion : ToggleAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun isSelected(e: AnActionEvent) = e.project?.completionPaused() == true

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        val project = e.project ?: return
        PropertiesComponent.getInstance(project).setValue(PAUSED, state)
        if (!state) return
        service<EditorCompletionService>().pause(project)
        project.getServiceIfCreated(CommitMessageCompletion::class.java)?.cancel()
        for (fileEditor in FileEditorManager.getInstance(project).selectedEditors) {
            val editor = (fileEditor as? TextEditor)?.editor ?: continue
            if (InlineCompletionSession.getOrNull(editor)?.provider is SubscriptionInlineProvider)
                InlineCompletion.getHandlerOrNull(editor)?.cancel()
        }
    }
}

internal class OpenCompletionSettings : DumbAwareAction(message("settings.completion.configure")) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        ShowSettingsUtil.getInstance().showSettingsDialog(
            e.project,
            QuotaSettingsConfigurable::class.java,
        ) {
            it.enableSearch(message("settings.completion.tab"))?.run()
        }
    }
}
