package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.elements.highlightedCodeFence
import com.mikepenz.markdown.m3.Markdown

@Composable
internal fun RichMarkdown(text: String) {
    val components = remember { markdownComponents(codeBlock = highlightedCodeBlock, codeFence = highlightedCodeFence) }
    Markdown(text, components = components)
}
