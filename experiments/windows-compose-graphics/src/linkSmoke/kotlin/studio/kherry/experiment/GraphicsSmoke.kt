package studio.kherry.experiment

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp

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
    verifyText()
    verifyComposeWindow()
    println("Windows Compose Canvas and paragraph raster smoke passed")
}


private fun verifyText() {
    val width = 240
    val height = 48
    val image = ImageBitmap(width, height)
    val paragraph = Paragraph(
        text = "Compose مرحبًا",
        style = TextStyle(fontSize = 22.sp, textDirection = TextDirection.Ltr),
        constraints = Constraints(maxWidth = width),
        density = Density(1f),
        fontFamilyResolver = createFontFamilyResolver(),
    )
    check(paragraph.lineCount == 1)
    check(paragraph.getLineWidth(0) > 0f)
    val canvas = Canvas(image)
    canvas.drawRect(Rect(0f, 0f, width.toFloat(), height.toFloat()), Paint().apply { color = Color.White })
    paragraph.paint(canvas, color = Color.Black)
    val pixels = image.toPixelMap()
    check((0 until height).any { y -> (0 until width).any { x -> pixels[x, y] != Color.White } })
}
