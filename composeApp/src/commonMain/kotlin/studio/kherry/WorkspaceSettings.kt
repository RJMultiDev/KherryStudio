package studio.kherry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class SettingsSection(val title: String, val icon: StudioIcon) {
    APPEARANCE("聊天与外观", StudioIcon.SETTINGS),
    PROVIDERS("模型供应商", StudioIcon.MODELS),
    MODEL_REQUEST("模型请求", StudioIcon.REQUESTS),
    LIBRARY("资料库", StudioIcon.LIBRARY),
    TOOLS("工作区工具", StudioIcon.TOOLS),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SettingsChoiceField(
    title: String,
    value: String,
    options: List<T>,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    select: (T) -> Unit,
) {
    val available = enabled && options.isNotEmpty()
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            Surface(
                modifier = Modifier.fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = available)
                    .semantics {
                        contentDescription = title
                        stateDescription = value
                    },
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, if (available) colors.outline else colors.outlineVariant),
                contentColor = if (available) colors.onSurface else colors.onSurfaceVariant,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(value, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded)
                }
            }
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, matchAnchorWidth = false) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(label(option), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        onClick = { select(option); expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceSettingsDialog(
    section: SettingsSection?,
    compact: Boolean,
    select: (SettingsSection?) -> Unit,
    close: () -> Unit,
    detailTitle: String? = null,
    leaveDetail: (() -> Unit)? = null,
    content: @Composable (SettingsSection) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val page = section ?: if (compact) null else SettingsSection.APPEARANCE
    val back: (() -> Unit)? = leaveDetail ?: if (compact && page != null) ({ select(null) }) else null
    val indexOnly = compact && page == null
    val currentContent by rememberUpdatedState(content)
    val body = remember {
        movableContentOf<SettingsSection> { visible -> key(visible) { currentContent(visible) } }
    }
    Dialog(
        onDismissRequest = back ?: close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(if (compact) 8.dp else 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                Modifier.widthIn(max = 920.dp).fillMaxWidth().heightIn(max = 690.dp)
                    .then(if (indexOnly) Modifier.wrapContentHeight() else Modifier.fillMaxHeight()),
                shape = MaterialTheme.shapes.extraLarge,
                color = colors.surface,
            ) {
                if (compact) {
                    Column(Modifier.fillMaxWidth().then(if (indexOnly) Modifier.wrapContentHeight() else Modifier.fillMaxHeight())) {
                        SettingsHeader(
                            page, detailTitle, back, close,
                            Modifier.padding(start = if (indexOnly) 24.dp else 12.dp, end = 8.dp),
                        )
                        if (page == null) {
                            SettingsIndex(
                                select,
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                            )
                        } else {
                            HorizontalDivider(color = colors.outlineVariant)
                            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                body(page)
                            }
                        }
                    }
                } else {
                    val selected = requireNotNull(page)
                    Row(Modifier.fillMaxSize()) {
                        Surface(
                            modifier = Modifier.width(224.dp).fillMaxHeight(),
                            color = colors.surfaceContainer,
                        ) {
                            Column(Modifier.fillMaxSize().padding(12.dp)) {
                                Text(
                                    "设置",
                                    Modifier.padding(start = 16.dp, top = 18.dp, bottom = 20.dp).semantics { heading() },
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                SettingsSections(selected, select, Modifier.weight(1f))
                            }
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 24.dp, vertical = 16.dp)) {
                            SettingsHeader(selected, detailTitle, back = leaveDetail, close = close)
                            val contentWidth = if (selected == SettingsSection.APPEARANCE || selected == SettingsSection.MODEL_REQUEST) {
                                Modifier.widthIn(max = 570.dp).fillMaxWidth()
                            } else Modifier.fillMaxWidth()
                            HorizontalDivider(contentWidth.padding(top = 8.dp, bottom = 16.dp), color = colors.outlineVariant)
                            Box(Modifier.weight(1f).then(contentWidth)) { body(selected) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHeader(
    page: SettingsSection?,
    detailTitle: String?,
    back: (() -> Unit)?,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (back != null) {
            IconButton(onClick = back) { StudioGlyph(StudioIcon.BACK, if (detailTitle == null) "返回设置目录" else "返回${page?.title.orEmpty()}") }
        } else if (page != null) {
            Surface(
                modifier = Modifier.size(42.dp),
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Box(contentAlignment = Alignment.Center) { StudioGlyph(page.icon) }
            }
        }
        Text(
            detailTitle ?: page?.title ?: "设置",
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        IconButton(onClick = close) { StudioGlyph(StudioIcon.CLOSE, "关闭设置") }
    }
}

@Composable
private fun SettingsSections(
    current: SettingsSection,
    select: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val destinationColors = NavigationDrawerItemDefaults.colors(
        selectedContainerColor = colors.primaryContainer,
        selectedIconColor = colors.onPrimaryContainer,
        selectedTextColor = colors.onPrimaryContainer,
        unselectedContainerColor = colors.surfaceContainer,
        unselectedIconColor = colors.onSurfaceVariant,
        unselectedTextColor = colors.onSurface,
    )
    Column(
        modifier.selectableGroup().settingsVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SettingsSection.entries.forEach { option ->
            NavigationDrawerItem(
                selected = current == option,
                onClick = { select(option) },
                colors = destinationColors,
                icon = { StudioGlyph(option.icon, modifier = Modifier.size(20.dp)) },
                label = { Text(option.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun SettingsIndex(select: (SettingsSection) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.settingsVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SettingsSection.entries.forEachIndexed { index, option ->
            val top = if (index == 0) 20.dp else 6.dp
            val bottom = if (index == SettingsSection.entries.lastIndex) 20.dp else 6.dp
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                color = colors.surfaceContainer,
                contentColor = colors.onSurfaceVariant,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(role = Role.Button) { select(option) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StudioGlyph(option.icon, modifier = Modifier.size(20.dp))
                    Text(
                        option.title, Modifier.weight(1f),
                        color = colors.onSurface, style = MaterialTheme.typography.titleMedium,
                    )
                    StudioGlyph(StudioIcon.NEXT, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
