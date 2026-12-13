package com.neon.geminilike.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neon.geminilike.model.ChatMessage
import com.neon.geminilike.ui.components.MarkdownText
import com.neon.geminilike.ui.theme.GeminiBlue
import com.neon.geminilike.ui.theme.GeminiPink
import com.neon.geminilike.ui.theme.GeminiViolet
import com.neon.geminilike.viewmodel.ChatUiState
import com.neon.geminilike.viewmodel.ChatViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRootScreen(viewModel: ChatViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }

    if (showSettings) {
        SettingsScreen(
            settings = uiState.settings,
            isFetchingModels = uiState.isFetchingModels,
            onClose = { showSettings = false },
            onSwitchProfile = viewModel::switchProfile,
            onSaveProfile = { viewModel.saveOrAddProfile(it, selectAfterSave = true) },
            onDeleteProfile = viewModel::deleteProfile,
            onFetchModels = viewModel::fetchModelsForActiveProfile,
            onSaveGenSettings = viewModel::updateGenerationSettings
        )
        return
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusBanner) {
        uiState.statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.createNewSession()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("发起新对话")
                    }

                    Text(
                        text = "最近对话",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                    )

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(uiState.sessions, key = { it.id }) { session ->
                            val active = session.id == uiState.currentSessionId
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        text = session.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                selected = active,
                                onClick = {
                                    viewModel.selectSession(session.id)
                                    scope.launch { drawerState.close() }
                                },
                                icon = { Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null) },
                                badge = {
                                    if (uiState.sessions.size > 1) {
                                        IconButton(
                                            onClick = { viewModel.deleteSession(session.id) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = "删除",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }

                    HorizontalDivider()
                    NavigationDrawerItem(
                        label = { Text("API 接口与密钥设置") },
                        selected = false,
                        icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                        onClick = {
                            scope.launch { drawerState.close() }
                            showSettings = true
                        }
                    )
                }
            }
        }
    ) {
        ChatScaffold(
            uiState = uiState,
            snackbarHostState = snackbarHostState,
            onOpenDrawer = { scope.launch { drawerState.open() } },
            onOpenModelPicker = { showModelSheet = true },
            onOpenSettings = { showSettings = true },
            onSend = viewModel::sendMessage,
            onStop = viewModel::stopStreaming,
            onRegenerate = viewModel::regenerateLastResponse,
            onAttachImage = viewModel::attachImage,
            onClearImage = viewModel::clearAttachedImage,
            onToggleWebSearch = viewModel::toggleWebSearch,
            onToggleReasoning = viewModel::toggleReasoningExpanded
        )
    }

    if (showModelSheet) {
        ModelPickerBottomSheet(
            profile = uiState.settings.activeProfile,
            isFetching = uiState.isFetchingModels,
            onDismiss = { showModelSheet = false },
            onRefreshModels = viewModel::fetchModelsForActiveProfile,
            onSelectModel = viewModel::selectModel
        )
    }

    if (uiState.showSearchKeyDialog) {
        var keyInput by remember { mutableStateOf(uiState.settings.resolveDeepSeekSearchKey()) }
        AlertDialog(
            onDismissRequest = viewModel::dismissSearchKeyDialog,
            title = { Text("配置 DeepSeek 联网搜索 Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "当前使用的是非 DeepSeek 官方模型。填入 DeepSeek API Key 后，App 将自动调用 DeepSeek Search API 为所有模型提供联网搜索（约 5 元/千次）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("DeepSeek API Key") },
                        placeholder = { Text("sk-...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.saveDeepSeekSearchKey(keyInput) }) {
                    Text("保存并开启")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSearchKeyDialog) {
                    Text("取消")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScaffold(
    uiState: ChatUiState,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onOpenSettings: () -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onRegenerate: () -> Unit,
    onAttachImage: (android.net.Uri) -> Unit,
    onClearImage: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onToggleReasoning: (String) -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    val messages = uiState.currentSession?.messages.orEmpty()
    val listState = rememberLazyListState()
    val activeProfile = uiState.settings.activeProfile

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }

    val scope = rememberCoroutineScope()
    var autoScrollEnabled by remember { mutableStateOf(true) }

    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) return@derivedStateOf true
            val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            lastVisible.index >= info.totalItemsCount - 2 &&
                (lastVisible.offset + lastVisible.size) <= info.viewportEndOffset + 220
        }
    }

    // Track user manual scroll: unlock when user scrolls up, re-lock when user scrolls near bottom
    LaunchedEffect(listState.isScrollInProgress, isNearBottom) {
        if (listState.isScrollInProgress) {
            autoScrollEnabled = isNearBottom
        }
    }

    // Always snap to bottom when a new message is added
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            autoScrollEnabled = true
            val targetIdx = listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1
            listState.scrollToItem(targetIdx)
        }
    }

    // During streaming, throttle auto-scroll to prevent LazyColumn re-measure jitter
    val lastContentLen = messages.lastOrNull()?.content?.length ?: 0
    LaunchedEffect(lastContentLen) {
        if (messages.isNotEmpty() && autoScrollEnabled && !listState.isScrollInProgress && lastContentLen > 0) {
            delay(100)
            if (autoScrollEnabled && !listState.isScrollInProgress) {
                val targetIdx = listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1
                listState.scrollToItem(targetIdx)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Rounded.Menu, contentDescription = "菜单")
                    }
                },
                title = {
                    Surface(
                        onClick = onOpenModelPicker,
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = GeminiBlue,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = activeProfile.selectedModel.ifBlank { "选择模型" },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 180.dp)
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "设置")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (messages.isEmpty()) {
                GeminiWelcomeView(
                    providerName = activeProfile.name,
                    hasApiKey = activeProfile.apiKey.isNotBlank(),
                    onOpenSettings = onOpenSettings,
                    onQuickPrompt = { prompt -> onSend(prompt) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            MessageItem(
                                message = msg,
                                isLast = msg.id == messages.lastOrNull()?.id,
                                isStreaming = uiState.isStreaming,
                                expandedReasoningIds = uiState.expandedReasoningIds,
                                onToggleReasoning = onToggleReasoning,
                                onRegenerate = onRegenerate
                            )
                        }
                        item(key = "bottom_anchor") {
                            Spacer(modifier = Modifier.height(1.dp))
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isNearBottom,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(14.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                autoScrollEnabled = true
                                scope.launch {
                                    val targetIdx = listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1
                                    listState.animateScrollToItem(targetIdx)
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.primary
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "回到底部")
                        }
                    }
                }
            }

            // Attached image preview
            uiState.pendingImageBase64?.let { b64 ->
                val bmp = remember(b64) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
                if (bmp != null) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .size(72.dp)
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "已选图片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                        )
                        IconButton(
                            onClick = onClearImage,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(22.dp)
                                .background(MaterialTheme.colorScheme.surface, CircleShape)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "移除图片", modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }

            // Gemini-style floating pill composer
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    IconButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    ) {
                        Icon(
                            Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "添加图片",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(onClick = onToggleWebSearch) {
                        Icon(
                            Icons.Rounded.Public,
                            contentDescription = "联网搜索",
                            tint = if (uiState.settings.enableWebSearch) GeminiBlue else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("问问 AI...") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
                        ),
                        maxLines = 5,
                        modifier = Modifier.weight(1f)
                    )

                    if (uiState.isStreaming) {
                        FilledIconButton(
                            onClick = onStop,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "停止生成")
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val text = inputText
                                inputText = ""
                                onSend(text)
                            },
                            enabled = inputText.isNotBlank() || uiState.pendingImageBase64 != null
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "发送")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GeminiWelcomeView(
    providerName: String,
    hasApiKey: Boolean,
    onOpenSettings: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val gradientBrush = Brush.linearGradient(listOf(GeminiBlue, GeminiViolet, GeminiPink))
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = "你好，今天想聊点什么？",
            style = TextStyle(
                brush = gradientBrush,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold
            )
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "当前接口：$providerName",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (!hasApiKey) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("先去填入 API Key 并拉取模型")
            }
        }

        Spacer(Modifier.height(24.dp))
        val chips = listOf(
            "帮我写一段 Python 异步并发脚本",
            "把这段英文论文润色得更地道",
            "总结一下今天的工作待办清单"
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chips.forEach { suggestion ->
                SuggestionChip(
                    onClick = { onQuickPrompt(suggestion) },
                    label = { Text(suggestion) },
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageItem(
    message: ChatMessage,
    isLast: Boolean,
    isStreaming: Boolean,
    expandedReasoningIds: Set<String>,
    onToggleReasoning: (String) -> Unit,
    onRegenerate: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    if (message.role == "user") {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.widthIn(max = 310.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    message.imageBase64?.let { b64 ->
                        val bmp = remember(b64) {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }
                    if (message.content.isNotBlank()) {
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = GeminiBlue,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Assistant",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val displaySegments = remember(message.segments, message.reasoning, message.content) {
                if (message.segments.isNotEmpty()) {
                    message.segments
                } else {
                    buildList {
                        if (message.reasoning.isNotBlank()) add(com.neon.geminilike.model.MessageSegment("reasoning", message.reasoning))
                        if (message.content.isNotBlank()) add(com.neon.geminilike.model.MessageSegment("text", message.content))
                    }
                }
            }

            if (displaySegments.isEmpty() && isLast && isStreaming) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .width(120.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            } else if (displaySegments.isEmpty() && !isStreaming) {
                Text(
                    text = "（暂无输出）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                displaySegments.forEachIndexed { segIdx, seg ->
                    val isLastSeg = segIdx == displaySegments.lastIndex
                    when (seg.type) {
                        "reasoning" -> {
                            val segKey = "${message.id}_r_$segIdx"
                            val isExpanded = segKey in expandedReasoningIds
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onToggleReasoning(segKey) }
                                    ) {
                                        Text(
                                            text = if (isLast && isStreaming && isLastSeg) "正在深度思考..." else "思考过程",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (isExpanded) {
                                        val reasoningScroll = rememberScrollState()
                                        var reasoningAutoScroll by remember { mutableStateOf(true) }

                                        val isReasoningNearBottom by remember {
                                            derivedStateOf {
                                                reasoningScroll.maxValue - reasoningScroll.value <= 80
                                            }
                                        }

                                        LaunchedEffect(reasoningScroll.isScrollInProgress, isReasoningNearBottom) {
                                            if (reasoningScroll.isScrollInProgress) {
                                                reasoningAutoScroll = isReasoningNearBottom
                                            }
                                        }

                                        LaunchedEffect(seg.text.length) {
                                            if (isLast && isStreaming && isLastSeg && reasoningAutoScroll && !reasoningScroll.isScrollInProgress) {
                                                reasoningScroll.scrollTo(reasoningScroll.maxValue)
                                            }
                                        }

                                        val isolateScrollConnection = remember {
                                            object : NestedScrollConnection {
                                                override fun onPostScroll(
                                                    consumed: Offset,
                                                    available: Offset,
                                                    source: NestedScrollSource
                                                ): Offset = available

                                                override suspend fun onPostFling(
                                                    consumed: Velocity,
                                                    available: Velocity
                                                ): Velocity = available
                                            }
                                        }

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 8.dp)
                                                .heightIn(max = 220.dp)
                                                .nestedScroll(isolateScrollConnection)
                                                .verticalScroll(reasoningScroll)
                                        ) {
                                            Text(
                                                text = seg.text,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        "tool" -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = seg.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                        else -> {
                            if (seg.text.isNotBlank()) {
                                MarkdownText(markdown = seg.text)
                            }
                        }
                    }
                }
            }

            if (!isStreaming && (message.content.isNotBlank() || isLast)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (message.content.isNotBlank()) {
                        IconButton(
                            onClick = { clipboard.setText(AnnotatedString(message.content)) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = "复制",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (isLast) {
                        IconButton(
                            onClick = onRegenerate,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = "重新生成",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
