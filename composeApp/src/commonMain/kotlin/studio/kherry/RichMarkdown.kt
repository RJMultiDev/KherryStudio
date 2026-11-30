package studio.kherry

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.elements.highlightedCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.swithun.cmpmermaid.compose.MermaidDiagram
import org.intellij.markdown.MarkdownTokenTypes
import ru.wertik.orcex.core.LatexParser
import ru.wertik.orcex.layout.MathLayoutEngine
import ru.wertik.orcex.layout.MathStyle
import ru.wertik.orcex.render.compose.OrcexMath
import ru.wertik.orcex.render.compose.rememberComposeMathRenderer

@Composable
internal fun RichMarkdown(text: String) {
    val components = remember {
        markdownComponents(codeBlock = highlightedCodeBlock, codeFence = { block ->
            val language = block.node.children.firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG }
                ?.let { block.content.substring(it.startOffset, it.endOffset).trim().substringBefore(' ').lowercase() }
            if (language in setOf("mermaid", "latex", "math")) {
                MarkdownCodeFence(block.content, block.node) { code, _, _ ->
                    when {
                        code.length > 16_000 -> Text(code)
                        language == "mermaid" -> {
                            MermaidDiagram(code, modifier = Modifier.fillMaxWidth().height(260.dp))
                        }
                        else -> DisplayMath(code)
                    }
                }
            } else {
                highlightedCodeFence(block)
            }
        })
    }
    val theme = MaterialTheme.typography
    val typography = markdownTypography(
        h1 = theme.headlineSmall,
        h2 = theme.titleLarge,
        h3 = theme.titleMedium,
        h4 = theme.titleSmall,
        h5 = theme.labelLarge,
        h6 = theme.labelMedium,
    )
    val blocks = remember(text) { splitDisplayMath(text) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            if (block.formula) DisplayMath(block.text)
            else Markdown(block.text, typography = typography, components = components)
        }
    }
}

internal data class MarkdownPart(val text: String, val formula: Boolean = false)

internal fun splitDisplayMath(text: String): List<MarkdownPart> {
    val lines = text.lines()
    val parts = mutableListOf<MarkdownPart>()
    val markdown = mutableListOf<String>()
    var fence: String? = null
    var index = 0
    fun flush() {
        val content = markdown.joinToString("\n")
        if (content.isNotBlank()) parts.add(MarkdownPart(content))
        markdown.clear()
    }
    while (index < lines.size) {
        val line = lines[index]
        val trimmed = line.trim()
        val marker = trimmed.takeWhile { it == '`' }.takeIf { it.length >= 3 }
            ?: trimmed.takeWhile { it == '~' }.takeIf { it.length >= 3 }
        if (fence != null) {
            if (trimmed.startsWith(fence) && trimmed.all { it == fence.first() }) fence = null
        } else if (marker != null) {
            fence = marker
        } else {
            val delimiter = "$$"
            val closing = if (trimmed == delimiter) delimiter else if (trimmed == "\\[") "\\]" else null
            if (closing != null) {
                val end = (index + 1 until lines.size).firstOrNull { lines[it].trim() == closing }
                if (end != null) {
                    flush()
                    parts.add(MarkdownPart(lines.subList(index + 1, end).joinToString("\n"), formula = true))
                    index = end + 1
                    continue
                }
            } else if (trimmed.length > 4 && trimmed.startsWith(delimiter) && trimmed.endsWith(delimiter)) {
                flush()
                parts.add(MarkdownPart(trimmed.removeSurrounding(delimiter).trim(), formula = true))
                index++
                continue
            }
        }
        markdown.add(line)
        index++
    }
    flush()
    return parts
}

@Composable
private fun DisplayMath(formula: String) {
    val renderer = rememberComposeMathRenderer(FontFamily.Serif)
    val textSize = with(LocalDensity.current) { 18.sp.toPx() }
    val layout = remember(formula, renderer, textSize) {
        if (formula.length > 2048 || formula.count { it == '{' } > 120) null
        else runCatching {
            MathLayoutEngine(renderer).layout(LatexParser().parse(formula), MathStyle(fontSize = textSize))
        }.getOrNull()
    }
    if (layout == null) {
        Text(formula)
    } else {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
            OrcexMath(layout, renderer, color = MaterialTheme.colorScheme.onSurface, contentDescription = formula)
        }
    }
}
