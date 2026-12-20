package de.moritzf.quota.idea.completion

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiNamedElement
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimFileSlice
import de.moritzf.quota.idea.settings.QuotaSettingsState

/** Project-local edit locations only. Never retain a copy of another file's contents here. */
@Service(Service.Level.PROJECT)
internal class ProjectCompletionContext(private val project: Project) : Disposable {
    private val recent = linkedMapOf<VirtualFile, Int>()
    private val docs = FileDocumentManager.getInstance()

    init {
        EditorFactory.getInstance()
            .eventMulticaster
            .addDocumentListener(
                object : DocumentListener {
                    override fun documentChanged(event: DocumentEvent) {
                        val state = QuotaSettingsState.getInstance()
                        if (
                            !state.completionProfile.enabled ||
                                !state.inlinePreferences.relatedFiles ||
                                project.isDisposed ||
                                project.completionPaused()
                        )
                            return
                        val file = docs.getFile(event.document) ?: return
                        if (!FileEditorManager.getInstance(project).isFileOpen(file)) return
                        synchronized(recent) {
                            recent.remove(file)
                            recent[file] = event.offset
                            if (recent.size > 12) recent.remove(recent.keys.first())
                        }
                    }
                },
                this,
            )
    }

    override fun dispose() = Unit

    /** Called under a cancellable read action. Never scan a project or wait for indexing. */
    fun collect(
        file: PsiFile,
        pos: Int,
        context: FimContext,
        rules: CompletionFiles,
        budget: Int,
    ): List<FimFileSlice> {
        val current = file.virtualFile ?: return emptyList()
        val candidates = linkedMapOf<VirtualFile, Int>()
        val psi = PsiDocumentManager.getInstance(project)
        val slices = mutableListOf<FimFileSlice>()
        var left = minOf(budget / 4, 6000)
        if (left < 128) return emptyList()
        val doc = docs.getCachedDocument(current)
        if (
            !DumbService.isDumb(project) &&
                doc != null &&
                psi.isCommitted(doc) &&
                file.textLength < 256_000 &&
                pos in 1..file.textLength
        ) {
            try {
                // Preserve outer signatures when a long class or method pushes them out of view.
                val localStart = pos - (budget * 2 / 3)
                if (localStart > 0) {
                    val signatures =
                        generateSequence(file.findElementAt(pos - 1)) { it.parent }
                            .take(32)
                            .filterIsInstance<PsiNameIdentifierOwner>()
                            .mapNotNull { it.nameIdentifier?.textOffset }
                            .filter { it in 0 until localStart }
                            .map { doc.getLineNumber(it) }
                            .distinct()
                            .take(3)
                            .toList()
                            .asReversed()
                            .joinToString("\n") { line ->
                                val start = doc.getLineStartOffset(line)
                                doc.getText(
                                        TextRange(
                                            start,
                                            minOf(doc.getLineEndOffset(line), start + 180),
                                        ),
                                    )
                                    .trim()
                            }
                    val cost = current.name.length + signatures.length + 32
                    if (signatures.isNotBlank() && cost <= left) {
                        slices += FimFileSlice(current.name, signatures)
                        left -= cost
                    }
                }
                val offsets = buildList {
                    add(pos - 1)
                    identifier
                        .findAll(context.prefix.takeLast(256))
                        .toList()
                        .takeLast(6)
                        .asReversed()
                        .forEach {
                            add(pos - minOf(256, context.prefix.length) + it.range.first)
                        }
                    val head = doc.getText(TextRange(0, minOf(4096, pos)))
                    importName.findAll(head).take(6).forEach { add(it.range.last) }
                }
                for (offset in offsets.distinct()) {
                    ProgressManager.checkCanceled()
                    if (candidates.size >= 3) break
                    val target = file.findReferenceAt(offset)?.resolve() ?: continue
                    val source = target.containingFile?.virtualFile ?: continue
                    if (source != current && target is PsiNamedElement && eligible(source, rules))
                        candidates.putIfAbsent(source, target.textOffset)
                }
            } catch (_: IndexNotReadyException) {
                // Indexing may start between the dumb-mode check and reference resolution.
            }
        }
        val edits = synchronized(recent) { recent.toList().asReversed() }
        val nearby = context.prefix.takeLast(3000)
        FileEditorManager.getInstance(project).openFiles.take(40).forEach { source ->
            if (
                source.nameWithoutExtension.length >= 3 &&
                    nearby.contains(source.nameWithoutExtension)
            )
                candidates.putIfAbsent(
                    source,
                    edits.firstOrNull { it.first == source }?.second ?: 0,
                )
        }
        for ((source, offset) in edits) candidates.putIfAbsent(source, offset)
        for ((source, offset) in candidates) {
            ProgressManager.checkCanceled()
            if (slices.size == 3 || left < 128) break
            if (source == current || !eligible(source, rules)) continue
            val document = docs.getCachedDocument(source) ?: docs.getDocument(source) ?: continue
            val actualLanguage = psi.getCachedPsiFile(document)?.language?.id
            if (actualLanguage != null && !rules.accepts(project, source, actualLanguage)) continue
            val size = minOf(1600, left - source.name.length - 32)
            if (size <= 0) continue
            val content = excerpt(document, offset, size)
            if (content.isBlank()) continue
            slices += FimFileSlice(source.name, content)
            left -= source.name.length + content.length + 32
        }
        return slices
    }

    private fun eligible(source: VirtualFile, rules: CompletionFiles): Boolean {
        if (!source.isValid || source.length > 512_000) return false
        val language = (source.fileType as? LanguageFileType)?.language?.id ?: return false
        return rules.accepts(project, source, language)
    }

    private fun excerpt(document: Document, offset: Int, size: Int): String {
        val near = (offset - size / 4).coerceIn(0, maxOf(0, document.textLength - size))
        val line = document.getLineStartOffset(document.getLineNumber(near))
        val start = if (offset - line < size / 2) line else near
        val end = minOf(document.textLength, start + size)
        val last = document.getLineStartOffset(document.getLineNumber(end))
        return document.getText(
            TextRange(start, if (end < document.textLength && last > offset) last else end),
        )
    }

    companion object {
        private val importName = Regex("""(?m)^\s*(?:from|import|using)\s+[\w.]+""")
        private val identifier = Regex("""[A-Za-z_]\w{2,}""")
    }
}
