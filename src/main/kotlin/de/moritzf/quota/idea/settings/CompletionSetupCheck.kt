package de.moritzf.quota.idea.settings

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.inline.completion.InlineCompletionProvider
import com.intellij.ide.PowerSaveMode
import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.keymap.Keymap
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.completion.SubscriptionInlineProvider
import de.moritzf.quota.idea.completion.completionPaused

internal data class CompletionSetupSection(val title: String, val items: List<String>)

/** Snapshot only. Never invoke another provider with an editor event or read its settings files. */
internal data class CompletionSetupCheck(
    val registered: Boolean,
    val earlier: List<String>,
    val later: List<String>,
    val accept: String?,
    val manual: List<String>,
    val shared: List<String>,
    val autoPopup: Boolean,
    val powerSave: Boolean,
    val paused: Boolean = false,
    val untrusted: Boolean = false,
    val noAi: Boolean = false,
    val restrictedRoot: Boolean = false,
) {
    fun sections(preferences: InlinePreferences): List<CompletionSetupSection> = buildList {
        val project = buildList {
            if (untrusted) add(message("settings.completion.check.untrusted"))
            if (noAi) add(message("settings.completion.check.noai"))
            else if (restrictedRoot) {
                add(message("settings.completion.check.root"))
                if (preferences.commitMessages)
                    add(message("settings.completion.check.root.commits"))
            }
            if (paused) add(message("settings.completion.check.paused"))
            if (!preferences.automatic) add(message("settings.completion.check.manualOnly"))
            if (preferences.syncLookup) {
                if (!autoPopup) add(message("settings.completion.check.popupOff"))
                if (powerSave) add(message("settings.completion.check.powerSave"))
            }
        }
        if (project.isNotEmpty())
            add(
                CompletionSetupSection(
                    message("settings.completion.check.section.project"),
                    project,
                ),
            )
        val providers = buildList {
            when {
                !registered -> add(message("settings.completion.check.missing"))
                earlier.isNotEmpty() -> {
                    add(message("settings.completion.check.earlier", earlier.joinToString()))
                    add(message("settings.completion.check.order"))
                }
                later.isNotEmpty() -> add(message("settings.completion.check.first"))
                else -> add(message("settings.completion.check.alone"))
            }
            if (later.isNotEmpty())
                add(message("settings.completion.check.others", later.joinToString()))
            if (registered && (earlier.isNotEmpty() || later.isNotEmpty())) {
                add(message("settings.completion.check.priority"))
                if (preferences.automatic) add(message("settings.completion.check.prefer"))
            }
        }
        if (providers.isNotEmpty())
            add(
                CompletionSetupSection(
                    message("settings.completion.check.section.providers"),
                    providers,
                ),
            )
        val shortcuts = buildList {
            add(
                if (accept == null) message("settings.completion.check.noAccept")
                else message("settings.completion.check.accept", accept),
            )
            add(
                if (manual.isEmpty()) message("settings.completion.check.unbound")
                else message("settings.completion.check.bound", manual.joinToString()),
            )
            if (shared.isNotEmpty())
                add(message("settings.completion.check.shared", shared.joinToString()))
        }
        if (shortcuts.isNotEmpty())
            add(
                CompletionSetupSection(
                    message("settings.completion.check.section.shortcuts"),
                    shortcuts,
                ),
            )
    }

    fun messages(preferences: InlinePreferences): List<String> =
        sections(preferences).flatMap { it.items }

    companion object {
        private const val REQUEST = "openai.usage.quota.requestCompletion"

        fun inspect(
            project: Project?,
            keymap: Keymap = KeymapManager.getInstance().activeKeymap,
        ): CompletionSetupCheck {
            val providers = InlineCompletionProvider.extensions()
            val ours = providers.indexOfFirst { it is SubscriptionInlineProvider }
            val earlier = linkedSetOf<String>()
            val later = linkedSetOf<String>()
            providers.forEachIndexed { index, provider ->
                if (provider is SubscriptionInlineProvider) return@forEachIndexed
                val loader = provider.javaClass.classLoader as? PluginAwareClassLoader
                val name =
                    loader?.pluginDescriptor?.name?.takeIf { it.isNotBlank() }
                        ?: provider.javaClass.simpleName
                if (index < ours) earlier.add(name) else later.add(name)
            }
            val manual = keymap.getShortcuts(REQUEST).filterIsInstance<KeyboardShortcut>()
            val active = project?.takeUnless { it.isDisposed || it.isDefault }
            val root = active?.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }
            val noAi = root?.findChild(".noai") != null
            val restrictedRoot =
                active != null &&
                    !noAi &&
                    ReadAction.nonBlocking<Boolean> {
                            ProjectRootManager.getInstance(active).contentRoots.any {
                                it != root && it.findChild(".noai") != null
                            }
                        }
                        .expireWhen { active.isDisposed }
                        .executeSynchronously()
            return CompletionSetupCheck(
                registered = ours >= 0,
                earlier = earlier.toList(),
                later = (later - earlier).toList(),
                accept =
                    keymap
                        .getShortcuts(IdeActions.ACTION_INSERT_INLINE_COMPLETION)
                        .filterIsInstance<KeyboardShortcut>()
                        .firstOrNull()
                        ?.let(KeymapUtil::getShortcutText),
                manual = manual.map(KeymapUtil::getShortcutText),
                shared =
                    manual
                        .filter { keymap.getConflicts(REQUEST, it).isNotEmpty() }
                        .map(KeymapUtil::getShortcutText),
                autoPopup = CodeInsightSettings.getInstance().AUTO_POPUP_COMPLETION_LOOKUP,
                powerSave = PowerSaveMode.isEnabled(),
                paused = active?.completionPaused() == true,
                untrusted = active != null && !TrustedProjects.isProjectTrusted(active),
                noAi = noAi,
                restrictedRoot = restrictedRoot,
            )
        }
    }
}
