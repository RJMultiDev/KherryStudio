package studio.kherry

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.model.DefaultMarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser
import ru.wertik.orcex.render.compose.OrcexMath
import ru.wertik.orcex.render.compose.rememberComposeMathRenderer

internal data class InlineFormula(val source: String, val latex: String)
internal data class InlineMathSource(val markdown: String, val formulas: Map<Char, InlineFormula>)

internal fun prepareInlineMath(source: String): InlineMathSource {
    if ('$' !in source && "\\(" !in source) return InlineMathSource(source, emptyMap())
    val protected = BooleanArray(source.length)
    fun visit(node: ASTNode) {
        when (node.type) {
            MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_SPAN,
            MarkdownElementTypes.HTML_BLOCK, MarkdownTokenTypes.HTML_TAG, MarkdownElementTypes.AUTOLINK,
            MarkdownElementTypes.INLINE_LINK, MarkdownElementTypes.FULL_REFERENCE_LINK,
            MarkdownElementTypes.SHORT_REFERENCE_LINK, MarkdownElementTypes.LINK_DEFINITION,
            MarkdownElementTypes.IMAGE, GFMTokenTypes.GFM_AUTOLINK ->
                protected.fill(true, node.startOffset, node.endOffset)
            else -> node.children.forEach(::visit)
        }
    }
    visit(MarkdownParser(GFMFlavourDescriptor(), cancellationToken = CancellationToken.NonCancellable)
        .buildMarkdownTreeFromString(source as CharSequence))

    val formulas = linkedMapOf<Char, InlineFormula>()
    val output = StringBuilder(source)
    var marker = 0xe000
    val used = source.toSet()
    fun escaped(at: Int): Boolean {
        var previous = at - 1
        while (previous >= 0 && source[previous] == '\\') previous--
        return (at - previous - 1) % 2 == 1
    }
    fun singleDollar(at: Int): Boolean =
        source[at] == '$' && source.getOrNull(at - 1) != '$' && source.getOrNull(at + 1) != '$'

    var index = 0
    while (index < source.length) {
        val parens = source.startsWith("\\(", index)
        val open = if (parens) 2 else 1
        if (protected[index] || escaped(index) || (!parens && !singleDollar(index)) ||
            (source.getOrNull(index + open) == null || (!parens && source[index + open].isWhitespace()))) {
            index++
            continue
        }
        var end = index + open
        while (end < source.length && end - index <= 2048 && source[end] !in "\r\n" && !protected[end]) {
            if (parens && source.startsWith("\\)", end) && !escaped(end)) break
            if (!parens && singleDollar(end) && !escaped(end)) break
            end++
        }
        val close = if (parens) 2 else 1
        if (end > index + open && end < source.length && !protected[end] && end - index <= 2048 && source.substring(index + open, end).isNotBlank() &&
            (if (parens) source.startsWith("\\)", end) else singleDollar(end) &&
                !source[end - 1].isWhitespace() && source.getOrNull(end + 1)?.isDigit() != true)
        ) {
            while (marker <= 0xf8ff && marker.toChar() in used) marker++
            if (marker > 0xf8ff) break
            val key = marker++.toChar()
            val finish = end + close
            formulas[key] = InlineFormula(source.substring(index, finish), source.substring(index + open, end))
            // Preserve Markdown AST offsets used by heading navigation.
            for (at in index until finish) output.setCharAt(at, key)
            index = finish
        } else {
            index++
        }
    }
    return InlineMathSource(output.toString(), formulas)
}

@Composable
internal fun inlineMathRendering(formulas: Map<Char, InlineFormula>): Pair<MarkdownAnnotator, DefaultMarkdownInlineContent> {
    val renderer = rememberComposeMathRenderer(FontFamily.Serif)
    val density = LocalDensity.current
    val fontSize = MaterialTheme.typography.bodyLarge.fontSize.takeIf { it.value.isFinite() } ?: 16.sp
    val color = MaterialTheme.colorScheme.onSurface
    val layouts = remember(formulas, renderer, density, fontSize) {
        formulas.mapNotNull { (key, formula) ->
            layoutLatex(formula.latex, renderer, with(density) { fontSize.toPx() })?.let { key to it }
        }.toMap()
    }
    val annotator = remember(formulas, layouts) {
        markdownAnnotator { content, child ->
            if (child.type != MarkdownTokenTypes.TEXT) false else {
                val text = child.getUnescapedTextInNode(content)
                var at = 0
                var plainStart = 0
                while (at < text.length) {
                    val key = text[at]
                    val formula = formulas[key]
                    if (formula == null) {
                        at++
                    } else {
                        append(text.substring(plainStart, at))
                        if (key in layouts) appendInlineContent("math-${key.code}", formula.source)
                        else append(formula.source)
                        do { at++ } while (at < text.length && text[at] == key)
                        plainStart = at
                    }
                }
                if (plainStart == 0) false else {
                    append(text.substring(plainStart))
                    true
                }
            }
        }
    }
    val inline = remember(layouts, formulas, density, renderer, color) {
        DefaultMarkdownInlineContent(layouts.entries.associate { (key, layout) ->
            "math-${key.code}" to InlineTextContent(
                with(density) { Placeholder(layout.width.toSp(), layout.height.toSp(), PlaceholderVerticalAlign.TextCenter) },
            ) {
                OrcexMath(layout, renderer, color = color, contentDescription = formulas[key]?.latex)
            }
        })
    }
    return annotator to inline
}
