package com.neon.geminilike.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.neon.geminilike.data.LocalStorage
import com.neon.geminilike.data.OpenAiClient
import com.neon.geminilike.data.StreamEvent
import com.neon.geminilike.data.ToolCallData
import com.neon.geminilike.model.ApiProfile
import com.neon.geminilike.model.AppSettings
import com.neon.geminilike.model.ChatMessage
import com.neon.geminilike.model.ChatSession
import com.neon.geminilike.model.MessageSegment
import com.neon.geminilike.service.StreamingForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ChatUiState(
    val settings: AppSettings = AppSettings(),
    val sessions: List<ChatSession> = emptyList(),
    val currentSessionId: String = "",
    val isStreaming: Boolean = false,
    val isFetchingModels: Boolean = false,
    val statusBanner: String? = null,
    val pendingImageBase64: String? = null,
    val showSearchKeyDialog: Boolean = false,
    val expandedReasoningIds: Set<String> = emptySet()
) {
    val currentSession: ChatSession?
        get() = sessions.firstOrNull { it.id == currentSessionId }
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = LocalStorage(application)
    private val client = OpenAiClient()

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        val loadedSettings = storage.loadSettings()
        val loadedSessions = storage.loadSessions()
        val initialSessions = loadedSessions.ifEmpty { listOf(ChatSession()) }
        _uiState.value = ChatUiState(
            settings = loadedSettings,
            sessions = initialSessions,
            currentSessionId = initialSessions.first().id
        )
    }

    fun toggleWebSearch() {
        val currentSettings = _uiState.value.settings
        val willEnable = !currentSettings.enableWebSearch
        if (willEnable && !currentSettings.activeProfile.isDeepSeekOfficial && currentSettings.resolveDeepSeekSearchKey().isBlank()) {
            _uiState.update { it.copy(showSearchKeyDialog = true) }
            return
        }
        updateSettings { it.copy(enableWebSearch = willEnable) }
        val modeLabel = if (currentSettings.activeProfile.isDeepSeekOfficial) {
            "DeepSeek 服务端免费联网"
        } else {
            "DeepSeek Search API 通用联网"
        }
        _uiState.update {
            it.copy(statusBanner = if (willEnable) "已开启联网搜索（$modeLabel）" else "已关闭联网搜索")
        }
    }

    fun dismissSearchKeyDialog() {
        _uiState.update { it.copy(showSearchKeyDialog = false) }
    }

    fun saveDeepSeekSearchKey(rawKey: String) {
        val key = rawKey.trim()
        if (key.isBlank()) {
            _uiState.update { it.copy(statusBanner = "API Key 不能为空") }
            return
        }
        updateSettings { s ->
            val updatedProfiles = s.profiles.map { p ->
                if (p.id == "preset-deepseek" && p.apiKey.isBlank()) p.copy(apiKey = key) else p
            }
            s.copy(
                profiles = updatedProfiles,
                deepseekSearchApiKey = key,
                enableWebSearch = true
            )
        }
        _uiState.update {
            it.copy(
                showSearchKeyDialog = false,
                statusBanner = "已保存 DeepSeek Search Key 并开启全模型联网搜索"
            )
        }
    }

    fun toggleReasoningExpanded(messageId: String) {
        _uiState.update { state ->
            val next = if (messageId in state.expandedReasoningIds) {
                state.expandedReasoningIds - messageId
            } else {
                state.expandedReasoningIds + messageId
            }
            state.copy(expandedReasoningIds = next)
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun createNewSession() {
        stopStreaming()
        val newSession = ChatSession()
        _uiState.update { state ->
            val updated = listOf(newSession) + state.sessions
            storage.saveSessions(updated)
            state.copy(
                sessions = updated,
                currentSessionId = newSession.id,
                pendingImageBase64 = null
            )
        }
    }

    fun selectSession(sessionId: String) {
        stopStreaming()
        _uiState.update { it.copy(currentSessionId = sessionId, pendingImageBase64 = null) }
    }

    fun deleteSession(sessionId: String) {
        _uiState.update { state ->
            val remaining = state.sessions.filterNot { it.id == sessionId }
            val nextList = remaining.ifEmpty { listOf(ChatSession()) }
            val nextId = if (state.currentSessionId == sessionId) nextList.first().id else state.currentSessionId
            storage.saveSessions(nextList)
            state.copy(sessions = nextList, currentSessionId = nextId)
        }
    }

    fun attachImage(uri: Uri) {
        viewModelScope.launch {
            val encoded = withContext(Dispatchers.IO) {
                try {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                    val bitmap = BitmapFactory.decodeStream(stream)
                    stream?.close()
                    if (bitmap == null) return@withContext null
                    val maxDim = 1280
                    val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
                        val ratio = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
                        Bitmap.createScaledBitmap(
                            bitmap,
                            (bitmap.width * ratio).toInt(),
                            (bitmap.height * ratio).toInt(),
                            true
                        )
                    } else bitmap
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                    Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                } catch (_: Exception) {
                    null
                }
            }
            if (encoded != null) {
                _uiState.update { it.copy(pendingImageBase64 = encoded) }
            } else {
                _uiState.update { it.copy(statusBanner = "读取图片失败") }
            }
        }
    }

    fun clearAttachedImage() {
        _uiState.update { it.copy(pendingImageBase64 = null) }
    }

    fun fetchModelsForActiveProfile() {
        val profile = _uiState.value.settings.activeProfile
        if (profile.baseUrl.isBlank()) {
            _uiState.update { it.copy(statusBanner = "请先填写 API Base URL") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingModels = true, statusBanner = null) }
            val result = client.fetchModels(profile)
            result.onSuccess { models ->
                if (models.isEmpty()) {
                    _uiState.update {
                        it.copy(isFetchingModels = false, statusBanner = "接口返回了空的模型列表")
                    }
                } else {
                    val chosen = if (profile.selectedModel in models) profile.selectedModel else models.first()
                    updateProfile(profile.copy(cachedModels = models, selectedModel = chosen))
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            statusBanner = "成功读取 ${models.size} 个模型"
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isFetchingModels = false,
                        statusBanner = "拉取模型失败：${err.message}"
                    )
                }
            }
        }
    }

    fun selectModel(modelId: String) {
        val profile = _uiState.value.settings.activeProfile
        val updatedModels = if (modelId in profile.cachedModels) profile.cachedModels else listOf(modelId) + profile.cachedModels
        updateProfile(profile.copy(selectedModel = modelId, cachedModels = updatedModels))
    }

    fun switchProfile(profileId: String) {
        updateSettings { it.copy(activeProfileId = profileId) }
        val newActive = _uiState.value.settings.activeProfile
        if (newActive.cachedModels.isEmpty() && newActive.apiKey.isNotBlank()) {
            fetchModelsForActiveProfile()
        }
    }

    fun saveOrAddProfile(profile: ApiProfile, selectAfterSave: Boolean = true) {
        updateSettings { s ->
            val exists = s.profiles.any { it.id == profile.id }
            val nextList = if (exists) {
                s.profiles.map { if (it.id == profile.id) profile else it }
            } else {
                s.profiles + profile
            }
            s.copy(
                profiles = nextList,
                activeProfileId = if (selectAfterSave) profile.id else s.activeProfileId
            )
        }
    }

    fun deleteProfile(profileId: String) {
        updateSettings { s ->
            if (s.profiles.size <= 1) return@updateSettings s
            val nextList = s.profiles.filterNot { it.id == profileId }
            val nextActive = if (s.activeProfileId == profileId) nextList.first().id else s.activeProfileId
            s.copy(profiles = nextList, activeProfileId = nextActive)
        }
    }

    fun updateGenerationSettings(
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int,
        sendMaxTokens: Boolean,
        darkTheme: Boolean
    ) {
        updateSettings {
            it.copy(
                systemPrompt = systemPrompt,
                temperature = temperature,
                maxTokens = maxTokens,
                sendMaxTokens = sendMaxTokens,
                darkTheme = darkTheme
            )
        }
    }

    private fun updateProfile(profile: ApiProfile) {
        updateSettings { s ->
            s.copy(profiles = s.profiles.map { if (it.id == profile.id) profile else it })
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _uiState.update { state ->
            val next = transform(state.settings)
            storage.saveSettings(next)
            state.copy(settings = next)
        }
    }

    fun stopStreaming() {
        client.cancelActiveStream()
        StreamingForegroundService.stop(getApplication())
        _uiState.update { it.copy(isStreaming = false) }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        val image = _uiState.value.pendingImageBase64
        if (text.isEmpty() && image == null) return
        if (_uiState.value.isStreaming) return

        val settings = _uiState.value.settings
        val profile = settings.activeProfile
        if (profile.baseUrl.isBlank()) {
            _uiState.update { it.copy(statusBanner = "请先在设置中配置 API Base URL") }
            return
        }
        if (profile.selectedModel.isBlank()) {
            _uiState.update { it.copy(statusBanner = "请先拉取并选择一个模型") }
            return
        }

        val userMsg = ChatMessage(role = "user", content = text, imageBase64 = image)
        val assistantMsgId = UUID.randomUUID().toString()
        val assistantPlaceholder = ChatMessage(id = assistantMsgId, role = "assistant", content = "")

        val currentId = _uiState.value.currentSessionId
        _uiState.update { state ->
            val updatedSessions = state.sessions.map { s ->
                if (s.id == currentId) {
                    val newTitle = if (s.messages.isEmpty()) {
                        text.take(18).ifBlank { "图片对话" }
                    } else s.title
                    s.copy(
                        title = newTitle,
                        messages = s.messages + userMsg + assistantPlaceholder,
                        updatedAt = System.currentTimeMillis()
                    )
                } else s
            }.sortedByDescending { it.updatedAt }
            storage.saveSessions(updatedSessions)
            state.copy(
                sessions = updatedSessions,
                isStreaming = true,
                pendingImageBase64 = null,
                statusBanner = null
            )
        }

        val historyToSend = _uiState.value.currentSession?.messages?.dropLast(1).orEmpty()
        StreamingForegroundService.start(getApplication())

        viewModelScope.launch {
            val extraMessages = mutableListOf<JSONObject>()
            var round = 0
            val maxToolRounds = 4

            while (round <= maxToolRounds) {
                var pendingToolCalls: List<ToolCallData>? = null
                var roundContent = StringBuilder()
                var hadError = false

                client.streamChat(profile, settings, historyToSend, extraMessages).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            if (event.content.isNotEmpty()) roundContent.append(event.content)
                            updateAssistantMessage(currentId, assistantMsgId) { old ->
                                var segs = old.segments
                                if (event.reasoning.isNotEmpty()) {
                                    segs = appendSegment(segs, "reasoning", event.reasoning)
                                }
                                if (event.content.isNotEmpty()) {
                                    segs = appendSegment(segs, "text", event.content)
                                }
                                old.copy(
                                    content = old.content + event.content,
                                    reasoning = old.reasoning + event.reasoning,
                                    segments = segs
                                )
                            }
                        }
                        is StreamEvent.ToolCalls -> {
                            pendingToolCalls = event.calls
                        }
                        is StreamEvent.Error -> {
                            hadError = true
                            updateAssistantMessage(currentId, assistantMsgId) { old ->
                                old.copy(
                                    content = if (old.content.isBlank()) "请求失败：${event.message}" else "${old.content}\n\n[中断：${event.message}]",
                                    isError = old.content.isBlank()
                                )
                            }
                        }
                        StreamEvent.Done -> Unit
                    }
                }

                if (hadError || pendingToolCalls.isNullOrEmpty() || !_uiState.value.isStreaming) {
                    break
                }

                val calls = pendingToolCalls!!
                // Record assistant tool_calls message for next round
                val tcJsonArr = JSONArray()
                calls.forEach { tc ->
                    tcJsonArr.put(JSONObject().apply {
                        put("id", tc.id)
                        put("type", "function")
                        put("function", JSONObject().apply {
                            put("name", tc.name)
                            put("arguments", tc.arguments)
                        })
                    })
                }
                extraMessages.add(JSONObject().apply {
                    put("role", "assistant")
                    put("content", if (roundContent.isEmpty()) JSONObject.NULL else roundContent.toString())
                    put("tool_calls", tcJsonArr)
                })

                // Execute each tool call and append tool result
                for (tc in calls) {
                    val argsObj = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                    val toolResultText = when (tc.name) {
                        "web_search" -> {
                            val q = argsObj.optString("query", "").trim()
                            updateAssistantMessage(currentId, assistantMsgId) { old ->
                                old.copy(segments = appendSegment(old.segments, "tool", "🔍 [web_search] $q", forceNew = true))
                            }
                            val dsKey = settings.resolveDeepSeekSearchKey()
                            if (dsKey.isBlank()) {
                                "错误：未配置 DeepSeek API Key，无法执行 web_search。"
                            } else {
                                client.searchDeepSeek(q, dsKey).fold(
                                    onSuccess = { it },
                                    onFailure = { "搜索失败：${it.message}" }
                                )
                            }
                        }
                        "fetch_url" -> {
                            val targetUrl = argsObj.optString("url", "").trim()
                            updateAssistantMessage(currentId, assistantMsgId) { old ->
                                old.copy(segments = appendSegment(old.segments, "tool", "🌐 [fetch_url] $targetUrl", forceNew = true))
                            }
                            client.fetchUrl(targetUrl).fold(
                                onSuccess = { it },
                                onFailure = { "抓取失败：${it.message}" }
                            )
                        }
                        else -> "不支持的工具：${tc.name}"
                    }

                    extraMessages.add(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", tc.id)
                        put("content", toolResultText)
                    })
                }

                round++
            }

            StreamingForegroundService.stop(getApplication())
            _uiState.update { it.copy(isStreaming = false) }
            storage.saveSessions(_uiState.value.sessions)
        }
    }

    fun regenerateLastResponse() {
        val session = _uiState.value.currentSession ?: return
        if (_uiState.value.isStreaming) return
        val lastUserIdx = session.messages.indexOfLast { it.role == "user" }
        if (lastUserIdx < 0) return

        val lastUser = session.messages[lastUserIdx]
        val trimmed = session.messages.take(lastUserIdx)
        _uiState.update { state ->
            val updated = state.sessions.map { s ->
                if (s.id == session.id) s.copy(messages = trimmed) else s
            }
            state.copy(sessions = updated, pendingImageBase64 = lastUser.imageBase64)
        }
        sendMessage(lastUser.content)
    }

    private fun appendSegment(
        segments: List<MessageSegment>,
        type: String,
        delta: String,
        forceNew: Boolean = false
    ): List<MessageSegment> {
        if (delta.isEmpty()) return segments
        val last = segments.lastOrNull()
        return if (!forceNew && last != null && last.type == type) {
            segments.dropLast(1) + last.copy(text = last.text + delta)
        } else {
            segments + MessageSegment(type = type, text = delta)
        }
    }

    private fun updateAssistantMessage(
        sessionId: String,
        messageId: String,
        transform: (ChatMessage) -> ChatMessage
    ) {
        _uiState.update { state ->
            val updated = state.sessions.map { s ->
                if (s.id == sessionId) {
                    s.copy(
                        messages = s.messages.map { m ->
                            if (m.id == messageId) transform(m) else m
                        },
                        updatedAt = System.currentTimeMillis()
                    )
                } else s
            }
            state.copy(sessions = updated)
        }
    }
}
