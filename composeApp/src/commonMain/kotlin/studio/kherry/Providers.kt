package studio.kherry

import kotlinx.serialization.Serializable

@Serializable
internal data class ProviderProfile(
    val id: Int,
    val name: String,
    val endpoint: String,
    val model: String,
    val models: List<String> = listOf(model),
)

internal enum class ProviderPreset(val title: String, val endpoint: String, val suggestedModel: String) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    CUSTOM("自定义", "", "");

    fun profile(id: Int) = ProviderProfile(id, title, endpoint, suggestedModel)
}
