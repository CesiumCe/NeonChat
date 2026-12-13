package com.neon.geminilike.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.neon.geminilike.model.ApiProfile
import com.neon.geminilike.model.AppSettings
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerBottomSheet(
    profile: ApiProfile,
    isFetching: Boolean,
    onDismiss: () -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var customModelInput by remember { mutableStateOf("") }

    val filtered = remember(profile.cachedModels, search) {
        if (search.isBlank()) profile.cachedModels
        else profile.cachedModels.filter { it.contains(search, ignoreCase = true) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "选择模型",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "当前接口：${profile.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = onRefreshModels,
                    enabled = !isFetching
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("拉取中...")
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("自动读模型")
                    }
                }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("搜索模型名...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (filtered.isEmpty()) {
                Text(
                    text = "暂无缓存模型，请点击右上角「自动读模型」或在下方手动输入模型 ID。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    items(filtered) { modelId ->
                        val selected = modelId == profile.selectedModel
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = modelId,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            trailingContent = {
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = "已选中",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            modifier = Modifier.clickable {
                                onSelectModel(modelId)
                                onDismiss()
                            }
                        )
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = customModelInput,
                    onValueChange = { customModelInput = it },
                    placeholder = { Text("手动填入模型 ID (如 qwen-27b)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (customModelInput.isNotBlank()) {
                            onSelectModel(customModelInput.trim())
                            onDismiss()
                        }
                    }
                ) {
                    Text("使用")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    isFetchingModels: Boolean,
    onClose: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onSaveProfile: (ApiProfile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onFetchModels: () -> Unit,
    onSaveGenSettings: (String, Float, Int, Boolean, Boolean) -> Unit
) {
    val active = settings.activeProfile
    var name by remember(active.id) { mutableStateOf(active.name) }
    var baseUrl by remember(active.id) { mutableStateOf(active.baseUrl) }
    var apiKey by remember(active.id) { mutableStateOf(active.apiKey) }
    var showKey by remember { mutableStateOf(false) }

    var systemPrompt by remember { mutableStateOf(settings.systemPrompt) }
    var temperature by remember { mutableStateOf(settings.temperature) }
    var maxTokensText by remember { mutableStateOf(settings.maxTokens.toString()) }
    var sendMaxTokens by remember { mutableStateOf(settings.sendMaxTokens) }
    var darkTheme by remember { mutableStateOf(settings.darkTheme) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("API 与模型设置") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            onSaveProfile(
                                active.copy(
                                    name = name.trim().ifBlank { "自定义接口" },
                                    baseUrl = baseUrl.trim(),
                                    apiKey = apiKey.trim()
                                )
                            )
                            onSaveGenSettings(
                                systemPrompt,
                                temperature,
                                maxTokensText.toIntOrNull() ?: 8192,
                                sendMaxTokens,
                                darkTheme
                            )
                            onClose()
                        }
                    ) {
                        Text("保存", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Provider Switcher
            Text("接口配置档案", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                var expanded by remember { mutableStateOf(false) }
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { expanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(active.name, modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        settings.profiles.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(p.name) },
                                onClick = {
                                    expanded = false
                                    onSwitchProfile(p.id)
                                }
                            )
                        }
                    }
                }
                FilledTonalIconButton(
                    onClick = {
                        val fresh = ApiProfile(
                            id = UUID.randomUUID().toString(),
                            name = "新接口 ${settings.profiles.size + 1}",
                            baseUrl = "https://api.openai.com/v1",
                            apiKey = ""
                        )
                        onSaveProfile(fresh)
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "新增接口")
                }
                if (settings.profiles.size > 1) {
                    IconButton(onClick = { onDeleteProfile(active.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除接口")
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("配置名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("API Base URL (OpenAI 兼容，含 /v1)") },
                placeholder = { Text("https://maas.whu.edu.cn/v1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API Key") },
                placeholder = { Text("sk-...") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "显示密钥"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = {
                    onSaveProfile(
                        active.copy(
                            name = name.trim().ifBlank { "自定义接口" },
                            baseUrl = baseUrl.trim(),
                            apiKey = apiKey.trim()
                        )
                    )
                    onFetchModels()
                },
                enabled = !isFetchingModels,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isFetchingModels) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在从 /models 读取模型列表...")
                } else {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("保存并测试拉取 /v1/models (${active.cachedModels.size} 个已缓存)")
                }
            }

            HorizontalDivider()
            Text("对话与参数", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = systemPrompt,
                onValueChange = { systemPrompt = it },
                label = { Text("System Prompt (系统人设)") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )

            Column {
                Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = temperature,
                    onValueChange = { temperature = it },
                    valueRange = 0f..2f
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("显式发送 max_tokens", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "部分模型限制上下文窗口，关闭后由服务端自动决定",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = sendMaxTokens, onCheckedChange = { sendMaxTokens = it })
            }

            if (sendMaxTokens) {
                OutlinedTextField(
                    value = maxTokensText,
                    onValueChange = { maxTokensText = it.filter(Char::isDigit) },
                    label = { Text("Max Tokens") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("深色模式 (Gemini Dark)", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = darkTheme, onCheckedChange = { darkTheme = it })
            }
        }
    }
}
