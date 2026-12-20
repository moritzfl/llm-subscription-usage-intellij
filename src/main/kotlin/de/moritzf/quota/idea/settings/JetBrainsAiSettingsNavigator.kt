package de.moritzf.quota.idea.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.options.ex.Settings
import com.intellij.openapi.ui.Messages
import de.moritzf.quota.idea.common.QuotaBundle.message
import javax.swing.JComponent

internal object JetBrainsAiSettingsNavigator {
    private const val AIR_ACCOUNTS_ID = "com.intellij.air.settings.ai.providers"
    private const val AI_ASSISTANT_PROVIDERS_ID = "ml.llm.LLMThirdPartyAiProvidersConfigurable"

    fun openInline(invoker: JComponent) =
        open(
            invoker,
            "editor.preferences.completion.inline",
            message("settings.completion.inline"),
            message("settings.completion.unavailable"),
        )

    fun openKeymap(invoker: JComponent) =
        open(
            invoker,
            "preferences.keymap",
            message("settings.completion.keymap"),
            message("settings.completion.unavailable"),
        )

    fun openPopup(invoker: JComponent) =
        open(
            invoker,
            "editor.preferences.completion.popup",
            message("settings.completion.popup"),
            message("settings.completion.unavailable"),
        )

    fun openCompletion(invoker: JComponent) =
        open(
            invoker,
            "openai.usage.quota.settings",
            message("settings.completion.tab"),
            message("settings.completion.unavailable"),
            message("settings.completion.tab"),
        )

    fun openAirAccounts(invoker: JComponent) =
        open(
            invoker,
            AIR_ACCOUNTS_ID,
            message("settings.proxy.air.accounts"),
            message("settings.proxy.air.accounts.unavailable"),
        )

    fun openAiCompletion(invoker: JComponent) =
        open(
            invoker,
            AI_ASSISTANT_PROVIDERS_ID,
            message("settings.proxy.fim.legacy.open"),
            message("settings.proxy.fim.legacy.unavailable"),
            searchText = "AI Completion",
        )

    private fun open(
        invoker: JComponent,
        configurableId: String,
        title: String,
        unavailable: String,
        searchText: String? = null,
    ) {
        val context = DataManager.getInstance().getDataContext(invoker)
        val settings = Settings.KEY.getData(context)
        if (settings != null) {
            val configurable = settings.find(configurableId)
            if (configurable == null) {
                Messages.showInfoMessage(invoker, unavailable, title)
            } else if (searchText == null) {
                settings.select(configurable)
            } else {
                settings.select(configurable, searchText)
            }
            return
        }
        val project = CommonDataKeys.PROJECT.getData(context)
        ShowSettingsUtil.getInstance()
            .showSettingsDialog(
                project,
                { (it as? SearchableConfigurable)?.id == configurableId },
                null,
            )
    }
}
