package de.moritzf.quota.idea.ui.popup

import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.shared.ProviderQuota
import javax.swing.Icon
import javax.swing.JPanel

/** Keep the account heading in place while a reading loads, fails or becomes available. */
internal abstract class ProviderPopupSection<Q : ProviderQuota>(
    private val quotaType: Class<Q>,
    private val providerName: String,
    icon: Icon,
) : JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)) {
    var accountId: String? = null
    var accountTitle: String? = null
    val accountLabel: String
        get() = sectionTitle(providerName)

    private val title = createSectionTitleLabel(providerName, icon)
    private val warning = createWarningLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val placeholder = createMutedLabel("").apply { border = JBUI.Borders.emptyTop(2) }
    private val firstDetail: Int

    init {
        isOpaque = false
        add(createSeparatedBlock())
        add(title)
        add(warning)
        add(placeholder)
        firstDetail = componentCount
    }

    fun update(quota: ProviderQuota?, error: String?, visible: Boolean) {
        isVisible = visible
        if (!visible) return
        setTitle()
        showWarning(error)
        placeholder.isVisible = false
        if (!error.isNullOrBlank() || !quotaType.isInstance(quota)) {
            hideDetails()
            if (error.isNullOrBlank()) showPlaceholder(message("quota.popup.loading"))
            return
        }
        showQuota(quotaType.cast(quota))
        if (
            !warning.isVisible &&
                (firstDetail until componentCount).none { getComponent(it).isVisible }
        ) {
            showPlaceholder(message("quota.popup.noData"))
        }
    }

    protected abstract fun showQuota(quota: Q)

    /** Includes dynamically added limits, credits and actions from the previous reading. */
    protected fun hideDetails() {
        for (index in firstDetail until componentCount) getComponent(index).isVisible = false
    }

    protected fun showWarning(text: String?) {
        warning.text = text.orEmpty()
        warning.isVisible = !text.isNullOrBlank()
    }

    protected fun showLimitReached(name: String = providerName) {
        showWarning(message("quota.popup.limitReached", name))
    }

    private fun showPlaceholder(text: String) {
        placeholder.text = text
        placeholder.isVisible = true
    }

    protected fun setTitle(plan: String? = null, base: String = providerName) {
        title.text = sectionTitle(base, plan)
    }

    protected fun sectionTitle(base: String, plan: String? = null): String {
        val account = accountTitle?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            account != null -> "$base ($account)"
            !plan.isNullOrBlank() -> "$base ($plan)"
            else -> base
        }
    }
}
