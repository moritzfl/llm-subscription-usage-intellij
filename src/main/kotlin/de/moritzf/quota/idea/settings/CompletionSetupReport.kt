package de.moritzf.quota.idea.settings

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.Box
import javax.swing.JPanel

/** Grouped, read-only setup guidance. Keep provider diagnostics out of editor prompts and logs. */
internal class CompletionSetupReport : JPanel(GridBagLayout()) {
    private var row = 0

    init {
        isOpaque = false
    }

    fun showMessage(text: String) {
        clear()
        addLabel(JBLabel(wrappingHtml(text)))
        finish()
    }

    fun show(sections: List<CompletionSetupSection>) {
        clear()
        sections.forEachIndexed { index, section ->
            if (index > 0) addStrut(10)
            if (section.title.isNotBlank()) {
                addLabel(
                    JBLabel(section.title).apply { font = font.deriveFont(Font.BOLD) },
                    bottom = 4,
                )
            }
            section.items.forEach { item ->
                addLabel(JBLabel(wrappingHtml("• $item")), left = 12, bottom = 2)
            }
        }
        finish()
    }

    override fun getMinimumSize(): Dimension = Dimension(0, super.getMinimumSize().height)

    private fun clear() {
        removeAll()
        row = 0
    }

    private fun addLabel(label: JBLabel, top: Int = 0, left: Int = 0, bottom: Int = 0) {
        val constraints =
            GridBagConstraints().apply {
                gridx = 0
                gridy = row++
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
                anchor = GridBagConstraints.NORTHWEST
                insets = Insets(JBUI.scale(top), JBUI.scale(left), JBUI.scale(bottom), 0)
            }
        add(label, constraints)
    }

    private fun addStrut(height: Int) {
        val constraints =
            GridBagConstraints().apply {
                gridx = 0
                gridy = row++
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
            }
        add(Box.createVerticalStrut(JBUI.scale(height)), constraints)
    }

    private fun finish() {
        val constraints =
            GridBagConstraints().apply {
                gridx = 0
                gridy = row
                weightx = 1.0
                weighty = 1.0
                fill = GridBagConstraints.VERTICAL
            }
        add(Box.createVerticalGlue(), constraints)
        revalidate()
        repaint()
    }
}
