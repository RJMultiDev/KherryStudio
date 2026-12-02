package studio.kherry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.annotator.DefaultAnnotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.model.markdownAnnotator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser

internal data class MarkdownHeadingAnchor(val part: Int, val offset: Int)
internal data class MarkdownOutlineEntry(val anchor: MarkdownHeadingAnchor, val level: Int, val label: String)

internal fun markdownOutline(text: String): List<MarkdownOutlineEntry> = buildList {
    val parser = MarkdownParser(GFMFlavourDescriptor(), cancellationToken = CancellationToken.NonCancellable)
    val annotation = DefaultAnnotatorSettings(TextLinkStyles(), SpanStyle(), markdownAnnotator(), highlightSpanStyle = SpanStyle())
    splitDisplayMath(text).forEachIndexed { part, section ->
        if (section.formula) return@forEachIndexed
        fun visit(node: ASTNode) {
            val level = when (node.type) {
                MarkdownElementTypes.ATX_1, MarkdownElementTypes.SETEXT_1 -> 1
                MarkdownElementTypes.ATX_2, MarkdownElementTypes.SETEXT_2 -> 2
                MarkdownElementTypes.ATX_3 -> 3
                MarkdownElementTypes.ATX_4 -> 4
                MarkdownElementTypes.ATX_5 -> 5
                MarkdownElementTypes.ATX_6 -> 6
                else -> null
            }
            if (level != null) {
                val caption = node.findChildOfType(MarkdownTokenTypes.ATX_CONTENT)
                    ?: node.findChildOfType(MarkdownTokenTypes.SETEXT_CONTENT)
                val label = caption?.let { section.text.buildMarkdownAnnotatedString(it, TextStyle.Default, annotation).text.trim() }
                if (!label.isNullOrBlank()) add(MarkdownOutlineEntry(MarkdownHeadingAnchor(part, node.startOffset), level, label))
            } else {
                node.children.forEach(::visit)
            }
        }
        visit(parser.buildMarkdownTreeFromString(section.text as CharSequence))
    }
}

@Composable
internal fun MessageOutlineDialog(text: String, close: () -> Unit, navigate: (MarkdownHeadingAnchor) -> Unit) {
    val result by produceState<Result<List<MarkdownOutlineEntry>>?>(null, text) {
        value = withContext(Dispatchers.Default) { runCatching { markdownOutline(text) } }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("消息大纲") },
        text = {
            val outline = result
            val entries = outline?.getOrNull().orEmpty()
            when {
                outline == null -> CircularProgressIndicator()
                outline.isFailure -> Text("无法读取这条回复的标题。")
                entries.isEmpty() -> Text("这条回复没有 Markdown 标题。")
                else -> {
                    val list = rememberLazyListState()
                    val minimumLevel = entries.minOf { it.level }
                    val labels = remember(entries) {
                        val totals = entries.groupingBy { it.label }.eachCount()
                        val occurrences = mutableMapOf<String, Int>()
                        entries.associate { entry ->
                            val caption = entry.label
                            val occurrence = (occurrences[caption] ?: 0) + 1
                            occurrences[caption] = occurrence
                            entry.anchor to if (totals.getValue(caption) > 1) "$caption（第 ${occurrence} 处）" else caption
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).settingsTouchScroll(list), state = list) {
                        items(entries, key = { "${it.anchor.part}:${it.anchor.offset}" }) { entry ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        labels.getValue(entry.anchor),
                                        Modifier.padding(start = ((entry.level - minimumLevel).coerceAtMost(3) * 12).dp),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = { navigate(entry.anchor) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}

internal class MarkdownHeadingJump(
    val anchor: MarkdownHeadingAnchor,
    val locate: suspend (MarkdownHeadingJump, LayoutCoordinates) -> Unit,
)

internal fun MarkdownComponents.withHeadingJump(source: String, jump: MarkdownHeadingJump): MarkdownComponents {
    fun anchored(render: MarkdownComponent): MarkdownComponent = { block ->
        if (block.node.startOffset == jump.anchor.offset && block.content == source) {
            var coordinates by remember(jump) { mutableStateOf<LayoutCoordinates?>(null) }
            Box(
                Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraSmall)
                    .onGloballyPositioned { coordinates = it },
            ) { render(block) }
            LaunchedEffect(jump) {
                jump.locate(jump, snapshotFlow { coordinates }.filterNotNull().first { it.isAttached })
            }
        } else {
            render(block)
        }
    }
    val original = this
    return object : MarkdownComponents by original {
        override val heading1 = anchored(original.heading1)
        override val heading2 = anchored(original.heading2)
        override val heading3 = anchored(original.heading3)
        override val heading4 = anchored(original.heading4)
        override val heading5 = anchored(original.heading5)
        override val heading6 = anchored(original.heading6)
        override val setextHeading1 = anchored(original.setextHeading1)
        override val setextHeading2 = anchored(original.setextHeading2)
    }
}
