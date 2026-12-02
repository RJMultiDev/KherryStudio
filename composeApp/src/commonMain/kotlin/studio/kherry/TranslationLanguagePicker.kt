package studio.kherry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private data class TranslationLanguage(val label: String, val english: String, val code: String, val alias: String = "") {
    fun matches(query: String): Boolean = label.contains(query, true) || english.contains(query, true) ||
        code.contains(query, true) || alias.contains(query, true)
}

private val translationLanguages = listOf(
    TranslationLanguage("英语", "English", "en-US"),
    TranslationLanguage("简体中文", "Chinese (Simplified)", "zh-CN", "zh-Hans"),
    TranslationLanguage("繁体中文", "Chinese (Traditional)", "zh-TW", "zh-Hant"),
    TranslationLanguage("日语", "Japanese", "ja-JP"),
    TranslationLanguage("韩语", "Korean", "ko-KR"),
    TranslationLanguage("法语", "French", "fr-FR"),
    TranslationLanguage("德语", "German", "de-DE"),
    TranslationLanguage("意大利语", "Italian", "it-IT"),
    TranslationLanguage("西班牙语", "Spanish", "es-ES"),
    TranslationLanguage("葡萄牙语", "Portuguese", "pt-PT"),
    TranslationLanguage("俄语", "Russian", "ru-RU"),
    TranslationLanguage("波兰语", "Polish", "pl-PL"),
    TranslationLanguage("捷克语", "Czech", "cs-CZ"),
    TranslationLanguage("阿拉伯语", "Arabic", "ar-SA"),
    TranslationLanguage("土耳其语", "Turkish", "tr-TR"),
    TranslationLanguage("泰语", "Thai", "th-TH"),
    TranslationLanguage("越南语", "Vietnamese", "vi-VN"),
    TranslationLanguage("印度尼西亚语", "Indonesian", "id-ID", "印尼语"),
    TranslationLanguage("乌尔都语", "Urdu", "ur-PK"),
    TranslationLanguage("马来语", "Malay", "ms-MY"),
    TranslationLanguage("乌克兰语", "Ukrainian", "uk-UA"),
)

@Composable
internal fun TranslationLanguagePicker(current: String, close: () -> Unit, pick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val matches = translationLanguages.filter { it.matches(query.trim().replace('_', '-')) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("选择目标语言") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSearchField(query, "搜索语言名或代码", {
                    query = it
                    list.requestScrollToItem(0)
                }, Modifier.fillMaxWidth())
                if (matches.isEmpty()) {
                    Text("未找到语言。也可以在目标语言框中手动输入。")
                } else LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).settingsTouchScroll(list), state = list,
                ) {
                    items(matches, key = { it.code }) { language ->
                        val chosen = current.trim() == language.label
                        DropdownMenuItem(
                            modifier = Modifier.semantics { selected = chosen },
                            text = {
                                Column {
                                    Text(language.label)
                                    Text("${language.english} · ${language.code}", style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            trailingIcon = if (chosen) { { StudioGlyph(StudioIcon.CHECK) } } else null,
                            onClick = { pick(language.label) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
