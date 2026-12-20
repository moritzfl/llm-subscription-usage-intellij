package de.moritzf.quota.idea.completion

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.lang.LanguageCommenters
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import de.moritzf.proxy.fim.CompletionSanitizer
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.settings.InlinePreferences
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Path
import java.util.regex.PatternSyntaxException

/** Match both the current file and every potential context source before reading its text. */
internal class CompletionFiles(preferences: InlinePreferences) {
    val commitMessages = preferences.commitMessages
    private val comments = preferences.comments
    private val languages = CompletionLanguages(preferences)
    private val matchers =
        preferences.exclusions
            .split(',')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .flatMap { pattern -> listOf(pattern, pattern.removePrefix("**/")).distinct() }
            .map { pattern ->
                val glob = if (File.separatorChar == '\\') pattern.replace("/", "\\\\") else pattern
                FileSystems.getDefault().getPathMatcher("glob:$glob")
            }

    /** The editor and lookup contributor must use identical permissions and caret windows. */
    fun localContext(psi: PsiFile, document: Document, pos: Int, budget: Int): FimContext? {
        val project = psi.project
        val file = psi.virtualFile ?: return null
        if (
            project.isDisposed ||
                project.completionPaused() ||
                !TrustedProjects.isProjectTrusted(project) ||
                pos !in 0..document.textLength ||
                !accepts(project, file, psi.language.id)
        )
            return null
        val prefix = document.getText(TextRange(maxOf(0, pos - budget), pos))
        val language = file.extension ?: psi.language.id
        if (
            !comments &&
                (CompletionSanitizer.isCommentHole(prefix, language) ||
                    insidePsiComment(psi, document, pos, prefix))
        )
            return null
        return FimContext(
            FimSchema.UNKNOWN_CHAT,
            prefix,
            document.getText(TextRange(pos, minOf(document.textLength, pos + budget / 3))),
            file.name,
            languageHint = language,
        )
    }

    /** A long comment can start outside the prompt, or use language-specific syntax. */
    private fun insidePsiComment(
        psi: PsiFile,
        document: Document,
        pos: Int,
        prefix: String,
    ): Boolean {
        if (pos == 0 || !PsiDocumentManager.getInstance(psi.project).isCommitted(document))
            return false
        val leaf = psi.findElementAt(pos - 1) ?: return false
        val comment =
            PsiTreeUtil.getParentOfType(leaf, PsiComment::class.java, false) ?: return false
        if (pos < comment.textRange.endOffset) return true
        val closer = LanguageCommenters.INSTANCE.forLanguage(comment.language)?.blockCommentSuffix
        return closer.isNullOrEmpty() || !prefix.endsWith(closer)
    }

    /** A .js file can have JavaScript as its file type and ECMAScript 6 as its PSI language. */
    fun acceptsLanguage(file: VirtualFile, language: String?): Boolean {
        val type = (file.fileType as? LanguageFileType)?.language?.id
        val id = language ?: type ?: return false
        return languages.accepts(id, file.extension) &&
            (type == null || type == id || languages.accepts(type, file.extension))
    }

    fun accepts(
        project: Project,
        file: VirtualFile,
        language: String? = null,
        checkMarkers: Boolean = true,
    ): Boolean {
        if (
            !file.isValid ||
                file.isDirectory ||
                file.fileType.isBinary ||
                !acceptsLanguage(file, language)
        )
            return false
        if (FileTypeManager.getInstance().isFileIgnored(file)) return false
        val index = ProjectFileIndex.getInstance(project)
        if (!index.isInContent(file) || index.isExcluded(file)) return false
        val root = index.getContentRootForFile(file) ?: return false
        // Check the VFS flags, including directory links, without resolving paths on the EDT.
        var current: VirtualFile = file
        while (true) {
            if (current.`is`(VFileProperty.SYMLINK)) return false
            if (current == root) break
            current = current.parent ?: return false
        }
        if (!allowedPath(file.path.removePrefix(root.path).trimStart('/'))) return false
        // Check the project and module independently. Marker lookup runs during background
        // context capture, never during the provider selection event on the EDT.
        if (checkMarkers && root.findChild(".noai") != null) return false
        val base = project.basePath
        if (base != null && base != root.path) {
            if (file.path.startsWith("$base/") && !allowedPath(file.path.removePrefix("$base/")))
                return false
            if (checkMarkers && file.fileSystem.findFileByPath(base)?.findChild(".noai") != null)
                return false
        }
        return true
    }

    internal fun allowedPath(relative: String): Boolean {
        if (relative.isBlank()) return false
        val path = Path.of(relative)
        val name = path.fileName.toString().lowercase()
        if (
            path.any { it.toString().lowercase() in privateDirectories } ||
                name == ".env" ||
                name.startsWith(".env.") ||
                name.endsWith(".env") ||
                name in sensitive ||
                name.substringAfterLast('.') in keyExtensions
        )
            return false
        return matchers.none { it.matches(path.fileName) || it.matches(path) }
    }

    companion object {
        private data class Cached(val preferences: InlinePreferences, val rules: CompletionFiles?)

        @Volatile private var cached: Cached? = null

        /**
         * Applied settings replace the preferences instance. Keep glob compilation off the typing
         * path.
         */
        fun forPreferences(preferences: InlinePreferences): CompletionFiles? {
            cached?.let { if (it.preferences == preferences) return it.rules }
            val rules =
                try {
                    CompletionFiles(preferences)
                } catch (_: PatternSyntaxException) {
                    // A malformed or platform-specific pattern in imported settings must fail
                    // closed.
                    null
                }
            cached = Cached(preferences.copy(), rules)
            return rules
        }

        private val privateDirectories = setOf(".git", ".idea", ".ssh", ".aws", ".gnupg")
        private val sensitive =
            setOf(
                "id_rsa",
                "id_ed25519",
                "id_ecdsa",
                "id_dsa",
                ".npmrc",
                ".netrc",
                ".noai",
                ".aiignore",
                "credentials",
                "credentials.json",
            )
        private val keyExtensions = setOf("key", "pem", "pfx", "p12", "jks", "keystore")
    }
}
