package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class SettingsSection(val title: String, val icon: StudioIcon) {
    APPEARANCE("聊天与外观", StudioIcon.SETTINGS),
    PROVIDERS("模型供应商", StudioIcon.MODELS),
    LIBRARY("资料库", StudioIcon.LIBRARY),
    TOOLS("工作区工具", StudioIcon.TOOLS),
}

@Composable
internal fun WorkspaceSettingsDialog(
    section: SettingsSection,
    select: (SettingsSection) -> Unit,
    close: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                Modifier.widthIn(max = 900.dp).heightIn(max = 680.dp).fillMaxSize(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 650.dp
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("设置", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                            IconButton(onClick = close) { StudioGlyph(StudioIcon.CLOSE, "关闭设置") }
                        }
                        HorizontalDivider()
                        if (wide) {
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                Surface(
                                    modifier = Modifier.width(204.dp).fillMaxHeight(),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Column(
                                        Modifier.selectableGroup().verticalScroll(rememberScrollState()).padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        SettingsSections(section, select)
                                    }
                                }
                                SettingsContent(section, Modifier.weight(1f), content)
                            }
                        } else {
                            Column(
                                Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                SettingsSection.entries.chunked(2).forEach { options ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        options.forEach { option ->
                                            FilterChip(
                                                selected = section == option,
                                                onClick = { select(option) },
                                                modifier = Modifier.weight(1f),
                                                label = { Text(option.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            )
                                        }
                                    }
                                }
                            }
                            SettingsContent(section, Modifier.weight(1f), content)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSections(section: SettingsSection, select: (SettingsSection) -> Unit) {
    SettingsSection.entries.forEach { option ->
        NavigationDrawerItem(
            selected = section == option,
            onClick = { select(option) },
            icon = { StudioGlyph(option.icon, modifier = Modifier.size(20.dp)) },
            label = { Text(option.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
    }
}

@Composable
private fun SettingsContent(section: SettingsSection, modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(section.title, style = MaterialTheme.typography.titleLarge)
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}
