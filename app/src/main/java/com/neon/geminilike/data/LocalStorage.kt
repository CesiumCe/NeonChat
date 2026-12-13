package com.neon.geminilike.data

import android.content.Context
import com.neon.geminilike.model.ApiProfile
import com.neon.geminilike.model.AppSettings
import com.neon.geminilike.model.ChatMessage
import com.neon.geminilike.model.ChatSession
import com.neon.geminilike.model.MessageSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LocalStorage(context: Context) {
    private val settingsFile = File(context.filesDir, "settings_v1.json")
    private val sessionsFile = File(context.filesDir, "sessions_v1.json")

    fun loadSettings(): AppSettings {
        if (!settingsFile.exists()) return AppSettings()
        return try {
            val obj = JSONObject(settingsFile.readText())
            val profilesArr = obj.optJSONArray("profiles") ?: JSONArray()
            val profiles = mutableListOf<ApiProfile>()
            for (i in 0 until profilesArr.length()) {
                val p = profilesArr.getJSONObject(i)
                val modelsArr = p.optJSONArray("cachedModels") ?: JSONArray()
                val models = mutableListOf<String>()
                for (j in 0 until modelsArr.length()) {
                    models.add(modelsArr.getString(j))
                }
                profiles.add(
                    ApiProfile(
                        id = p.optString("id"),
                        name = p.optString("name"),
                        baseUrl = p.optString("baseUrl"),
                        apiKey = p.optString("apiKey"),
                        cachedModels = models,
                        selectedModel = p.optString("selectedModel")
                    )
                )
            }
            AppSettings(
                profiles = profiles.ifEmpty { AppSettings.defaultProfiles() },
                activeProfileId = obj.optString("activeProfileId", "preset-deepseek"),
                systemPrompt = obj.optString("systemPrompt", "你是一个专业、友好、简洁的 AI 助手。"),
                temperature = obj.optDouble("temperature", 0.7).toFloat(),
                maxTokens = obj.optInt("maxTokens", 8192),
                sendMaxTokens = obj.optBoolean("sendMaxTokens", false),
                darkTheme = obj.optBoolean("darkTheme", true),
                enableWebSearch = obj.optBoolean("enableWebSearch", false),
                deepseekSearchApiKey = obj.optString("deepseekSearchApiKey", "")
            )
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        val obj = JSONObject().apply {
            put("activeProfileId", settings.activeProfileId)
            put("systemPrompt", settings.systemPrompt)
            put("temperature", settings.temperature.toDouble())
            put("maxTokens", settings.maxTokens)
            put("sendMaxTokens", settings.sendMaxTokens)
            put("darkTheme", settings.darkTheme)
            put("enableWebSearch", settings.enableWebSearch)
            put("deepseekSearchApiKey", settings.deepseekSearchApiKey)
            val arr = JSONArray()
            settings.profiles.forEach { p ->
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("baseUrl", p.baseUrl)
                    put("apiKey", p.apiKey)
                    put("selectedModel", p.selectedModel)
                    put("cachedModels", JSONArray(p.cachedModels))
                })
            }
            put("profiles", arr)
        }
        settingsFile.writeText(obj.toString(2))
    }

    fun loadSessions(): List<ChatSession> {
        if (!sessionsFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(sessionsFile.readText())
            val list = mutableListOf<ChatSession>()
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                val msgArr = s.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<ChatMessage>()
                for (j in 0 until msgArr.length()) {
                    val m = msgArr.getJSONObject(j)
                    val segArr = m.optJSONArray("segments")
                    val segs = mutableListOf<MessageSegment>()
                    if (segArr != null) {
                        for (k in 0 until segArr.length()) {
                            val so = segArr.optJSONObject(k) ?: continue
                            segs.add(MessageSegment(so.optString("type", "text"), so.optString("text", "")))
                        }
                    }
                    msgs.add(
                        ChatMessage(
                            id = m.optString("id"),
                            role = m.optString("role"),
                            content = m.optString("content"),
                            reasoning = m.optString("reasoning"),
                            segments = segs,
                            imageBase64 = if (m.isNull("imageBase64")) null else m.optString("imageBase64"),
                            timestamp = m.optLong("timestamp"),
                            isError = m.optBoolean("isError", false)
                        )
                    )
                }
                list.add(
                    ChatSession(
                        id = s.optString("id"),
                        title = s.optString("title", "新对话"),
                        messages = msgs,
                        updatedAt = s.optLong("updatedAt")
                    )
                )
            }
            list.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSessions(sessions: List<ChatSession>) {
        val arr = JSONArray()
        sessions.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("title", s.title)
                put("updatedAt", s.updatedAt)
                val msgArr = JSONArray()
                s.messages.forEach { m ->
                    msgArr.put(JSONObject().apply {
                        put("id", m.id)
                        put("role", m.role)
                        put("content", m.content)
                        put("reasoning", m.reasoning)
                        val segArr = JSONArray()
                        m.segments.forEach { seg ->
                            segArr.put(JSONObject().apply {
                                put("type", seg.type)
                                put("text", seg.text)
                            })
                        }
                        put("segments", segArr)
                        put("imageBase64", m.imageBase64 ?: JSONObject.NULL)
                        put("timestamp", m.timestamp)
                        put("isError", m.isError)
                    })
                }
                put("messages", msgArr)
            })
        }
        sessionsFile.writeText(arr.toString())
    }
}
