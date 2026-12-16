package de.moritzf.quota.idea.ui

import de.moritzf.quota.idea.settings.layoutHeadless
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JComponent
import javax.swing.UIManager

/** Render an already laid-out Swing fixture for inspection alongside the test reports. */
internal fun JComponent.writeUiSnapshot(name: String) {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val graphics = image.createGraphics()
    try {
        // Swing's HTML labels learn the available line width on the first paint.
        printAll(graphics)
        layoutHeadless(this)
        graphics.color = UIManager.getColor("Panel.background")
        graphics.fillRect(0, 0, width, height)
        printAll(graphics)
    } finally {
        graphics.dispose()
    }
    val file = File("build/reports/ui/$name.png")
    file.parentFile.mkdirs()
    ImageIO.write(image, "png", file)
}
