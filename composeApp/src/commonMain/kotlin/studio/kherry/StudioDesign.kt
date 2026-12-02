package studio.kherry

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StudioMaterial(
    dark: Boolean,
    accent: StudioAccent,
    desktopScale: Int = 0,
    codeWrapMode: CodeWrapMode = CodeWrapMode.AUTO,
    showCodeLineNumbers: Boolean = false,
    collapseLongCode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = remember(dark, accent) {
        val ink = if (dark) Color(0xFFE9F0EA) else Color(0xFF18231C)
        val neutral = if (dark) Color(0xFF111713) else Color(0xFFFCFCF8)
        val primary = Color(if (dark) accent.dark else accent.light)
        val secondary = lerp(primary, if (dark) Color(0xFFFFC2A6) else Color(0xFF854527), 0.64f)
        val tertiary = if (dark) Color(0xFFE5BBFF) else Color(0xFF69478C)
        val base = if (dark) darkColorScheme() else lightColorScheme()
        fun tone(color: Color, amount: Float) = lerp(neutral, color, amount)
        val containerInk = if (dark) ink else lerp(primary, Color.Black, 0.62f)
        base.copy(
            primary = primary,
            onPrimary = if (dark) Color(0xFF16291E) else Color.White,
            primaryContainer = tone(primary, if (dark) 0.27f else 0.18f),
            onPrimaryContainer = containerInk,
            secondary = secondary,
            onSecondary = if (dark) Color(0xFF2F1C13) else Color.White,
            secondaryContainer = tone(secondary, if (dark) 0.24f else 0.14f),
            onSecondaryContainer = if (dark) ink else lerp(secondary, Color.Black, 0.58f),
            tertiary = tertiary,
            onTertiary = if (dark) Color(0xFF2D173D) else Color.White,
            tertiaryContainer = tone(tertiary, if (dark) 0.24f else 0.13f),
            onTertiaryContainer = if (dark) ink else lerp(tertiary, Color.Black, 0.56f),
            background = neutral,
            onBackground = ink,
            surface = neutral,
            onSurface = ink,
            surfaceVariant = tone(primary, if (dark) 0.23f else 0.12f),
            onSurfaceVariant = if (dark) Color(0xFFBBCAC0) else Color(0xFF46584C),
            surfaceContainerLowest = if (dark) Color(0xFF0D120F) else Color.White,
            surfaceContainerLow = tone(primary, 0.045f),
            surfaceContainer = tone(primary, 0.075f),
            surfaceContainerHigh = tone(primary, 0.115f),
            surfaceContainerHighest = tone(primary, 0.16f),
            outline = if (dark) Color(0xFF849B8B) else Color(0xFF687E6E),
            outlineVariant = tone(primary, if (dark) 0.33f else 0.22f),
            surfaceTint = primary,
        )
    }
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = MotionScheme.expressive(),
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(32.dp),
        ),
        typography = StudioTypography,
        content = {
            val native = LocalDensity.current
            val density = if (canDetachWorkspaceWindow && desktopScale in 75..250) {
                Density(desktopScale / 100f, native.fontScale)
            } else native
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalCodeWrapMode provides codeWrapMode,
                LocalShowCodeLineNumbers provides showCodeLineNumbers,
                LocalCollapseLongCode provides collapseLongCode,
                content = content,
            )
        },
    )
}

@Composable
internal fun ChatFontScale(size: Int, content: @Composable () -> Unit) {
    val parent = LocalDensity.current
    val density = remember(parent, size) {
        if (size == DEFAULT_CHAT_FONT_SIZE) parent
        else Density(parent.density, parent.fontScale * size.validChatFontSize() / DEFAULT_CHAT_FONT_SIZE)
    }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

private val StudioTypography = Typography().let {
    it.copy(
        displaySmall = it.displaySmall.copy(fontWeight = FontWeight.ExtraBold, lineHeight = 49.sp),
        headlineMedium = it.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = it.bodyLarge.copy(lineHeight = 26.sp),
    )
}

internal enum class StudioIcon {
    MARK, CHAT, ADD, SEARCH, LIBRARY, TOOLS, MODELS, REQUESTS, SETTINGS, MORE,
    SEND, STOP, IMAGE, PIN, CLOSE, BACK, NEXT, DOWN, CHECK, SORT, ARCHIVE, DOWNLOAD,
}

@Composable
internal fun StudioGlyph(glyph: StudioIcon, description: String? = null, modifier: Modifier = Modifier) {
    val ink = LocalContentColor.current
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.then(semantics).size(22.dp)) {
        val unit = size.minDimension / 24f
        fun point(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(vararg points: Pair<Int, Int>, filled: Boolean = false) {
            val path = Path().apply {
                moveTo(points[0].first * unit, points[0].second * unit)
                points.drop(1).forEach { (x, y) -> lineTo(x * unit, y * unit) }
                if (filled) close()
            }
            if (filled) drawPath(path, ink) else drawPath(path, ink, style = Stroke(1.8f * unit, cap = StrokeCap.Round))
        }
        fun dot(x: Int, y: Int, radius: Float = 1.65f) = drawCircle(ink, radius * unit, point(x, y))
        when (glyph) {
            StudioIcon.MARK -> {
                line(11 to 2, 14 to 8, 20 to 11, 14 to 14, 11 to 21, 8 to 14, 2 to 11, 8 to 8, filled = true)
                dot(20, 4, 1.5f)
            }
            StudioIcon.CHAT -> line(4 to 5, 20 to 5, 20 to 16, 9 to 16, 4 to 20, 4 to 5)
            StudioIcon.ADD -> { line(5 to 12, 19 to 12); line(12 to 5, 12 to 19) }
            StudioIcon.ARCHIVE -> {
                line(4 to 4, 20 to 4, 20 to 8, 4 to 8, 4 to 4)
                line(6 to 8, 6 to 20, 18 to 20, 18 to 8)
                line(10 to 12, 14 to 12)
            }
            StudioIcon.SORT -> {
                line(4 to 6, 20 to 6)
                line(4 to 12, 15 to 12)
                line(4 to 18, 10 to 18)
            }
            StudioIcon.SEARCH -> {
                drawCircle(ink, 5.2f * unit, point(10, 10), style = Stroke(1.8f * unit))
                line(14 to 14, 20 to 20)
            }
            StudioIcon.LIBRARY -> {
                line(4 to 5, 4 to 19, 20 to 19, 20 to 5, 4 to 5)
                line(8 to 9, 16 to 9)
                line(8 to 14, 13 to 14)
            }
            StudioIcon.TOOLS -> for (x in listOf(5, 12, 19)) for (y in listOf(5, 12, 19)) dot(x, y)
            StudioIcon.MODELS -> {
                line(12 to 3, 21 to 8, 12 to 13, 3 to 8, 12 to 3)
                line(3 to 12, 12 to 17, 21 to 12)
                line(3 to 16, 12 to 21, 21 to 16)
            }
            StudioIcon.REQUESTS -> {
                line(3 to 5, 21 to 5, 21 to 19, 3 to 19, 3 to 5)
                line(7 to 9, 10 to 12, 7 to 15)
                line(13 to 15, 17 to 15)
            }
            StudioIcon.SETTINGS -> {
                line(4 to 7, 20 to 7); line(4 to 17, 20 to 17)
                dot(9, 7, 2.7f); dot(15, 17, 2.7f)
            }
            StudioIcon.MORE -> { dot(5, 12); dot(12, 12); dot(19, 12) }
            StudioIcon.SEND -> line(5 to 12, 12 to 5, 19 to 12, 12 to 5, 12 to 20)
            StudioIcon.STOP -> drawRoundRect(ink, topLeft = point(6, 6), size = Size(12 * unit, 12 * unit))
            StudioIcon.IMAGE -> {
                line(4 to 4, 20 to 4, 20 to 20, 4 to 20, 4 to 4)
                dot(9, 9)
                line(5 to 17, 10 to 13, 13 to 16, 17 to 12, 20 to 15)
            }
            StudioIcon.PIN -> {
                line(8 to 4, 16 to 4, 15 to 9, 18 to 13, 18 to 15, 6 to 15, 6 to 13, 9 to 9, 8 to 4)
                line(12 to 15, 12 to 21)
            }
            StudioIcon.BACK -> line(14 to 5, 7 to 12, 14 to 19)
            StudioIcon.NEXT -> line(10 to 5, 17 to 12, 10 to 19)
            StudioIcon.DOWNLOAD -> {
                line(12 to 3, 12 to 15)
                line(7 to 10, 12 to 15, 17 to 10)
                line(5 to 17, 5 to 20, 19 to 20, 19 to 17)
            }
            StudioIcon.DOWN -> line(5 to 9, 12 to 16, 19 to 9)
            StudioIcon.CHECK -> line(5 to 12, 10 to 17, 20 to 7)
            StudioIcon.CLOSE -> { line(6 to 6, 18 to 18); line(6 to 18, 18 to 6) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StudioMark() {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialShapes.SoftBurst.toShape(),
        color = colors.primary,
        contentColor = colors.onPrimary,
        modifier = Modifier.size(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            StudioGlyph(StudioIcon.MARK)
        }
    }
}

@Composable
internal fun WorkspaceShortcut(
    label: String,
    icon: StudioIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioGlyph(icon, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun ChatWelcome(modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val roomForMark = maxHeight >= 200.dp
        val useDisplay = maxWidth >= 430.dp && maxHeight >= 350.dp
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (roomForMark) StudioMark()
            Text(
                "今天想聊些什么？",
                style = if (useDisplay) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}
