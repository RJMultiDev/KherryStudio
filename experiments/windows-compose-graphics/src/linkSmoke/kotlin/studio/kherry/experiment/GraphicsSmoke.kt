package studio.kherry.experiment

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap

fun graphicsSmokeMain() {
    val background = Color(0xff112233)
    val foreground = Color(0xffaabbcc)
    val image = ImageBitmap(3, 2)
    val canvas = Canvas(image)
    val paint = Paint().apply { color = background }
    canvas.drawRect(Rect(0f, 0f, 3f, 2f), paint)
    paint.color = foreground
    canvas.drawRect(Rect(1f, 0f, 3f, 1f), paint)

    val pixels = image.toPixelMap()
    check(pixels[0, 0] == background)
    check(pixels[1, 0] == foreground)
    check(pixels[2, 1] == background)
    println("Windows Compose Canvas graphics smoke passed")
}
