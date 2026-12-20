package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.session.InlineCompletionSession
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.settings.CompletionProfile
import de.moritzf.quota.idea.settings.InlinePreferences
import de.moritzf.quota.idea.settings.QuotaSettingsListener
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.settings.completionCatalog
import java.awt.event.KeyEvent
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible

@Service(Service.Level.APP)
internal class EditorCompletionService : Disposable {
    private val inference =
        EditorInference(
            catalog = ::models,
            cachedQuota = { accountId ->
                ApplicationManager.getApplication()
                    .getServiceIfCreated(QuotaUsageService::class.java)
                    ?.getLastQuota(accountId)
            },
        )

    private data class Active(val project: Project, val job: Job)

    private val active = AtomicReference<Active?>()
    private val settings = QuotaSettingsState.getInstance()

    private class Catalog(
        val profile: CompletionProfile,
        val models: SubscriptionModelCatalog,
        val created: Long,
    )

    private val cached = AtomicReference<Catalog?>()
    private val histories = WeakHashMap<Editor, CompletionHistory>()
    @Volatile
    var pacing = CompletionPacing()
        private set

    init {
        val connection = ApplicationManager.getApplication().messageBus.connect(this)
        connection.subscribe(QuotaSettingsListener.TOPIC, QuotaSettingsListener { invalidate() })
        connection.subscribe(
            AnActionListener.TOPIC,
            object : AnActionListener {
                override fun beforeActionPerformed(action: AnAction, event: AnActionEvent) {
                    if (
                        (event.inputEvent as? KeyEvent)?.keyCode != KeyEvent.VK_ESCAPE &&
                            ActionManager.getInstance().getId(action) != "EditorEscape"
                    )
                        return
                    val editor = event.getData(CommonDataKeys.EDITOR) ?: return
                    if (
                        InlineCompletionSession.getOrNull(editor)?.provider
                            !is SubscriptionInlineProvider
                    )
                        return
                    val budget = settings.completionProfile.config().maxPromptChars
                    val doc = editor.document
                    val pos = editor.caretModel.offset
                    history(editor)
                        .dismiss(
                            doc.getText(TextRange(maxOf(0, pos - budget), pos)),
                            doc.getText(TextRange(pos, minOf(doc.textLength, pos + budget / 3))),
                            pos,
                        )
                }
            },
        )
    }

    @Synchronized
    private fun history(editor: Editor) = histories.getOrPut(editor) { CompletionHistory() }

    @Synchronized
    fun lookup(editor: Editor, context: FimContext, position: Int = context.prefix.length) =
        histories[editor]?.popup(context, position)

    @Synchronized fun hasHistory(editor: Editor) = histories[editor]?.hasSuggestion() == true

    @Synchronized
    fun pause(project: Project) {
        active.get()?.takeIf { it.project === project }?.job?.cancel()
        histories.keys.removeIf { it.project === project }
    }

    @Synchronized
    private fun invalidate() {
        active.getAndSet(null)?.job?.cancel()
        cached.set(null)
        histories.clear()
        pacing = CompletionPacing()
    }

    override fun dispose() = invalidate()

    private suspend fun models(profile: CompletionProfile): SubscriptionModelCatalog {
        val now = System.nanoTime()
        cached
            .get()
            ?.takeIf { it.profile === profile && now - it.created < 300_000_000_000L }
            ?.let {
                return it.models
            }
        val catalog = runInterruptible { settings.completionCatalog(profile.accountId) }
        currentCoroutineContext().ensureActive()
        if (catalog.models.isNotEmpty()) cached.set(Catalog(profile, catalog, now))
        return catalog
    }

    fun suggest(
        editor: Editor,
        profile: CompletionProfile,
        preferences: InlinePreferences,
        snapshot: EditorSnapshot,
        rules: CompletionFiles,
        manual: Boolean,
        cacheOnly: Boolean,
    ) =
        channelFlow<CompletionUpdate> {
                val project = editor.project ?: return@channelFlow
                if (project.isDisposed || project.completionPaused() || !snapshot.current())
                    return@channelFlow
                val context = snapshot.context
                val position = snapshot.position
                val history = history(editor)
                if (history.suppressed(context, manual, position)) return@channelFlow
                if (!manual)
                    history.remaining(context, position)?.let {
                        send(CompletionUpdate.Insert(it))
                        return@channelFlow
                    }
                if (cacheOnly) return@channelFlow
                val job = currentCoroutineContext().job
                val call = Active(project, job)
                active.getAndSet(call)?.job?.cancel()
                try {
                    if (
                        settings.completionProfile !== profile ||
                            settings.inlinePreferences !== preferences ||
                            project.isDisposed ||
                            project.completionPaused()
                    )
                        return@channelFlow
                    val result =
                        inference.request(
                            profile,
                            preferences,
                            context,
                            manual,
                            pacing,
                            canSend = {
                                settings.completionProfile === profile &&
                                    settings.inlinePreferences === preferences &&
                                    snapshot.canSend(project, rules)
                            },
                        ) { partial ->
                            if (partial.isNotBlank()) trySend(CompletionUpdate.Insert(partial))
                        }
                    currentCoroutineContext().ensureActive()
                    if (!snapshot.current()) return@channelFlow
                    if (result is CompletionUpdate.Insert) {
                        history.remember(context, result.text, position, snapshot.sources)
                        send(result)
                    } else if (manual) {
                        send(result)
                    }
                } finally {
                    active.compareAndSet(call, null)
                }
            }
            .conflate()
            .flowOn(Dispatchers.IO)
}
