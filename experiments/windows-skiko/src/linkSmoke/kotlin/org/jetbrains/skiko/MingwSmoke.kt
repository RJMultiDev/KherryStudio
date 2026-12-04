package org.jetbrains.skiko

import org.jetbrains.skia.Paint
import org.jetbrains.skia.Pixmap
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use

fun mingwSmokeMain() {
    val background = 0xff112233u.toInt()
    val foreground = 0xffaabbccu.toInt()
    Surface.makeRasterN32Premul(3, 2).use { surface ->
        surface.canvas.clear(background)
        Paint().use { paint ->
            paint.color = foreground
            surface.canvas.drawRect(Rect.makeLTRB(1f, 0f, 3f, 1f), paint)
        }
        Pixmap().use { pixmap ->
            check(surface.peekPixels(pixmap))
            check(pixmap.getColor(0, 0) == background)
            check(pixmap.getColor(1, 0) == foreground)
            check(pixmap.getColor(2, 1) == background)
        }
    }
    println("Windows Skiko Kotlin API raster smoke passed")
}
