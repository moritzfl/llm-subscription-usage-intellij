package de.moritzf.quota.idea.completion

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import de.moritzf.proxy.fim.FimContext
import java.lang.ref.WeakReference

/** Recheck cached suggestions without reopening files or resolving references in the popup. */
internal class SourceVersion(private val file: VirtualFile, document: Document) {
    private val source = WeakReference(document)
    private val stamp = document.modificationStamp
    private val path = file.path

    fun current() = file.isValid && path == file.path && source.get()?.modificationStamp == stamp

    fun allowed(project: Project, rules: CompletionFiles): Boolean {
        val document = source.get() ?: return false
        if (!current()) return false
        val language =
            PsiDocumentManager.getInstance(project).getCachedPsiFile(document)?.language?.id
                ?: (file.fileType as? LanguageFileType)?.language?.id
                ?: return false
        return rules.accepts(project, file, language)
    }
}

internal class EditorSnapshot(
    val context: FimContext,
    val continuation: String,
    val position: Int,
    private val origin: SourceVersion,
    val sources: List<SourceVersion>,
) {
    fun current() = origin.current() && sources.all { it.current() }

    /** Discovery can outlast an edit, file move or privacy change. Recheck before sending code. */
    suspend fun canSend(project: Project, rules: CompletionFiles) = readAction {
        !project.isDisposed &&
            !project.completionPaused() &&
            TrustedProjects.isProjectTrusted(project) &&
            origin.allowed(project, rules) &&
            sources.all { it.allowed(project, rules) }
    }
}
