package de.moritzf.quota.idea.ui.popup

import com.intellij.openapi.ui.VerticalFlowLayout
import com.intellij.ui.JBColor
import com.intellij.ui.RoundedLineBorder
import com.intellij.util.ui.JBUI
import de.moritzf.quota.idea.common.QuotaBundle.message
import de.moritzf.quota.idea.settings.QuotaColorMode
import de.moritzf.quota.idea.ui.QuotaUiUtil
import de.moritzf.quota.idea.ui.indicator.QuotaIcons
import java.awt.Dimension
import java.time.Duration
import javax.swing.BorderFactory
import javax.swing.JPanel

/** A read-only sample using the popup's own components and the settings dialog's draft. */
internal class QuotaPopupPreview :
    JPanel(VerticalFlowLayout(VerticalFlowLayout.TOP, 0, 0, true, false)) {
    private val session = WindowBlockPanel()
    private val weekly = WindowBlockPanel(5)

    init {
        background = JBUI.CurrentTheme.Popup.BACKGROUND
        border =
            BorderFactory.createCompoundBorder(
                RoundedLineBorder(JBColor.border(), JBUI.scale(10), JBUI.scale(1)),
                JBUI.Borders.empty(6, POPUP_SIDE_INSET, 9, POPUP_SIDE_INSET),
            )
        add(
            createPopupTitleLabel(message("settings.indicator.popupPreview")).apply {
                labelFor = this@QuotaPopupPreview
            },
        )
        add(createSeparatedBlock())
        add(
            createSectionTitleLabel(
                message("settings.indicator.sampleProvider"),
                QuotaIcons.STATUS,
            ),
        )
        add(session)
        add(weekly)
    }

    override fun getPreferredSize() =
        Dimension(JBUI.scale(POPUP_WIDTH), super.getPreferredSize().height)

    override fun getMinimumSize() = Dimension(0, preferredSize.height)

    fun showQuota(showRemaining: Boolean, colorMode: QuotaColorMode) {
        fun WindowBlockPanel.sample(duration: Duration, used: Int, resetIn: Duration) {
            val reset = QuotaUiUtil.formatResetInSeconds(resetIn.seconds)
            update(
                describeDurationLimitLabel(duration, ""),
                "${quotaPercentText(used, showRemaining)} - $reset",
                used,
                showRemaining = showRemaining,
                colorMode = colorMode,
            )
        }
        session.sample(Duration.ofHours(5), 75, Duration.ofHours(2).plusMinutes(9))
        weekly.sample(Duration.ofDays(7), 32, Duration.ofDays(4).plusHours(2))
    }
}
