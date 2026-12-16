package de.moritzf.quota.idea.ui.popup

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.common.QuotaUsageService
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import de.moritzf.quota.idea.ui.indicator.clampPercent
import de.moritzf.quota.openai.OpenAiCodexQuota
import de.moritzf.quota.openai.OpenAiCredits
import de.moritzf.quota.openai.OpenAiSpendControl
import de.moritzf.quota.openai.RateLimitResetCredit
import de.moritzf.quota.openai.UsageWindow
import de.moritzf.quota.openai.formatApproxMessages
import de.moritzf.quota.openai.hasDetail
import de.moritzf.quota.openai.hasSpendControlDetail
import de.moritzf.quota.openai.isAssignedCreditsQuota
import java.awt.Component
import java.awt.Cursor
import java.awt.FlowLayout
import java.util.Locale
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import kotlin.math.roundToInt

internal class OpenAiPopupSection :
    ProviderPopupSection<OpenAiCodexQuota>(
        OpenAiCodexQuota::class.java,
        "Codex",
        QuotaIcons.OPENAI,
    ) {
    private val primaryBlock = WindowBlockPanel(3)
    private val secondaryBlock = WindowBlockPanel(5)
    private val creditsBlock = WindowBlockPanel(5)
    private val resetCreditsPanel =
        JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(3), 0)).apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(5)
        }
    private val extraLimitBlocks = mutableListOf<WindowBlockPanel>()
    private val reviewSeparator = createSeparatedBlock()
    private val reviewTitle =
        createSectionTitleLabel(message("quota.popup.codeReview"), QuotaIcons.OPENAI)
    private val reviewPrimaryBlock = WindowBlockPanel(3)
    private val reviewSecondaryBlock = WindowBlockPanel(5)

    init {
        add(primaryBlock)
        add(secondaryBlock)
        add(resetCreditsPanel)
        add(creditsBlock)
        add(reviewSeparator)
        add(reviewTitle)
        add(reviewPrimaryBlock)
        add(reviewSecondaryBlock)
    }

    override fun showQuota(quota: OpenAiCodexQuota) {
        val hasReviewData =
            quota.reviewPrimary != null ||
                quota.reviewSecondary != null ||
                quota.reviewAllowed != null ||
                quota.reviewLimitReached != null
        showWarning(getLimitWarning(quota))

        val hasMainData =
            quota.primary != null ||
                quota.secondary != null ||
                quota.isAssignedCreditsQuota() ||
                quota.hasSpendControlDetail() ||
                quota.extraRateLimits.isNotEmpty() ||
                quota.resetCreditsAvailableCount > 0
        val reviewOnly = hasReviewData && !hasMainData
        if (reviewOnly) setTitle(base = message("quota.popup.codeReview"))
        else setTitle(quota.planType?.let(::codexPlanLabel))

        quota.primary?.let { primaryBlock.updateWindow(it, "Primary") } ?: primaryBlock.clear()
        quota.secondary?.let { secondaryBlock.updateWindow(it, "Secondary") }
            ?: secondaryBlock.clear()
        if (
            quota.credits != null &&
                (quota.isAssignedCreditsQuota() || quota.hasSpendControlDetail())
        ) {
            creditsBlock.updateAssignedCredits(
                quota.credits!!,
                quota.spendControl,
                quota.rateLimitReachedType,
            )
        } else if (quota.hasSpendControlDetail()) {
            creditsBlock.updateSpendControlOnly(quota.spendControl!!)
        } else {
            creditsBlock.clear()
        }
        updateResetCredits(quota.resetCreditsAvailableCount, quota.resetCredits)
        ensureExtraLimitBlockCount(quota.extraRateLimits.size)
        extraLimitBlocks.forEachIndexed { index, block ->
            quota.extraRateLimits.getOrNull(index)?.let { extra ->
                block.updateNamedWindow(extra.window, extra.title)
            } ?: block.clear()
        }

        reviewSeparator.isVisible = hasReviewData && !reviewOnly
        reviewTitle.isVisible = reviewSeparator.isVisible
        reviewTitle.text = sectionTitle(message("quota.popup.codeReview"))
        quota.reviewPrimary?.let { reviewPrimaryBlock.updateWindow(it, "Primary") }
            ?: reviewPrimaryBlock.clear()
        quota.reviewSecondary?.let { reviewSecondaryBlock.updateWindow(it, "Secondary") }
            ?: reviewSecondaryBlock.clear()
    }

    private fun WindowBlockPanel.updateWindow(window: UsageWindow, fallbackLabel: String) {
        val percent = clampPercent(window.usedPercent.roundToInt())
        val title = describeWindowLabel(window, fallbackLabel)
        updateWindowContent(window, title, percent)
    }

    private fun WindowBlockPanel.updateNamedWindow(window: UsageWindow, title: String) {
        val percent = clampPercent(window.usedPercent.roundToInt())
        updateWindowContent(window, title, percent)
    }

    private fun WindowBlockPanel.updateWindowContent(
        window: UsageWindow,
        title: String,
        percent: Int,
    ) {
        val resetText = QuotaUiUtil.formatReset(window.resetsAt)
        var info = "$percent% used"
        if (resetText != null) info += " - $resetText"
        update(title, info, percent)
    }

    private fun ensureExtraLimitBlockCount(count: Int) {
        if (count <= extraLimitBlocks.size) return
        repeat(count - extraLimitBlocks.size) {
            val block = WindowBlockPanel(5)
            extraLimitBlocks.add(block)
            val resetIndex =
                getComponentZOrder(resetCreditsPanel).takeIf { it >= 0 } ?: componentCount
            add(block, resetIndex)
        }
        revalidate()
    }

    private fun WindowBlockPanel.updateAssignedCredits(
        credits: OpenAiCredits,
        spendControl: OpenAiSpendControl?,
        rateLimitReachedType: String?,
    ) {
        val (info, percent) = describeAssignedCredits(credits, spendControl, rateLimitReachedType)
        update("Assigned credits", info, percent)
    }

    private fun WindowBlockPanel.updateSpendControlOnly(spendControl: OpenAiSpendControl) {
        val (info, percent) = describeSpendControl(spendControl)
        update("Credit limit", info, percent)
    }

    private fun updateResetCredits(availableCount: Int, resetCredits: List<RateLimitResetCredit>) {
        resetCreditsPanel.removeAll()
        if (availableCount <= 0) {
            resetCreditsPanel.isVisible = false
            return
        }

        resetCreditsPanel.add(JLabel("Resets available: $availableCount"))
        resetCreditsPanel.add(
            ActionLink("Use reset…") { event ->
                    runOutsidePopup(event.source as JComponent) { parent ->
                        confirmAndReset(parent, resetCredits.firstOrNull()?.creditId)
                    }
                }
                .apply {
                    icon = AllIcons.Actions.Restart
                    toolTipText =
                        resetTokenTooltip(
                            "Use one Codex usage limit reset",
                            resetCredits.map { it.expiresAt },
                            availableCount,
                        )
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                },
        )
        resetCreditsPanel.isVisible = true
    }

    private fun confirmAndReset(parent: Component, creditId: String?) {
        val confirmed =
            MessageDialogBuilder.yesNo(
                    "Reset Codex Limits",
                    "Use one available Codex usage limit reset now?",
                )
                .yesText(message("quota.reset.title"))
                .noText("Cancel")
                .icon(AllIcons.Actions.Restart)
                .ask(parent)
        if (!confirmed) {
            return
        }

        resetCreditsPanel.components.filterIsInstance<ActionLink>().forEach { it.isEnabled = false }
        ApplicationManager.getApplication().executeOnPooledThread {
            runCatching {
                val resolvedAccountId =
                    accountId
                        ?: runCatching {
                            de.moritzf.quota.idea.settings.QuotaSettingsState.getInstance()
                                .defaultAccount(
                                    de.moritzf.quota.idea.common.QuotaProviderType.OPEN_AI,
                                )
                                ?.id
                        }
                            .getOrNull()
                        ?: return@runCatching
                QuotaUsageService.getInstance()
                    .consumeOpenAiResetCredit(creditId, resolvedAccountId)
            }
                .onFailure { exception ->
                    ApplicationManager.getApplication().invokeLater {
                        Messages.showErrorDialog(
                            parent,
                            exception.message ?: "Reset request failed",
                            "Reset Codex Limits",
                        )
                    }
                }
        }
    }

    private fun describeAssignedCredits(
        credits: OpenAiCredits,
        spendControl: OpenAiSpendControl?,
        rateLimitReachedType: String?,
    ): Pair<String, Int> {
        when {
            credits.unlimited == true -> return "Unlimited" to 0
            rateLimitReachedType == "workspace_member_credits_depleted" ->
                return "Assigned credits depleted" to 100
            credits.overageLimitReached == true -> return "Overage limit reached" to 100
            spendControl?.hasDetail() == true -> return describeSpendControl(spendControl)
            credits.hasCredits == false -> return "Depleted" to 100
            !credits.balance.isNullOrBlank() -> {
                val balance = formatCreditsBalance(credits.balance)
                val hints = buildList {
                    formatApproxMessages(credits.approxLocalMessages)?.let {
                        add("~$it local messages")
                    }
                    formatApproxMessages(credits.approxCloudMessages)?.let {
                        add("~$it cloud messages")
                    }
                }
                var info = "$$balance remaining"
                if (hints.isNotEmpty()) {
                    info += " (${hints.joinToString(", ")})"
                }
                return info to 0
            }
            credits.hasCredits == true -> {
                val hints = buildList {
                    formatApproxMessages(credits.approxLocalMessages)?.let {
                        add("~$it local messages")
                    }
                    formatApproxMessages(credits.approxCloudMessages)?.let {
                        add("~$it cloud messages")
                    }
                }
                val info =
                    if (hints.isEmpty()) {
                        "Available"
                    } else {
                        "Available (${hints.joinToString(", ")})"
                    }
                return info to 0
            }
        }

        spendControl?.let {
            return describeSpendControl(it)
        }

        return "Unknown" to 0
    }

    private fun describeSpendControl(spendControl: OpenAiSpendControl): Pair<String, Int> {
        val percent =
            when {
                spendControl.reached == true -> 100
                spendControl.usedPercent != null ->
                    clampPercent(spendControl.usedPercent.roundToInt())
                else -> 0
            }
        // Team/business spend_control uses Codex credit units, not USD.
        val cap = spendControl.individualLimit?.takeIf { it > 0.0 }
        val used = spendControl.used
        val info = buildString {
            when {
                spendControl.reached == true && cap != null ->
                    append("Cap reached (${formatCreditAmount(cap)} credits)")
                spendControl.reached == true -> append("Credit cap reached")
                cap != null && used != null ->
                    append("${formatCreditAmount(used)} / ${formatCreditAmount(cap)} credits")
                cap != null -> append("Cap ${formatCreditAmount(cap)} credits")
                else -> append("Credit limit")
            }
        }
        return info to percent
    }

    private fun formatCreditsBalance(balance: String): String {
        return balance.toDoubleOrNull()?.let(::formatCreditsLimit) ?: balance
    }

    private fun formatCreditsLimit(value: Double): String = formatCreditAmount(value)

    private fun formatCreditAmount(value: Double): String {
        return if (value >= 100.0 || value == value.toLong().toDouble()) {
            value.roundToInt().toString()
        } else {
            String.format(Locale.US, "%.2f", value)
        }
    }
}
