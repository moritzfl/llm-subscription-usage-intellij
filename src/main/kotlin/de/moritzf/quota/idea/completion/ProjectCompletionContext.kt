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
import java.lang.ref.WeakReference

/** Recheck a cached suggestion without reopening documents or resolving references in the popup. */
internal class SourceVersion(private val file: VirtualFile, document: Document) {
    private val source = WeakReference(document)
    private val stamp = document.modificationStamp
    private val path = file.path

    fun current() = file.isValid && path == file.path && source.get()?.modificationStamp == stamp
}

internal class RelatedContext(
    val slices: List<FimFileSlice> = emptyList(),
    val versions: List<SourceVersion> = emptyList(),
)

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
    ): RelatedContext {
        val current = file.virtualFile ?: return RelatedContext()
        val candidates = linkedMapOf<VirtualFile, Int>()
        val psi = PsiDocumentManager.getInstance(project)
        val slices = mutableListOf<FimFileSlice>()
        val versions = mutableListOf<SourceVersion>()
        var left = minOf(budget / 4, 6000)
        if (left < 128) return RelatedContext()
        val symbols = RelatedSymbols(context)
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
                    val signatures = enclosingSignatures(file, doc, pos, localStart)
                    val cost = current.name.length + signatures.length + 32
                    if (signatures.isNotBlank() && cost <= left) {
                        slices += FimFileSlice(current.name, signatures)
                        versions += SourceVersion(current, doc)
                        left -= cost
                    }
                }
                for (offset in referenceOffsets(doc, pos, context.prefix, symbols)) {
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
        for ((source, document, offset, resolved) in
            rankedSources(current, candidates, rules, symbols)) {
            val size = minOf(1600, left - source.name.length - 32)
            if (size < 96) continue
            val content = excerpt(document, offset, size)
            if (content.isBlank()) continue
            if (
                !resolved && size < 1600 && symbols.score(source.nameWithoutExtension, content) == 0
            )
                continue
            slices += FimFileSlice(source.name, content)
            versions += SourceVersion(source, document)
            left -= source.name.length + content.length + 32
            if (slices.size == 3 || left < 128) break
        }
        return RelatedContext(slices, versions)
    }

    private fun enclosingSignatures(
        file: PsiFile,
        doc: Document,
        pos: Int,
        localStart: Int,
    ): String =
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
                doc.getText(TextRange(start, minOf(doc.getLineEndOffset(line), start + 180))).trim()
            }

    private fun referenceOffsets(doc: Document, pos: Int, prefix: String, symbols: RelatedSymbols) =
        buildSet {
            add(pos - 1)
            val near = prefix.takeLast(256)
            identifier.findAll(near).toList().takeLast(6).asReversed().forEach {
                add(pos - near.length + it.range.first)
            }
            val head = doc.getText(TextRange(0, minOf(4096, pos)))
            importName
                .findAll(head)
                .filter {
                    symbols.mentions(it.value.substringAfterLast('.').substringAfterLast(' '))
                }
                .take(6)
                .forEach { add(it.range.last) }
        }

    private data class Candidate(
        val source: VirtualFile,
        val document: Document,
        val offset: Int,
        val resolved: Boolean,
        val score: Int = 0,
    )

    /** Only resolved definitions can load a document. Rank other candidates from cached text. */
    private fun rankedSources(
        current: VirtualFile,
        resolved: Map<VirtualFile, Int>,
        rules: CompletionFiles,
        symbols: RelatedSymbols,
    ): Sequence<Candidate> = sequence {
        val psi = PsiDocumentManager.getInstance(project)
        fun candidate(source: VirtualFile, offset: Int, definition: Boolean): Candidate? {
            ProgressManager.checkCanceled()
            if (source == current || !eligible(source, rules)) return null
            val doc =
                docs.getCachedDocument(source)
                    ?: (if (definition) docs.getDocument(source) else null)
                    ?: return null
            if (doc.textLength > 512_000) return null
            val actualLanguage = psi.getCachedPsiFile(doc)?.language?.id
            if (actualLanguage != null && !rules.accepts(project, source, actualLanguage))
                return null
            if (definition) return Candidate(source, doc, offset, true)
            val score = symbols.score(source.nameWithoutExtension, excerpt(doc, offset, 1600))
            return if (score > 0) Candidate(source, doc, offset, false, score) else null
        }
        for ((source, offset) in resolved) {
            yield(candidate(source, offset, true) ?: continue)
        }
        val others = synchronized(recent) { recent.toList().asReversed().toMap(linkedMapOf()) }
        val open = FileEditorManager.getInstance(project).openFiles.take(40)
        open
            .filter { symbols.mentions(it.nameWithoutExtension) }
            .forEach { others.putIfAbsent(it, 0) }
        open.take(12).forEach { others.putIfAbsent(it, 0) }
        yieldAll(
            others
                .filterKeys { it !in resolved }
                .entries
                .take(24)
                .mapNotNull { (source, offset) -> candidate(source, offset, false) }
                .sortedByDescending { it.score },
        )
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
