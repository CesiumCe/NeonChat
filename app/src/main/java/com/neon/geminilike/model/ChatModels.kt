package com.neon.geminilike.model

import java.util.UUID

data class ApiProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val cachedModels: List<String> = emptyList(),
    val selectedModel: String = ""
) {
    val isDeepSeekOfficial: Boolean
        get() = baseUrl.contains("api.deepseek.com", ignoreCase = true)
}

data class MessageSegment(
    val type: String, // "reasoning" | "tool" | "text"
    val text: String
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val reasoning: String = "",
    val segments: List<MessageSegment> = emptyList(),
    val imageBase64: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isError: Boolean = false
)

data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "新对话",
    val messages: List<ChatMessage> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class AppSettings(
    val profiles: List<ApiProfile> = defaultProfiles(),
    val activeProfileId: String = "preset-deepseek",
    val systemPrompt: String = "你是一个专业、友好、简洁的 AI 助手。",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 8192,
    val sendMaxTokens: Boolean = false,
    val darkTheme: Boolean = true,
    val enableWebSearch: Boolean = false,
    val deepseekSearchApiKey: String = ""
) {
    val activeProfile: ApiProfile
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.first()

    /** Resolve DeepSeek API key for standalone Search API: explicit search key first, then DeepSeek profile key */
    fun resolveDeepSeekSearchKey(): String {
        if (deepseekSearchApiKey.isNotBlank()) return deepseekSearchApiKey.trim()
        return profiles.firstOrNull { it.isDeepSeekOfficial && it.apiKey.isNotBlank() }?.apiKey?.trim().orEmpty()
    }

    companion object {
        fun defaultProfiles(): List<ApiProfile> = listOf(
            ApiProfile(
                id = "preset-deepseek",
                name = "DeepSeek 官方",
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "",
                cachedModels = listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-chat", "deepseek-reasoner"),
                selectedModel = "deepseek-flash"
            ),
            ApiProfile(
                id = "preset-whu",
                name = "高校 MaaS 平台",
                baseUrl = "https://maas.whu.edu.cn/v1",
                apiKey = "",
                cachedModels = emptyList(),
                selectedModel = ""
            ),
            ApiProfile(
                id = "preset-gemini",
                name = "Gemini (OpenAI 兼容)",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "",
                cachedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
                selectedModel = "gemini-2.5-flash"
            ),
            ApiProfile(
                id = "preset-local",
                name = "本地 ModelHub / Ollama",
                baseUrl = "http://192.168.1.100:8080/v1",
                apiKey = "sk-local",
                cachedModels = emptyList(),
                selectedModel = ""
            )
        )
    }
}
