package com.neon.geminilike.data

import com.neon.geminilike.model.ApiProfile
import com.neon.geminilike.model.AppSettings
import com.neon.geminilike.model.ChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class ToolCallData(
    val id: String,
    val name: String,
    val arguments: String
)

sealed class StreamEvent {
    data class Delta(val content: String = "", val reasoning: String = "") : StreamEvent()
    data class ToolCalls(val calls: List<ToolCallData>) : StreamEvent()
    data class Error(val message: String) : StreamEvent()
    data object Done : StreamEvent()
}

private class Ipv6PreferredDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        // Sort IPv6 addresses first; OkHttp automatically falls back to IPv4 if IPv6 fails
        return addresses.sortedBy { if (it is Inet6Address) 0 else 1 }
    }
}

private fun JSONObject.optCleanString(key: String): String {
    return if (isNull(key)) "" else optString(key, "")
}

class OpenAiClient {
    private val httpClient = OkHttpClient.Builder()
        .dns(Ipv6PreferredDns())
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS) // 5 minutes for local model cold loading & long prefill
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private var activeCall: Call? = null

    fun cancelActiveStream() {
        activeCall?.cancel()
        activeCall = null
    }

    private fun normalizeBaseUrl(raw: String): String {
        return raw.trim().trimEnd('/')
    }

    suspend fun fetchModels(profile: ApiProfile): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val base = normalizeBaseUrl(profile.baseUrl)
            val url = if (base.endsWith("/models")) base else "$base/models"
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
            if (profile.apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${profile.apiKey.trim()}")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: ${extractErrorMessage(body)}")
                    )
                }
                val json = JSONObject(body)
                val dataArr = json.optJSONArray("data") ?: JSONArray()
                val models = mutableListOf<String>()
                for (i in 0 until dataArr.length()) {
                    val item = dataArr.optJSONObject(i)
                    val id = item?.optCleanString("id").orEmpty()
                    if (id.isNotBlank()) models.add(id)
                }
                Result.success(models.distinct().sorted())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchDeepSeek(query: String, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val trimmedQuery = query.trim().take(128)
            if (trimmedQuery.isEmpty()) return@withContext Result.success("Empty query")
            val payload = JSONObject().apply {
                put("query", trimmedQuery)
                put("max_results", 5)
            }
            val req = Request.Builder()
                .url("https://api.deepseek.com/v1/tools/search")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Search HTTP ${resp.code}: ${extractErrorMessage(body)}")
                    )
                }
                val json = JSONObject(body)
                val resultsArr = json.optJSONArray("results")
                    ?: json.optJSONArray("data")
                    ?: JSONArray()
                if (resultsArr.length() == 0) {
                    return@withContext Result.success("未检索到相关网页结果。")
                }
                val sb = StringBuilder()
                val limit = minOf(resultsArr.length(), 5)
                for (i in 0 until limit) {
                    val item = resultsArr.optJSONObject(i) ?: continue
                    val title = item.optCleanString("title")
                    val url = item.optCleanString("url").ifBlank { item.optCleanString("link") }
                    val snippet = item.optCleanString("snippet")
                        .ifBlank { item.optCleanString("content") }
                        .ifBlank { item.optCleanString("summary") }
                        .take(400)
                    sb.append("[${i + 1}] $title\n")
                    if (url.isNotBlank()) sb.append("URL: $url\n")
                    if (snippet.isNotBlank()) sb.append("$snippet\n")
                    sb.append("\n")
                }
                Result.success(sb.toString().trim())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchUrl(rawUrl: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val targetUrl = rawUrl.trim()
            if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://")) {
                return@withContext Result.failure(IllegalArgumentException("仅支持 http/https 链接"))
            }
            val req = Request.Builder()
                .url(targetUrl)
                .get()
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) NeonChat/1.2.4")
                .header("Accept", "application/json, text/plain, text/html;q=0.9, */*;q=0.8")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Fetch HTTP ${resp.code}: ${body.take(200)}")
                    )
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val cleaned = if (contentType.contains("json") || body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) {
                    body.take(8000)
                } else {
                    body
                        .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
                        .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .take(8000)
                }
                Result.success(cleaned.ifBlank { "页面返回内容为空。" })
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildStandardToolsJson(): JSONArray {
        val webSearchTool = JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", "web_search")
                put("description", "Search the web for real-time information, news, documentation, or websites.")
                put("parameters", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "string")
                            put("description", "Concise search keywords (under 100 chars).")
                        })
                    })
                    put("required", JSONArray().put("query"))
                })
            })
        }
        val fetchUrlTool = JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", "fetch_url")
                put("description", "Fetch live text or JSON content directly from a specific http/https URL or API endpoint (e.g., https://hf-mirror.com/api/models?sort=createdAt&direction=-1&limit=10).")
                put("parameters", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("url", JSONObject().apply {
                            put("type", "string")
                            put("description", "The full http or https URL to fetch.")
                        })
                    })
                    put("required", JSONArray().put("url"))
                })
            })
        }
        return JSONArray().apply {
            put(webSearchTool)
            put(fetchUrlTool)
        }
    }

    fun streamChat(
        profile: ApiProfile,
        settings: AppSettings,
        history: List<ChatMessage>,
        extraMessages: List<JSONObject> = emptyList()
    ): Flow<StreamEvent> = callbackFlow {
        val base = normalizeBaseUrl(profile.baseUrl)
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val messagesJson = JSONArray()
        if (settings.systemPrompt.isNotBlank()) {
            messagesJson.put(JSONObject().apply {
                put("role", "system")
                put("content", settings.systemPrompt)
            })
        }

        history.filter { !it.isError }.forEach { msg ->
            messagesJson.put(JSONObject().apply {
                put("role", msg.role)
                if (msg.role == "user" && !msg.imageBase64.isNullOrBlank()) {
                    val contentArr = JSONArray().apply {
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", msg.content)
                            })
                        }
                        put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().apply {
                                put("url", "data:image/jpeg;base64,${msg.imageBase64}")
                            })
                        })
                    }
                    put("content", contentArr)
                } else {
                    put("content", msg.content)
                }
            })
        }

        extraMessages.forEach { messagesJson.put(it) }

        val payload = JSONObject().apply {
            put("model", profile.selectedModel)
            put("messages", messagesJson)
            put("stream", true)
            put("temperature", settings.temperature.toDouble())
            if (settings.sendMaxTokens && settings.maxTokens > 0) {
                put("max_tokens", settings.maxTokens)
            }
            if (settings.enableWebSearch) {
                if (profile.isDeepSeekOfficial) {
                    val toolsArr = JSONArray().apply {
                        put(JSONObject().apply { put("type", "deepseek_web_search") })
                        put(JSONObject().apply { put("type", "deepseek_read_url") })
                    }
                    put("tools", toolsArr)
                } else {
                    put("tools", buildStandardToolsJson())
                    put("tool_choice", "auto")
                }
            }
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "text/event-stream")
        if (profile.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${profile.apiKey.trim()}")
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeCall = call

        val worker = Thread {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string().orEmpty()
                        trySend(StreamEvent.Error("HTTP ${resp.code}: ${extractErrorMessage(errBody)}"))
                        close()
                        return@Thread
                    }
                    val stream = resp.body?.byteStream()
                    if (stream == null) {
                        trySend(StreamEvent.Error("响应体为空"))
                        close()
                        return@Thread
                    }

                    val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                    var inThinkTag = false
                    // Accumulate streamed tool_calls by index
                    val tcIds = linkedMapOf<Int, String>()
                    val tcNames = linkedMapOf<Int, StringBuilder>()
                    val tcArgs = linkedMapOf<Int, StringBuilder>()

                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        if (data == "[DONE]") break

                        try {
                            val chunk = JSONObject(data)
                            val choices = chunk.optJSONArray("choices") ?: continue
                            if (choices.length() == 0) continue
                            val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue

                            // Parse streamed function tool_calls
                            val toolCallsArr = delta.optJSONArray("tool_calls")
                            if (toolCallsArr != null) {
                                for (i in 0 until toolCallsArr.length()) {
                                    val tc = toolCallsArr.optJSONObject(i) ?: continue
                                    val idx = tc.optInt("index", i)
                                    val id = tc.optCleanString("id")
                                    if (id.isNotBlank()) tcIds[idx] = id
                                    val fn = tc.optJSONObject("function")
                                    if (fn != null) {
                                        val name = fn.optCleanString("name")
                                        val args = fn.optCleanString("arguments")
                                        if (name.isNotEmpty()) {
                                            tcNames.getOrPut(idx) { StringBuilder() }.append(name)
                                        }
                                        if (args.isNotEmpty()) {
                                            tcArgs.getOrPut(idx) { StringBuilder() }.append(args)
                                        }
                                    }
                                }
                            }

                            var reasoningDelta = delta.optCleanString("reasoning_content")
                            if (reasoningDelta.isEmpty()) {
                                reasoningDelta = delta.optCleanString("reasoning")
                            }
                            var contentDelta = delta.optCleanString("content")

                            // Handle inline <think>...</think> tags emitted by local/reasoning models
                            if (contentDelta.contains("<think>")) {
                                inThinkTag = true
                                contentDelta = contentDelta.replace("<think>", "")
                            }
                            if (inThinkTag) {
                                if (contentDelta.contains("</think>")) {
                                    val parts = contentDelta.split("</think>", limit = 2)
                                    reasoningDelta += parts[0]
                                    contentDelta = parts.getOrElse(1) { "" }
                                    inThinkTag = false
                                } else {
                                    reasoningDelta += contentDelta
                                    contentDelta = ""
                                }
                            }

                            if (contentDelta.isNotEmpty() || reasoningDelta.isNotEmpty()) {
                                trySend(StreamEvent.Delta(content = contentDelta, reasoning = reasoningDelta))
                            }
                        } catch (_: Exception) {
                            // Ignore keep-alive or partial malformed JSON lines
                        }
                    }

                    if (tcNames.isNotEmpty()) {
                        val calls = tcNames.keys.sorted().map { idx ->
                            ToolCallData(
                                id = tcIds[idx]?.takeIf { it.isNotBlank() } ?: "call_$idx",
                                name = tcNames[idx].toString().trim(),
                                arguments = tcArgs[idx]?.toString().orEmpty()
                            )
                        }
                        trySend(StreamEvent.ToolCalls(calls))
                    } else {
                        trySend(StreamEvent.Done)
                    }
                    close()
                }
            } catch (e: Exception) {
                if (!call.isCanceled()) {
                    trySend(StreamEvent.Error(e.message ?: "网络请求异常"))
                } else {
                    trySend(StreamEvent.Done)
                }
                close()
            } finally {
                if (activeCall === call) activeCall = null
            }
        }
        worker.start()

        awaitClose {
            call.cancel()
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optCleanString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optCleanString("message").takeIf { it.isNotBlank() }
                ?: body.take(200)
        } catch (_: Exception) {
            body.take(200).ifBlank { "未知错误" }
        }
    }
}
