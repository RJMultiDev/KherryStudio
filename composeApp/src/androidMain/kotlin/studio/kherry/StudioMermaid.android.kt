package studio.kherry

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.swithun.cmpmermaid.compose.MermaidDiagram

@Composable
internal actual fun StudioMermaidDiagram(code: String, modifier: Modifier) {
    MermaidDiagram(code, modifier = modifier)
}
