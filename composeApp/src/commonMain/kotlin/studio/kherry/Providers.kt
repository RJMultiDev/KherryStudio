package studio.kherry

import kotlinx.serialization.Serializable

internal const val DEFAULT_OPENAI_MODEL = "gpt-6.2-astra"

@Serializable
internal data class ProviderProfile(
    val id: Int,
    val name: String,
    val endpoint: String,
    val model: String,
    val models: List<String> = listOf(model),
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI,
    val pinnedModels: Set<String> = emptySet(),
    val discoveredModels: Set<String> = emptySet(),
)

@Serializable
internal enum class ProviderProtocol(val label: String) {
    OPENAI("OpenAI 兼容"), ANTHROPIC("Anthropic Messages"), CODEX("Codex OAuth"),
}

internal fun ProviderProfile.supportedOnPlatform(supportsCodex: Boolean): Boolean =
    protocol != ProviderProtocol.CODEX || supportsCodex

internal fun defaultProviderForPlatform(
    profiles: List<ProviderProfile>,
    preferredId: Int,
    supportsCodex: Boolean,
): ProviderProfile {
    val supported = profiles.filter { it.supportedOnPlatform(supportsCodex) }
    return supported.firstOrNull { it.id == preferredId } ?: supported.firstOrNull() ?: profiles.first()
}

internal fun ProviderProfile.modelIds(): List<String> =
    (listOf(model) + models).filter { it.isNotBlank() }.distinct()

internal fun ProviderProfile.modelPickerIds(pinnedOnly: Boolean = false): List<String> {
    if (pinnedModels.isEmpty()) return if (pinnedOnly) emptyList() else modelIds()
    val (pinned, other) = modelIds().partition { it in pinnedModels }
    return if (pinnedOnly) pinned else pinned + other
}

internal fun ProviderProfile.toggleModelPin(id: String): ProviderProfile = when {
    id in pinnedModels -> copy(pinnedModels = pinnedModels - id)
    id !in modelIds() -> this
    else -> copy(models = if (id in models) models else models + id, pinnedModels = pinnedModels + id)
}

internal fun ProviderProfile.withValidModelPins(): ProviderProfile = copy(pinnedModels = pinnedModels.intersect(modelIds().toSet()))

internal data class ModelCatalogRefresh(val models: List<String>, val discovered: Set<String>, val removedCount: Int)

internal fun refreshModelCatalog(
    current: List<String>,
    discovered: Set<String>,
    fetched: List<String>,
    protectedModels: Set<String>,
): ModelCatalogRefresh {
    val incoming = fetched.asSequence().map(String::trim).filter(String::isNotEmpty).toSet()
    if (incoming.isEmpty()) return ModelCatalogRefresh(current, discovered, removedCount = 0)
    val retained = current.filter { it !in discovered || it in incoming || it in protectedModels }
    val newModels = incoming - current.toSet()
    return ModelCatalogRefresh(
        retained + newModels,
        discovered.intersect(retained.toSet()) + newModels,
        removedCount = current.size - retained.size,
    )
}

internal enum class ProviderPreset(
    val title: String,
    val endpoint: String,
    val suggestedModel: String,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI,
) {
    OPENAI("OpenAI", "https://api.openai.com/v1", DEFAULT_OPENAI_MODEL),
    CODEX("OpenAI Codex", "", DEFAULT_OPENAI_MODEL, ProviderProtocol.CODEX),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", "claude-sonnet-4-6", ProviderProtocol.ANTHROPIC),
    OLLAMA("Ollama", "http://localhost:11434/v1", "llama3.2"),
    LM_STUDIO("LM Studio", "http://localhost:1234/v1", ""),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    QWEN("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    ZHIPU("智谱 AI（GLM）", "https://open.bigmodel.cn/api/paas/v4", "glm-5.2"),
    MOONSHOT("Moonshot", "https://api.moonshot.cn/v1", "kimi-k2.5"),
    SILICONFLOW("硅基流动", "https://api.siliconflow.cn/v1", ""),
    MISTRAL("Mistral", "https://api.mistral.ai/v1", "mistral-small-latest"),
    XAI("xAI", "https://api.x.ai/v1", ""),
    GROQ("Groq", "https://api.groq.com/openai/v1", ""),
    CUSTOM("自定义", "", "");

    fun profile(id: Int) = ProviderProfile(id, title, endpoint, suggestedModel, protocol = protocol)
}
