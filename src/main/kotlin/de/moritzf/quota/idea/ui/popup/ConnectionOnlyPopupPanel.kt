package de.moritzf.quota.idea.ui.popup

import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.ui.components.JBLabel
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.compatible.compatibleEndpoint
import de.moritzf.quota.idea.openai.OpenAiProxyStatus
import de.moritzf.quota.idea.settings.QuotaSettingsState
import de.moritzf.quota.idea.ui.indicator.ProviderAuthState
import de.moritzf.quota.idea.ui.indicator.ProviderUiRegistry
import javax.swing.JPanel

/** Configuration and local server state, never an inferred upstream health check. */
internal class ConnectionOnlyPopupPanel(
    private val credentialState: (String) -> ProviderAuthState,
) : JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)) {
    init {
        isOpaque = false
    }

    fun update(settings: QuotaSettingsState, proxy: OpenAiProxyStatus) {
        removeAll()
        val visibleAccounts = settings.accounts.filterNot { it.hiddenFromPopup }
        add(
            JBLabel(
                if (visibleAccounts.isEmpty())
                    message(
                        "quota.popup.connections.hidden",
                        message("settings.account.showConnection"),
                    )
                else message("quota.popup.connections.noQuota"),
            ),
        )
        visibleAccounts.forEach { account ->
            val type = account.providerType() ?: return@forEach
            val endpoint = compatibleEndpoint(account)
            add(createSeparatedBlock())
            add(
                createSectionTitleLabel(
                    settings.accountListLabel(account),
                    ProviderUiRegistry.forType(type).icon,
                ),
            )
            add(
                TruncatingPopupLabel(
                    endpoint?.baseUri?.toString() ?: message("quota.popup.connections.noUrl"),
                ),
            )
            val credentials =
                when (credentialState(account.id)) {
                    ProviderAuthState.AUTHENTICATED -> message("quota.popup.connections.configured")
                    ProviderAuthState.UNAUTHENTICATED -> message("quota.popup.connections.setup")
                    ProviderAuthState.UNKNOWN -> message("quota.popup.connections.loading")
                }
            add(createMutedLabel(credentials))
        }
        add(createSeparatedBlock())
        add(createWindowTitleLabel(message("quota.popup.proxy")))
        add(
            JBLabel(
                when {
                    proxy.running -> message("quota.popup.proxy.running")
                    !proxy.enabled -> message("quota.popup.proxy.off")
                    proxy.error != null -> message("quota.popup.proxy.failed")
                    else -> message("quota.popup.proxy.starting")
                },
            ),
        )
        if (proxy.running) add(TruncatingPopupLabel(proxy.baseUrl))
        if (proxy.enabled && proxy.error != null) add(createWarningLabel(proxy.error))
    }
}
