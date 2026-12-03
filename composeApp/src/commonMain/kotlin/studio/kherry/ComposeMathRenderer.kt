package studio.kherry

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import ru.wertik.orcex.layout.DrawCommand
import ru.wertik.orcex.layout.GlyphMetrics
import ru.wertik.orcex.layout.MathFontMetrics
import ru.wertik.orcex.layout.MathLayout
import ru.wertik.orcex.layout.MathStyle

internal class StudioMathRenderer(
    private val measurer: TextMeasurer,
    private val density: Density,
    private val family: FontFamily,
) : MathFontMetrics {
    fun textLayout(text: String, style: MathStyle, color: Color = Color.Unspecified) = measurer.measure(
        AnnotatedString(text),
        style = TextStyle(fontSize = with(density) { style.fontSize.toSp() }, fontFamily = family, color = color),
    )

    override fun measure(text: String, style: MathStyle): GlyphMetrics {
        val glyph = textLayout(text, style)
        return GlyphMetrics(glyph.multiParagraph.width, glyph.firstBaseline, glyph.multiParagraph.height - glyph.firstBaseline)
    }
}

@Composable
internal fun rememberComposeMathRenderer(family: FontFamily): StudioMathRenderer {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, density, family) { StudioMathRenderer(measurer, density, family) }
}

@Composable
internal fun OrcexMath(layout: MathLayout, renderer: StudioMathRenderer, color: Color, contentDescription: String?) {
    val size = with(LocalDensity.current) { Modifier.requiredSize(layout.width.toDp(), layout.height.toDp()) }
    val accessibility = if (contentDescription == null) Modifier else Modifier.semantics {
        this.contentDescription = contentDescription
    }
    Canvas(size.then(accessibility)) {
        for (command in layout.commands) {
            when (command) {
                is DrawCommand.Text -> {
                    val textColor = command.style.color?.let(::Color) ?: color
                    val text = renderer.textLayout(command.value, command.style, textColor)
                    drawText(text, topLeft = Offset(command.x, command.baseline - text.firstBaseline))
                }
                is DrawCommand.Line -> drawLine(
                    color = command.color?.let(::Color) ?: color,
                    start = Offset(command.startX, command.startY),
                    end = Offset(command.endX, command.endY),
                    strokeWidth = command.thickness,
                )
            }
        }
    }
}
