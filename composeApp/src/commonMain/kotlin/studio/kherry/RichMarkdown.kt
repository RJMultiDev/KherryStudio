package studio.kherry

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.rememberMarkdownState
import com.swithun.cmpmermaid.compose.MermaidDiagram
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import ru.wertik.orcex.core.LatexParser
import ru.wertik.orcex.layout.MathLayoutEngine
import ru.wertik.orcex.layout.MathFontMetrics
import ru.wertik.orcex.layout.MathStyle
import ru.wertik.orcex.render.compose.OrcexMath
import ru.wertik.orcex.render.compose.rememberComposeMathRenderer

internal val LocalCodeWrapMode = compositionLocalOf { CodeWrapMode.AUTO }
internal val LocalShowCodeLineNumbers = compositionLocalOf { false }
internal val LocalCollapseLongCode = compositionLocalOf { false }

private val collapsedCodeHeight = 350.dp

@Composable
internal fun RichMarkdown(text: String, headingJump: MarkdownHeadingJump? = null) {
    val uriHandler = LocalUriHandler.current
    val webLinks = remember(uriHandler) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (isMarkdownWebLink(uri)) runCatching { uriHandler.openUri(uri) }
            }
        }
    }
    val components = remember {
        markdownComponents(codeBlock = { block ->
            MarkdownCodeBlock(block.content, block.node, block.typography.code) { code, language, style ->
                ReadableCode(code, language, style)
            }
        }, codeFence = { block ->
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
                MarkdownCodeFence(block.content, block.node, block.typography.code) { code, _, style ->
                    ReadableCode(code, language, style)
                }
            }
        }, table = { ReadableTable(it) })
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
    CompositionLocalProvider(LocalUriHandler provides webLinks) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEachIndexed { index, block ->
                if (block.formula) {
                    DisplayMath(block.text)
                } else {
                    val inlineMath = remember(block.text) { prepareInlineMath(block.text) }
                    val state = rememberMarkdownState(inlineMath.markdown, retainState = true)
                    val jump = headingJump?.takeIf { it.anchor.part == index }
                    val blockComponents = remember(jump, block.text) {
                        if (jump == null) components else components.withHeadingJump(block.text, jump)
                    }
                    if (inlineMath.formulas.isEmpty()) {
                        Markdown(state, typography = typography, components = blockComponents)
                    } else {
                        val (annotator, inlineContent) = inlineMathRendering(inlineMath.formulas)
                        Markdown(state, typography = typography, components = blockComponents,
                            annotator = annotator, inlineContent = inlineContent)
                    }
                }
            }
        }
    }
}

internal fun isMarkdownWebLink(value: String): Boolean {
    if (!value.startsWith("https://", ignoreCase = true) && !value.startsWith("http://", ignoreCase = true)) return false
    val link = runCatching { Url(value) }.getOrNull() ?: return false
    return (link.protocol == URLProtocol.HTTP || link.protocol == URLProtocol.HTTPS) &&
        link.host.isNotBlank() && link.user == null && link.password == null
}

@Composable
private fun ReadableTable(table: MarkdownComponentModel) {
    val columns = remember(table.node) {
        table.node.findChildOfType(GFMElementTypes.HEADER)?.children?.count { it.type == GFMTokenTypes.CELL } ?: 1
    }.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewportWidth = maxWidth
        val cellWidth = (viewportWidth / columns).coerceAtLeast(104.dp)
        val dimens = markdownDimens(tableCellWidth = cellWidth, tableCellPadding = 8.dp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (cellWidth * columns > viewportWidth) {
                Text("横向滚动查看全部列", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CompositionLocalProvider(LocalMarkdownDimens provides dimens) {
                MarkdownTable(
                    table.content, table.node, table.typography.table,
                    headerBlock = { content, header, width, style ->
                        MarkdownTableHeader(content, header, width, style, verticalAlignment = Alignment.Top,
                            maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
                    },
                    rowBlock = { content, row, width, style ->
                        MarkdownTableRow(content, row, width, style, verticalAlignment = Alignment.Top,
                            maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
                    },
                )
            }
        }
    }
}

@Composable
private fun ReadableCode(code: String, language: String?, style: TextStyle) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val plain = remember(code) { AnnotatedString(code) }
    val highlighted by key(code, language, dark) {
        produceState(plain) {
            value = if (code.length > 16_000) plain else withContext(Dispatchers.Default) {
                runCatching { highlightCode(code, language, dark) }.getOrDefault(plain)
            }
        }
    }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val codeFileExporter = LocalCodeFileExporter.current
    val feedback = LocalCodeFileFeedback.current
    val dialogSettings = LocalCodeFileDialogSettings.current
    val scrollable = scroll.maxValue in 1 until Int.MAX_VALUE
    val atEnd = scroll.value == scroll.maxValue
    val wrapMode = LocalCodeWrapMode.current
    var wrapOverride by remember(wrapMode, language) { mutableStateOf<Boolean?>(null) }
    var wrappedLines by remember { mutableStateOf(false) }
    val showLineNumbers = LocalShowCodeLineNumbers.current
    val collapseLongCode = LocalCollapseLongCode.current
    val previewHeight = with(LocalDensity.current) { collapsedCodeHeight.roundToPx() }
    var expanded by remember(collapseLongCode, language) { mutableStateOf(false) }
    var bodyHeight by remember(collapseLongCode) { mutableStateOf(0) }
    val canCollapse = collapseLongCode && bodyHeight > previewHeight
    val bodyModifier = if (collapseLongCode) {
        Modifier.clipToBounds().layout { measurable, constraints ->
            val body = measurable.measure(constraints)
            val height = if (expanded) body.height else body.height.coerceAtMost(previewHeight)
            layout(body.width, height) { body.placeRelative(0, 0) }
        }.onSizeChanged { bodyHeight = it.height }
    } else Modifier
    val sourceLines = remember(code) { code.count { it == '\n' } + 1 }
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1600)
            copied = false
        }
    }
    Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer) {
        BoxWithConstraints {
            val defaultWrap = when (wrapMode) {
                CodeWrapMode.AUTO -> maxWidth < 420.dp && sourceLines <= 6 && code.length <= 500
                CodeWrapMode.WRAP -> true
                CodeWrapMode.SCROLL -> false
            }
            val wrap = wrapOverride ?: defaultWrap
            val overflowsLine = if (wrap) wrappedLines else scrollable
            Column {
                FlowRow(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(language?.takeIf { it.isNotBlank() } ?: "代码", Modifier.widthIn(max = 160.dp).padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (overflowsLine || wrapOverride != null) {
                        TextButton(onClick = { wrapOverride = (!wrap).takeUnless { it == defaultWrap } }) { Text(if (wrap) "横向查看" else "换行") }
                    }
                    if (scrollable && !wrap) {
                        TextButton(onClick = { scope.launch { scroll.animateScrollTo(if (atEnd) 0 else scroll.maxValue) } }) {
                            Text(if (atEnd) "返回行首" else "查看行尾")
                        }
                    }
                    if (canCollapse) {
                        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "折叠代码" else "展开代码") }
                    }
                    TextButton(onClick = { copyText(code); copied = true }) {
                        Text(if (copied) "已复制" else "复制")
                    }
                    if (codeFileExporter != null && feedback != null) {
                        TextButton(
                            enabled = !codeFileExporter.saving && code.isNotEmpty(),
                            onClick = { codeFileExporter.save(code, language, dialogSettings, feedback) },
                        ) { Text("保存代码") }
                    }
                }
                val codeWidth = if (wrap) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().horizontalScroll(scroll)
                val codeStyle = style.copy(fontFamily = FontFamily.Monospace)
                Box(bodyModifier) {
                    if (showLineNumbers) {
                        NumberedCode(highlighted, codeStyle, sourceLines, wrap, codeWidth) {
                            wrappedLines = it.lineCount > sourceLines
                        }
                    } else {
                        Box(codeWidth.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(highlighted, style = codeStyle, softWrap = wrap,
                                onTextLayout = { wrappedLines = it.lineCount > sourceLines })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberedCode(
    code: AnnotatedString,
    style: TextStyle,
    sourceLines: Int,
    wrap: Boolean,
    codeWidth: Modifier,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = 10)
    val density = LocalDensity.current
    val digits = remember(measurer, style, density) {
        (0..9).map { measurer.measure(it.toString(), style, softWrap = false) }
    }
    val digitWidth = digits.maxOf { it.size.width }
    val gutterWidth = with(density) { (digitWidth * sourceLines.toString().length).toDp() }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    var layout by remember(code.text) { mutableStateOf<TextLayoutResult?>(null) }
    val numberedBaselines = remember(code.text, layout) {
        val measured = layout
        if (measured == null) emptyList() else codeLineBaselines(code.text, measured)
    }

    Box(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
        Box(Modifier.padding(start = gutterWidth + 8.dp)) {
            Box(codeWidth.padding(end = 12.dp)) {
                Text(code, style = style, softWrap = wrap, onTextLayout = {
                    layout = it
                    onTextLayout(it)
                })
            }
        }
        Canvas(Modifier.matchParentSize()) {
            val xEnd = gutterWidth.toPx()
            numberedBaselines.forEach { (number, baseline) ->
                var x = xEnd
                var remaining = number
                while (remaining > 0) {
                    val digit = digits[remaining % 10]
                    x -= digitWidth
                    drawText(digit, color = color, topLeft = Offset(x, baseline - digit.firstBaseline))
                    remaining /= 10
                }
            }
        }
    }
}

private fun codeLineBaselines(code: String, layout: TextLayoutResult): List<Pair<Int, Float>> = buildList {
    var previousVisualLine = -1
    var sourceLine = 1
    for (offset in 0..code.length) {
        if (offset != 0 && code[offset - 1] != '\n') continue
        val visualLine = layout.getLineForOffset(offset)
        if (visualLine > previousVisualLine) {
            add(sourceLine to layout.getLineBaseline(visualLine))
            previousVisualLine = visualLine
        }
        sourceLine++
    }
}

private fun highlightCode(code: String, language: String?, dark: Boolean): AnnotatedString {
    val builder = Highlights.Builder().code(code).theme(SyntaxThemes.default(darkMode = dark))
    language?.let { SyntaxLanguage.getByName(it) }?.let { builder.language(it) }
    return buildAnnotatedString {
        append(code)
        for (highlight in builder.build().getHighlights()) {
            val span = when (highlight) {
                is ColorHighlight -> SpanStyle(color = Color(highlight.rgb).copy(alpha = 1f))
                is BoldHighlight -> SpanStyle(fontWeight = FontWeight.Bold)
            }
            addStyle(span, highlight.location.start, highlight.location.end)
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
    fun isIndentedCode(line: String): Boolean =
        line.startsWith("    ") || '\t' in line.takeWhile { it == ' ' || it == '\t' }
    while (index < lines.size) {
        val line = lines[index]
        val trimmed = line.trim()
        if (isIndentedCode(line)) {
            markdown.add(line)
            index++
            continue
        }
        val marker = trimmed.takeWhile { it == '`' }.takeIf { it.length >= 3 }
            ?: trimmed.takeWhile { it == '~' }.takeIf { it.length >= 3 }
        if (fence != null) {
            if (trimmed.startsWith(fence) && trimmed.all { it == fence.first() }) fence = null
        } else if (marker != null) {
            fence = marker
        } else {
            val delimiters = when {
                trimmed.startsWith("$$") && !trimmed.startsWith("$$$") -> "$$" to "$$"
                trimmed.startsWith("\\[") -> "\\[" to "\\]"
                else -> null
            }
            if (delimiters != null) {
                val (open, close) = delimiters
                val initial = trimmed.removePrefix(open)
                if (initial.endsWith(close) && initial.length > close.length) {
                    flush()
                    parts.add(MarkdownPart(initial.removeSuffix(close).trim(), formula = true))
                    index++
                    continue
                }
                val end = (index + 1 until lines.size).asSequence()
                    .takeWhile { !lines[it].trimStart().startsWith("```") && !lines[it].trimStart().startsWith("~~~") }
                    .firstOrNull { lines[it].trimEnd().endsWith(close) }
                if (end != null) {
                    val body = buildList {
                        if (initial.isNotEmpty()) add(initial)
                        addAll(lines.subList(index + 1, end))
                        val final = lines[end].trimEnd().removeSuffix(close)
                        if (final.isNotBlank()) add(final)
                    }.joinToString("\n")
                    if (body.isNotBlank()) {
                        flush()
                        parts.add(MarkdownPart(body, formula = true))
                        index = end + 1
                        continue
                    }
                }
            }
        }
        markdown.add(line)
        index++
    }
    flush()
    return parts
}

internal fun layoutLatex(formula: String, renderer: MathFontMetrics, textSize: Float) =
    if (formula.length > 2048 || formula.count { it == '{' } > 120) null
    else runCatching {
        MathLayoutEngine(renderer).layout(LatexParser().parse(formula), MathStyle(fontSize = textSize))
    }.getOrNull()?.takeIf { it.width.isFinite() && it.width > 0 && it.height.isFinite() && it.height > 0 }

@Composable
private fun DisplayMath(formula: String) {
    val renderer = rememberComposeMathRenderer(FontFamily.Serif)
    val textSize = with(LocalDensity.current) { 18.sp.toPx() }
    val layout = remember(formula, renderer, textSize) {
        layoutLatex(formula, renderer, textSize)
    }
    if (layout == null) {
        Text(formula)
    } else {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
            OrcexMath(layout, renderer, color = MaterialTheme.colorScheme.onSurface, contentDescription = formula)
        }
    }
}
