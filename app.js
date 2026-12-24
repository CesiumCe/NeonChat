// NeonChat-iOS PWA Main Controller

const DEFAULT_SETTINGS = {
  baseUrl: 'https://maas.whu.edu.cn/v1',
  apiKey: '',
  model: 'deepseek-flash',
  proxyUrl: '',
  temperature: 0.85,
  historyLimit: 24,
  theme: 'dark',
  cachedModels: ['deepseek-flash', 'deepseek-chat', 'deepseek-reasoner'],
};

const state = {
  settings: { ...DEFAULT_SETTINGS },
  notebooks: [],
  sessions: [],
  archivesMap: new Map(), // notebookId -> chunks[]
  digestInFlight: new Set(), // sessionId -> lock to prevent concurrent duplicate digests
  activeNotebookId: null,
  activeSessionId: null,
  isStreaming: false,
  abortController: null,
  autoScroll: true,
};

const $ = (id) => document.getElementById(id);

function uid(prefix = 'id') {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

function showToast(msg, duration = 2600) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.add('show');
  clearTimeout(el._timer);
  el._timer = setTimeout(() => el.classList.remove('show'), duration);
}

function getActiveNotebook() {
  return state.notebooks.find((n) => n.id === state.activeNotebookId) || state.notebooks[0];
}

function getActiveSession() {
  return state.sessions.find((s) => s.id === state.activeSessionId) || null;
}

function buildApiUrl(path) {
  const base = (state.settings.baseUrl || '').trim().replace(/\/+$/, '');
  const full = `${base}${path}`;
  const proxy = (state.settings.proxyUrl || '').trim();
  if (!proxy) return full;
  if (proxy.includes('?url=')) return `${proxy}${encodeURIComponent(full)}`;
  return `${proxy.replace(/\/+$/, '')}/${full}`;
}

function setupViewportFix() {
  const syncHeight = () => {
    const h = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    document.documentElement.style.setProperty('--app-height', `${Math.round(h)}px`);
    if (state.autoScroll && document.activeElement === $('chatInput')) {
      scrollToBottom(true);
    }
  };
  syncHeight();
  if (window.visualViewport) {
    window.visualViewport.addEventListener('resize', syncHeight);
    window.visualViewport.addEventListener('scroll', syncHeight);
  }
  window.addEventListener('resize', syncHeight);
}

async function initApp() {
  setupViewportFix();
  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('./sw.js').catch(() => {});
  }

  const savedSettings = await window.neonDB.getKV('settings', null);
  if (savedSettings) {
    state.settings = { ...DEFAULT_SETTINGS, ...savedSettings };
  }
  applyTheme(state.settings.theme);

  state.notebooks = await window.neonDB.getAll('notebooks');
  if (state.notebooks.length === 0) {
    const defaultNb = {
      id: uid('nb'),
      name: '专属搭子·旧档记忆',
      soulPrompt:
        '你是我一直以来的专属聊天搭子。请保持自然、真诚、温柔且懂情绪的语气，像老朋友一样陪我聊天，不要说教，也不要像客服一样列干巴巴的清单。',
      coreMemory: '',
      digests: [],
      enableCrossSession: true,
      autoDigest: true,
      enableArchiveRag: true,
      updatedAt: Date.now(),
    };
    state.notebooks.push(defaultNb);
    await window.neonDB.put('notebooks', defaultNb);
  }

  state.notebooks.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
  const lastNbId = await window.neonDB.getKV('activeNotebookId', null);
  state.activeNotebookId = state.notebooks.some((n) => n.id === lastNbId)
    ? lastNbId
    : state.notebooks[0].id;

  await loadNotebookData(state.activeNotebookId);
  bindEvents();
  renderAll();
}

async function loadNotebookData(notebookId) {
  state.activeNotebookId = notebookId;
  await window.neonDB.setKV('activeNotebookId', notebookId);

  const sessions = await window.neonDB.getByIndex('sessions', 'notebookId', notebookId);
  sessions.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
  state.sessions = sessions;

  const chunks = await window.neonDB.getByIndex('archives', 'notebookId', notebookId);
  state.archivesMap.set(notebookId, chunks);

  if (sessions.length > 0) {
    state.activeSessionId = sessions[0].id;
  } else {
    await createNewSession(false);
  }
}

async function createNewSession(triggerAutoDigest = true) {
  const prevSession = getActiveSession();
  const nb = getActiveNotebook();
  if (triggerAutoDigest && nb && nb.autoDigest && prevSession) {
    maybeDigestSession(nb, prevSession, true);
  }

  const sess = {
    id: uid('sess'),
    notebookId: state.activeNotebookId,
    title: '新对话',
    messages: [],
    digestedCount: 0,
    updatedAt: Date.now(),
  };
  state.sessions.unshift(sess);
  state.activeSessionId = sess.id;
  await window.neonDB.put('sessions', sess);
  renderAll();
  closeSidebar();
}

function applyTheme(theme) {
  document.documentElement.setAttribute('data-theme', theme === 'light' ? 'light' : 'dark');
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) meta.setAttribute('content', theme === 'light' ? '#f6f7fb' : '#0e1017');
}

function toggleSidebar(force) {
  const sb = $('sidebar');
  const bd = $('sidebarBackdrop');
  const willOpen = force !== undefined ? force : !sb.classList.contains('open');
  sb.classList.toggle('open', willOpen);
  bd.classList.toggle('open', willOpen);
}

function closeSidebar() {
  toggleSidebar(false);
}

window.closeModal = function (id) {
  $(id).classList.remove('open');
};

function renderAll() {
  renderSidebar();
  renderHeader();
  renderChat();
}

function renderHeader() {
  const nb = getActiveNotebook();
  $('headerNbName').textContent = nb ? `📖 ${nb.name}` : 'NeonChat';
  const modelText = state.settings.apiKey
    ? `${state.settings.model || '未选模型'}`
    : '点击左下角 ⚙️ 配置 API';
  $('headerModelName').textContent = modelText;
}

function renderSidebar() {
  const nbList = $('notebookList');
  nbList.innerHTML = '';
  for (const nb of state.notebooks) {
    const div = document.createElement('div');
    div.className = `nb-item ${nb.id === state.activeNotebookId ? 'active' : ''}`;
    const digestCount = (nb.digests || []).length;
    div.innerHTML = `
      <div style="min-width:0;flex:1;">
        <div style="white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">📖 ${escapeHtmlText(nb.name)}</div>
        <div class="nb-item-meta">${digestCount} 条跨会话记忆${nb.coreMemory ? ' · 含核心档案' : ''}</div>
      </div>
    `;
    div.onclick = async () => {
      if (nb.id === state.activeNotebookId) return;
      const prevNb = getActiveNotebook();
      const prevSess = getActiveSession();
      if (prevNb && prevNb.autoDigest && prevSess) {
        maybeDigestSession(prevNb, prevSess, true);
      }
      await loadNotebookData(nb.id);
      renderAll();
    };
    nbList.appendChild(div);
  }

  const sList = $('sessionList');
  sList.innerHTML = '';
  for (const s of state.sessions) {
    const div = document.createElement('div');
    div.className = `session-item ${s.id === state.activeSessionId ? 'active' : ''}`;
    div.innerHTML = `
      <span class="session-title">💬 ${escapeHtmlText(s.title || '新对话')}</span>
      <span class="session-actions">
        <button class="icon-btn" data-action="rename" style="width:26px;height:26px;font-size:12px;" title="重命名">✎</button>
        <button class="icon-btn" data-action="delete" style="width:26px;height:26px;font-size:13px;" title="删除">✕</button>
      </span>
    `;
    div.onclick = async (e) => {
      const btn = e.target.closest('button[data-action]');
      if (btn) {
        e.stopPropagation();
        if (btn.dataset.action === 'rename') {
          await renameSession(s.id);
        } else if (btn.dataset.action === 'delete') {
          await deleteSession(s.id);
        }
        return;
      }
      if (s.id === state.activeSessionId) {
        closeSidebar();
        return;
      }
      const nb = getActiveNotebook();
      const prevSess = getActiveSession();
      if (nb && nb.autoDigest && prevSess) {
        maybeDigestSession(nb, prevSess, true);
      }
      state.activeSessionId = s.id;
      renderAll();
      closeSidebar();
    };
    sList.appendChild(div);
  }
}

async function renameSession(sessionId) {
  const s = state.sessions.find((x) => x.id === sessionId);
  if (!s) return;
  const next = prompt('修改对话标题：', s.title || '新对话');
  if (!next || !next.trim()) return;
  s.title = next.trim();
  await window.neonDB.put('sessions', s);
  renderSidebar();
}

async function deleteSession(sessionId) {
  state.sessions = state.sessions.filter((s) => s.id !== sessionId);
  await window.neonDB.delete('sessions', sessionId);
  if (state.activeSessionId === sessionId) {
    if (state.sessions.length > 0) {
      state.activeSessionId = state.sessions[0].id;
    } else {
      await createNewSession(false);
      return;
    }
  }
  renderAll();
}

function escapeHtmlText(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function renderChat() {
  const container = $('chatScroll');
  const sess = getActiveSession();
  const nb = getActiveNotebook();

  if (!sess || sess.messages.length === 0) {
    const chunks = state.archivesMap.get(nb.id) || [];
    const digestsCount = (nb.digests || []).length;
    container.innerHTML = `
      <div class="empty-state">
        <div class="empty-icon">✦</div>
        <div class="empty-title">${escapeHtmlText(nb.name)}</div>
        <div class="empty-desc">已开启笔记本级跨会话记忆。在这里新开的任何对话，都会自动共享灵魂设定、核心记忆与历史回忆。</div>
        <div class="memory-chips">
          <span class="chip">${nb.soulPrompt ? '✨ 已载入灵魂' : '✨ 默认灵魂'}</span>
          <span class="chip">📖 核心记忆 ${nb.coreMemory ? `${nb.coreMemory.length}字` : '未导入'}</span>
          <span class="chip">🔗 跨会话记忆 ${digestsCount} 条</span>
          <span class="chip">🗂️ 旧档回忆 ${chunks.length} 段</span>
        </div>
      </div>
    `;
    return;
  }

  container.innerHTML = '';
  sess.messages.forEach((msg, idx) => {
    container.appendChild(createMessageElement(msg, idx === sess.messages.length - 1));
  });

  if (state.autoScroll) {
    scrollToBottom(true);
  }
}

function createMessageElement(msg, isLast) {
  const row = document.createElement('div');
  row.className = `msg-row ${msg.role} ${msg.isError ? 'error' : ''}`;
  row.dataset.msgId = msg.id;

  const bubble = document.createElement('div');
  bubble.className = 'msg-bubble';

  if (msg.role === 'user') {
    bubble.textContent = msg.content;
  } else {
    let html = '';
    if (msg.recalled && msg.recalled.length > 0) {
      const boxId = `rec_${msg.id}`;
      const preview = msg.recalled.map((r, i) => `[片段 ${i + 1}]\n${r}`).join('\n\n---\n\n');
      html += `<div class="recall-badge" onclick="document.getElementById('${boxId}').classList.toggle('open')">🧠 已唤醒 ${msg.recalled.length} 段旧日回忆 ▾</div>`;
      html += `<div id="${boxId}" class="recall-box">${escapeHtmlText(preview)}</div>`;
    }

    if (msg.reasoning && msg.reasoning.trim()) {
      const tId = `thk_${msg.id}`;
      const collapsedClass = isLast && state.isStreaming ? '' : 'collapsed';
      html += `
        <div class="think-card">
          <div class="think-header" onclick="document.getElementById('${tId}').classList.toggle('collapsed')">
            <span>💭 思考过程</span>
            <span>展开/收起 ▾</span>
          </div>
          <div id="${tId}" class="think-body ${collapsedClass}">${escapeHtmlText(msg.reasoning)}</div>
        </div>
      `;
    }

    html += `<div class="msg-content">${window.renderMarkdown(msg.content || (isLast && state.isStreaming ? '▍' : ''))}</div>`;
    bubble.innerHTML = html;
  }

  row.appendChild(bubble);

  if (!state.isStreaming && msg.content) {
    const actions = document.createElement('div');
    actions.className = 'msg-actions';
    if (msg.role === 'assistant') {
      actions.innerHTML = `
        <button onclick="window.copyMessage('${msg.id}')">复制</button>
        ${isLast ? `<button onclick="window.regenerateLast()">重新生成</button>` : ''}
        <button onclick="window.deleteMessage('${msg.id}')">删除</button>
      `;
    } else if (msg.role === 'user') {
      actions.innerHTML = `
        <button onclick="window.copyMessage('${msg.id}')">复制</button>
        <button onclick="window.editUserMessage('${msg.id}')">编辑重发</button>
        <button onclick="window.deleteMessage('${msg.id}')">删除</button>
      `;
    }
    row.appendChild(actions);
  }

  return row;
}

window.copyMessage = function (msgId) {
  const sess = getActiveSession();
  const m = sess && sess.messages.find((x) => x.id === msgId);
  if (!m) return;
  navigator.clipboard.writeText(m.content).then(() => showToast('已复制到剪贴板'));
};

window.deleteMessage = async function (msgId) {
  if (state.isStreaming) return;
  const sess = getActiveSession();
  if (!sess) return;
  sess.messages = sess.messages.filter((x) => x.id !== msgId);
  sess.updatedAt = Date.now();
  await window.neonDB.put('sessions', sess);
  renderChat();
};

window.editUserMessage = async function (msgId) {
  if (state.isStreaming) return;
  const sess = getActiveSession();
  if (!sess) return;
  const idx = sess.messages.findIndex((x) => x.id === msgId);
  if (idx < 0) return;
  const target = sess.messages[idx];
  const edited = prompt('编辑这条消息并重新发送（其后的回复将被替换）：', target.content);
  if (edited === null || !edited.trim()) return;
  sess.messages = sess.messages.slice(0, idx);
  const newUserMsg = {
    id: uid('msg'),
    role: 'user',
    content: edited.trim(),
    timestamp: Date.now(),
  };
  sess.messages.push(newUserMsg);
  sess.updatedAt = Date.now();
  await window.neonDB.put('sessions', sess);
  renderChat();
  await runAssistantCompletion(sess, newUserMsg.content);
};

window.regenerateLast = async function () {
  if (state.isStreaming) return;
  const sess = getActiveSession();
  if (!sess || sess.messages.length < 2) return;
  if (sess.messages[sess.messages.length - 1].role === 'assistant') {
    sess.messages.pop();
  }
  const lastUser = sess.messages[sess.messages.length - 1];
  if (!lastUser || lastUser.role !== 'user') return;
  await runAssistantCompletion(sess, lastUser.content);
};

function scrollToBottom(instant = false) {
  const el = $('chatScroll');
  el.scrollTo({ top: el.scrollHeight, behavior: instant ? 'auto' : 'smooth' });
}

function checkNearBottom() {
  const el = $('chatScroll');
  const dist = el.scrollHeight - el.scrollTop - el.clientHeight;
  return dist < 110;
}

// Streaming completion
async function sendMessage() {
  if (state.isStreaming) {
    if (state.abortController) state.abortController.abort();
    return;
  }
  const input = $('chatInput');
  const text = input.value.trim();
  if (!text) return;

  if (!state.settings.apiKey || !state.settings.baseUrl) {
    showToast('请先在设置里填入 API 地址和 Key');
    openSettingsModal();
    return;
  }

  const sess = getActiveSession();
  if (sess.messages.length === 0) {
    sess.title = text.slice(0, 18) + (text.length > 18 ? '…' : '');
  }

  const userMsg = {
    id: uid('msg'),
    role: 'user',
    content: text,
    timestamp: Date.now(),
  };
  sess.messages.push(userMsg);
  sess.updatedAt = Date.now();

  input.value = '';
  input.style.height = 'auto';
  state.autoScroll = true;

  await window.neonDB.put('sessions', sess);
  renderSidebar();
  renderChat();
  scrollToBottom(true);

  await runAssistantCompletion(sess, text);
}

async function runAssistantCompletion(sess, latestUserText) {
  const nb = getActiveNotebook();
  let recalledChunks = [];
  if (nb.enableArchiveRag !== false) {
    const allChunks = state.archivesMap.get(nb.id) || [];
    recalledChunks = window.neonMemory.retrieveArchiveChunks(latestUserText, allChunks, 3);
  }

  const systemPrompt = window.neonMemory.buildNotebookSystemPrompt(nb, recalledChunks, sess.id);

  // Build OpenAI messages array (configurable context window, default 24 messages)
  const historyLimit = Math.max(8, Math.min(60, parseInt(state.settings.historyLimit, 10) || 24));
  const historySlice = sess.messages.filter((m) => !m.isError).slice(-historyLimit);
  const apiMessages = [
    { role: 'system', content: systemPrompt },
    ...historySlice.map((m) => ({ role: m.role, content: m.content })),
  ];

  const assistantMsg = {
    id: uid('msg'),
    role: 'assistant',
    content: '',
    reasoning: '',
    recalled: recalledChunks.map((c) => c.text),
    timestamp: Date.now(),
    isError: false,
  };
  sess.messages.push(assistantMsg);

  state.isStreaming = true;
  state.abortController = new AbortController();
  updateSendButton();
  renderChat();
  scrollToBottom(true);

  let lastRenderTime = 0;
  const updateLiveDom = (force = false) => {
    const now = performance.now();
    if (!force && now - lastRenderTime < 65) return;
    lastRenderTime = now;

    const row = document.querySelector(`[data-msg-id="${assistantMsg.id}"]`);
    if (!row) return;

    // Parse inline <think>...</think> if server sends it inside content
    let displayReasoning = assistantMsg.reasoning;
    let displayContent = assistantMsg.content;
    if (!displayReasoning && displayContent.includes('<think>')) {
      const m = displayContent.match(/<think>([\s\S]*?)(?:<\/think>|$)/);
      if (m) {
        displayReasoning = m[1];
        displayContent = displayContent.replace(/<think>[\s\S]*?(?:<\/think>|$)/, '').trimStart();
      }
    }

    const thinkEl = document.getElementById(`thk_${assistantMsg.id}`);
    if (displayReasoning && !thinkEl) {
      // Need full re-render of this message to insert think card
      const fresh = createMessageElement(
        { ...assistantMsg, reasoning: displayReasoning, content: displayContent },
        true
      );
      row.replaceWith(fresh);
    } else {
      if (thinkEl) {
        thinkEl.textContent = displayReasoning;
        thinkEl.scrollTop = thinkEl.scrollHeight;
      }
      const contentEl = row.querySelector('.msg-content');
      if (contentEl) {
        contentEl.innerHTML = window.renderMarkdown(displayContent || '▍');
      }
    }

    if (state.autoScroll) {
      scrollToBottom(true);
    }
  };

  try {
    const resp = await fetch(buildApiUrl('/chat/completions'), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${state.settings.apiKey.trim()}`,
      },
      body: JSON.stringify({
        model: state.settings.model.trim(),
        messages: apiMessages,
        temperature: Number(state.settings.temperature) || 0.85,
        stream: true,
      }),
      signal: state.abortController.signal,
    });

    if (!resp.ok) {
      const errText = await resp.text();
      throw new Error(`HTTP ${resp.status}: ${errText.slice(0, 220)}`);
    }

    const reader = resp.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';

    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split('\n');
      buffer = lines.pop() || '';

      for (const rawLine of lines) {
        const line = rawLine.trim();
        if (!line.startsWith('data:')) continue;
        const payload = line.slice(5).trim();
        if (!payload || payload === '[DONE]') continue;
        try {
          const json = JSON.parse(payload);
          const delta = json.choices && json.choices[0] && json.choices[0].delta;
          if (!delta) continue;
          const reasoningDelta = delta.reasoning_content || delta.reasoning;
          if (reasoningDelta) {
            assistantMsg.reasoning += reasoningDelta;
          }
          if (delta.content) {
            assistantMsg.content += delta.content;
          }
          updateLiveDom(false);
        } catch (_) {}
      }
    }

    // Finalize <think> extraction if present
    if (!assistantMsg.reasoning && assistantMsg.content.includes('<think>')) {
      const m = assistantMsg.content.match(/<think>([\s\S]*?)(?:<\/think>|$)/);
      if (m) {
        assistantMsg.reasoning = m[1].trim();
        assistantMsg.content = assistantMsg.content.replace(/<think>[\s\S]*?(?:<\/think>|$)/, '').trim();
      }
    }
  } catch (err) {
    if (err.name === 'AbortError') {
      if (!assistantMsg.content) assistantMsg.content = '（已停止生成）';
    } else {
      assistantMsg.isError = true;
      const corsHint =
        err.message && err.message.includes('Failed to fetch')
          ? '\n\n提示：若浏览器提示网络/跨域拦截，请在设置中填入 CORS 代理地址（包内自带 cloudflare-worker-proxy.js）。'
          : '';
      assistantMsg.content = `请求失败：${err.message}${corsHint}`;
    }
  } finally {
    state.isStreaming = false;
    state.abortController = null;
    sess.updatedAt = Date.now();
    await window.neonDB.put('sessions', sess);
    updateSendButton();
    renderChat();
  }
}

function updateSendButton() {
  const btn = $('btnSend');
  if (state.isStreaming) {
    btn.classList.add('stop');
    btn.textContent = '■';
    btn.title = '停止';
  } else {
    btn.classList.remove('stop');
    btn.textContent = '↑';
    btn.title = '发送';
  }
}

// Layer 2: Cross-Session Digest Summarizer (with per-session concurrency lock)
async function maybeDigestSession(nb, sess, silent = false) {
  if (!state.settings.apiKey || !sess || !nb) return;
  if (state.digestInFlight.has(sess.id)) {
    if (!silent) showToast('该对话正在凝练记忆中...');
    return;
  }
  const validMsgs = (sess.messages || []).filter((m) => !m.isError && m.content);
  if (validMsgs.length < 4) {
    if (!silent) showToast('对话轮次太少（至少 2 轮），暂无需凝练记忆');
    return;
  }
  if (silent && validMsgs.length <= (sess.digestedCount || 0) + 2) {
    return; // Already digested recently
  }

  state.digestInFlight.add(sess.id);
  if (!silent) showToast('正在凝练本段对话记忆...');

  const transcript = validMsgs
    .slice(-16)
    .map((m) => `${m.role === 'user' ? '她' : '我'}：${m.content.slice(0, 320)}`)
    .join('\n');

  try {
    const resp = await fetch(buildApiUrl('/chat/completions'), {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${state.settings.apiKey.trim()}`,
      },
      body: JSON.stringify({
        model: state.settings.model.trim(),
        temperature: 0.3,
        stream: false,
        messages: [
          {
            role: 'system',
            content:
              '你是跨会话记忆整理器。请用 100~180 字客观、温暖地总结下面这段对话的核心事件、她的情绪状态、提到的具体人物/计划/约定，以便下次新开对话时能自然接上话。直接输出摘要纯文本，不要标题和多余套话。',
          },
          { role: 'user', content: transcript },
        ],
      }),
    });

    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const data = await resp.json();
    let summary =
      (data.choices && data.choices[0] && data.choices[0].message && data.choices[0].message.content) || '';
    summary = summary.replace(/<think>[\s\S]*?<\/think>/g, '').trim();
    if (!summary) return;

    const now = new Date();
    const dateLabel = `${now.getMonth() + 1}/${now.getDate()} ${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;

    nb.digests = nb.digests || [];
    const existingIdx = nb.digests.findIndex((d) => d.sessionId === sess.id);
    const digestObj = {
      id: existingIdx >= 0 ? nb.digests[existingIdx].id : uid('dig'),
      sessionId: sess.id,
      title: sess.title,
      dateLabel,
      summary,
      updatedAt: Date.now(),
    };
    if (existingIdx >= 0) {
      nb.digests[existingIdx] = digestObj;
    } else {
      nb.digests.push(digestObj);
    }
    nb.updatedAt = Date.now();
    sess.digestedCount = validMsgs.length;

    await Promise.all([
      window.neonDB.put('notebooks', nb),
      window.neonDB.put('sessions', sess),
    ]);
    renderSidebar();
    if (!silent) {
      showToast('✨ 已写入笔记本跨会话记忆！');
      if ($('memoryModal').classList.contains('open')) renderDigestList(nb);
    }
  } catch (err) {
    if (!silent) showToast(`凝练失败：${err.message}`);
  } finally {
    state.digestInFlight.delete(sess.id);
  }
}

// Memory Modal
function openMemoryModal(initialTab = 'soul') {
  const nb = getActiveNotebook();
  if (!nb) return;
  $('nbNameInput').value = nb.name || '';
  $('nbSoulInput').value = nb.soulPrompt || '';
  $('nbCoreMemoryInput').value = nb.coreMemory || '';
  $('chkCrossSession').checked = nb.enableCrossSession !== false;
  $('chkAutoDigest').checked = nb.autoDigest !== false;
  $('chkArchiveRag').checked = nb.enableArchiveRag !== false;

  renderDigestList(nb);
  updateArchiveStats(nb.id);
  $('archiveTestResults').innerHTML = '';

  switchMemoryTab(initialTab);
  $('memoryModal').classList.add('open');
  closeSidebar();
}

function switchMemoryTab(tabName) {
  document.querySelectorAll('#memoryTabs .modal-tab').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === tabName);
  });
  document.querySelectorAll('#memoryModal .tab-pane').forEach((pane) => {
    pane.style.display = pane.dataset.pane === tabName ? 'flex' : 'none';
    pane.style.flexDirection = 'column';
    pane.style.gap = '14px';
  });
}

function renderDigestList(nb) {
  const list = $('digestList');
  list.innerHTML = '';
  const digests = nb.digests || [];
  if (digests.length === 0) {
    list.innerHTML = '<div class="hint-text">还没有跨会话记忆。聊满 2 轮后点击右上角 📝 或切换对话即可自动凝练。</div>';
    return;
  }
  [...digests].reverse().forEach((d) => {
    const card = document.createElement('div');
    card.className = 'digest-item';
    card.innerHTML = `
      <div class="digest-head">
        <span>📅 ${escapeHtmlText(d.dateLabel)} · ${escapeHtmlText(d.title || '对话记忆')}</span>
        <button class="btn btn-sm btn-danger" style="padding:2px 7px;">删除</button>
      </div>
      <div>${escapeHtmlText(d.summary)}</div>
    `;
    card.querySelector('button').onclick = async () => {
      nb.digests = nb.digests.filter((x) => x.id !== d.id);
      await window.neonDB.put('notebooks', nb);
      renderDigestList(nb);
      renderSidebar();
    };
    list.appendChild(card);
  });
}

function updateArchiveStats(notebookId) {
  const chunks = state.archivesMap.get(notebookId) || [];
  const totalChars = chunks.reduce((acc, c) => acc + (c.text ? c.text.length : 0), 0);
  $('archiveStats').textContent = `当前已索引 ${chunks.length} 段历史对话片段（共约 ${(totalChars / 1000).toFixed(1)}K 字，存在本地 IndexedDB）。`;
}

// Settings Modal
function openSettingsModal() {
  $('setBaseUrl').value = state.settings.baseUrl || '';
  $('setApiKey').value = state.settings.apiKey || '';
  $('setModel').value = state.settings.model || '';
  $('setProxyUrl').value = state.settings.proxyUrl || '';
  $('setTemp').value = state.settings.temperature ?? 0.85;
  $('setHistoryLimit').value = state.settings.historyLimit ?? 24;
  const statusEl = $('connTestResult');
  if (statusEl) {
    statusEl.style.display = 'none';
    statusEl.textContent = '';
  }
  renderModelSuggestions();
  $('settingsModal').classList.add('open');
  closeSidebar();
}

function renderModelSuggestions() {
  const dl = $('modelSuggestions');
  dl.innerHTML = '';
  (state.settings.cachedModels || []).forEach((m) => {
    const opt = document.createElement('option');
    opt.value = m;
    dl.appendChild(opt);
  });
}

window.applyApiPreset = function (type) {
  if (type === 'whu') {
    $('setBaseUrl').value = 'https://maas.whu.edu.cn/v1';
    $('setModel').value = 'deepseek-flash';
  } else if (type === 'deepseek') {
    $('setBaseUrl').value = 'https://api.deepseek.com/v1';
    $('setModel').value = 'deepseek-chat';
  } else {
    $('setBaseUrl').value = 'https://';
  }
};

function bindEvents() {
  $('btnToggleSidebar').onclick = () => toggleSidebar();
  $('sidebarBackdrop').onclick = () => closeSidebar();
  $('btnNewSession').onclick = () => createNewSession(true);
  $('btnOpenMemory').onclick = () => openMemoryModal('soul');
  $('btnHeaderNotebook').onclick = () => openMemoryModal('core');
  $('btnOpenSettings').onclick = () => openSettingsModal();

  $('btnTheme').onclick = async () => {
    state.settings.theme = state.settings.theme === 'dark' ? 'light' : 'dark';
    applyTheme(state.settings.theme);
    await window.neonDB.setKV('settings', state.settings);
  };

  $('btnDigestNow').onclick = () => {
    maybeDigestSession(getActiveNotebook(), getActiveSession(), false);
  };

  $('btnDigestCurrentModal').onclick = () => {
    maybeDigestSession(getActiveNotebook(), getActiveSession(), false);
  };

  $('btnAddNotebook').onclick = async () => {
    const name = prompt('给新笔记本起个名字：', '日常碎碎念');
    if (!name || !name.trim()) return;
    const nb = {
      id: uid('nb'),
      name: name.trim(),
      soulPrompt: '',
      coreMemory: '',
      digests: [],
      enableCrossSession: true,
      autoDigest: true,
      enableArchiveRag: true,
      updatedAt: Date.now(),
    };
    state.notebooks.unshift(nb);
    await window.neonDB.put('notebooks', nb);
    await loadNotebookData(nb.id);
    renderAll();
    showToast(`已创建笔记本「${nb.name}」`);
  };

  // Composer auto-grow & send
  const input = $('chatInput');
  input.addEventListener('input', () => {
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 130) + 'px';
  });
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing && window.innerWidth > 820) {
      e.preventDefault();
      sendMessage();
    }
  });
  $('btnSend').onclick = () => sendMessage();

  // Smart bottom-sticky scroll
  const chatScroll = $('chatScroll');
  chatScroll.addEventListener('scroll', () => {
    const near = checkNearBottom();
    state.autoScroll = near;
    $('btnScrollBottom').classList.toggle('show', !near);
  });
  $('btnScrollBottom').onclick = () => {
    state.autoScroll = true;
    scrollToBottom(false);
  };

  // Memory modal tabs
  document.querySelectorAll('#memoryTabs .modal-tab').forEach((btn) => {
    btn.onclick = () => switchMemoryTab(btn.dataset.tab);
  });

  // Save notebook memory
  $('btnSaveMemory').onclick = async () => {
    const nb = getActiveNotebook();
    nb.name = $('nbNameInput').value.trim() || nb.name;
    nb.soulPrompt = $('nbSoulInput').value;
    nb.coreMemory = $('nbCoreMemoryInput').value;
    nb.enableCrossSession = $('chkCrossSession').checked;
    nb.autoDigest = $('chkAutoDigest').checked;
    nb.enableArchiveRag = $('chkArchiveRag').checked;
    nb.updatedAt = Date.now();
    await window.neonDB.put('notebooks', nb);
    window.closeModal('memoryModal');
    renderAll();
    showToast('已保存笔记本记忆与灵魂 ✨');
  };

  $('btnDeleteNotebook').onclick = async () => {
    if (state.notebooks.length <= 1) {
      showToast('至少需要保留一个笔记本');
      return;
    }
    const nb = getActiveNotebook();
    if (!confirm(`确定删除笔记本「${nb.name}」及其所有对话和记忆吗？`)) return;
    await window.neonDB.delete('notebooks', nb.id);
    for (const s of state.sessions) await window.neonDB.delete('sessions', s.id);
    await window.neonDB.replaceArchivesForNotebook(nb.id, []);
    state.notebooks = state.notebooks.filter((n) => n.id !== nb.id);
    window.closeModal('memoryModal');
    await loadNotebookData(state.notebooks[0].id);
    renderAll();
    showToast('已删除笔记本');
  };

  $('btnManualAddDigest').onclick = async () => {
    const txt = prompt('输入要记住的跨会话事件或细节：');
    if (!txt || !txt.trim()) return;
    const nb = getActiveNotebook();
    const now = new Date();
    nb.digests = nb.digests || [];
    nb.digests.push({
      id: uid('dig'),
      sessionId: 'manual',
      title: '手动记录',
      dateLabel: `${now.getMonth() + 1}/${now.getDate()}`,
      summary: txt.trim(),
      updatedAt: Date.now(),
    });
    await window.neonDB.put('notebooks', nb);
    renderDigestList(nb);
    renderSidebar();
  };

  // File imports (Soul / MEMORY.md / Archive)
  $('fileImportSoul').onchange = async (e) => {
    const f = e.target.files[0];
    if (!f) return;
    $('nbSoulInput').value = await f.text();
    showToast(`已载入 ${f.name}`);
    e.target.value = '';
  };

  $('fileImportMemory').onchange = async (e) => {
    const f = e.target.files[0];
    if (!f) return;
    $('nbCoreMemoryInput').value = await f.text();
    showToast(`已载入 ${f.name}`);
    e.target.value = '';
  };

  $('fileImportArchive').onchange = async (e) => {
    const f = e.target.files[0];
    if (!f) return;
    const nb = getActiveNotebook();
    showToast('正在解析、去重并索引旧档...');
    const raw = await f.text();
    const rawChunks = window.neonMemory.chunkArchiveText(nb.id, raw, f.name);
    const existing = state.archivesMap.get(nb.id) || [];
    const { unique, skipped } = window.neonMemory.dedupeArchiveChunks(rawChunks, existing);
    if (unique.length > 0) {
      await window.neonDB.appendArchivesForNotebook(unique);
    }
    const updated = await window.neonDB.getByIndex('archives', 'notebookId', nb.id);
    state.archivesMap.set(nb.id, updated);
    updateArchiveStats(nb.id);
    const dupMsg = skipped > 0 ? `（跳过 ${skipped} 段重复）` : '';
    showToast(`✅ 新增索引 ${unique.length} 段旧档回忆${dupMsg}`);
    e.target.value = '';
  };

  $('btnClearArchive').onclick = async () => {
    const nb = getActiveNotebook();
    if (!confirm('确定清空当前笔记本的全量旧档库吗？')) return;
    await window.neonDB.replaceArchivesForNotebook(nb.id, []);
    state.archivesMap.set(nb.id, []);
    updateArchiveStats(nb.id);
    showToast('已清空旧档库');
  };

  $('btnTestArchive').onclick = () => {
    const q = $('archiveTestInput').value.trim();
    const nb = getActiveNotebook();
    const chunks = state.archivesMap.get(nb.id) || [];
    const hits = window.neonMemory.retrieveArchiveChunks(q, chunks, 3);
    const box = $('archiveTestResults');
    if (hits.length === 0) {
      box.innerHTML = '<div class="hint-text">未命中相关旧档片段，换个具体关键词试试。</div>';
      return;
    }
    box.innerHTML = hits
      .map(
        (h, i) =>
          `<div class="digest-item"><div class="digest-head"><span>命中 #${i + 1} · ${escapeHtmlText(h.sourceName)}</span></div><div>${escapeHtmlText(h.text)}</div></div>`
      )
      .join('');
  };

  // Settings save, test connection & fetch models
  $('btnTestConnection').onclick = async () => {
    const base = $('setBaseUrl').value.trim().replace(/\/+$/, '');
    const key = $('setApiKey').value.trim();
    const proxy = $('setProxyUrl').value.trim();
    const statusEl = $('connTestResult');
    if (!base || !key) {
      statusEl.className = 'conn-status err';
      statusEl.textContent = '请先填写 API Base URL 和 API Key';
      statusEl.style.display = 'block';
      return;
    }
    state.settings.baseUrl = base;
    state.settings.proxyUrl = proxy;
    statusEl.className = 'conn-status';
    statusEl.textContent = '正在测试连通性...';
    statusEl.style.display = 'block';

    const t0 = performance.now();
    try {
      const resp = await fetch(buildApiUrl('/models'), {
        headers: { Authorization: `Bearer ${key}` },
      });
      const ms = Math.round(performance.now() - t0);
      if (resp.ok) {
        const json = await resp.json().catch(() => ({}));
        const count = Array.isArray(json.data) ? json.data.length : 0;
        statusEl.className = 'conn-status ok';
        statusEl.textContent = `✓ 连接成功（${ms} ms${count ? `，检测到 ${count} 个可用模型` : ''}）`;
      } else if (resp.status === 401 || resp.status === 403) {
        statusEl.className = 'conn-status err';
        statusEl.textContent = `✕ 鉴权失败 (HTTP ${resp.status})：请检查 API Key 是否正确或已过期`;
      } else if (resp.status === 404) {
        statusEl.className = 'conn-status err';
        statusEl.textContent = `✕ 路径不存在 (HTTP 404)：请确认 Base URL 末尾包含 /v1`;
      } else {
        statusEl.className = 'conn-status err';
        statusEl.textContent = `✕ 服务返回 HTTP ${resp.status}`;
      }
    } catch (err) {
      statusEl.className = 'conn-status err';
      statusEl.textContent =
        err.message && err.message.includes('Failed to fetch')
          ? '✕ 网络或 CORS 跨域被拦截：请检查网络，或填入 Cloudflare Worker CORS 代理前缀'
          : `✕ 连接异常：${err.message}`;
    }
  };

  $('btnFetchModels').onclick = async () => {
    const base = $('setBaseUrl').value.trim().replace(/\/+$/, '');
    const key = $('setApiKey').value.trim();
    const proxy = $('setProxyUrl').value.trim();
    if (!base || !key) {
      showToast('请先填入 Base URL 和 API Key');
      return;
    }
    state.settings.baseUrl = base;
    state.settings.proxyUrl = proxy;
    showToast('正在拉取模型列表...');
    try {
      const resp = await fetch(buildApiUrl('/models'), {
        headers: { Authorization: `Bearer ${key}` },
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const json = await resp.json();
      const models = (json.data || []).map((m) => m.id).filter(Boolean).sort();
      if (models.length > 0) {
        state.settings.cachedModels = models;
        renderModelSuggestions();
        if (!$('setModel').value) $('setModel').value = models[0];
        showToast(`成功拉取 ${models.length} 个模型！点输入框下拉可选`);
      } else {
        showToast('接口返回为空，请手动输入模型名');
      }
    } catch (err) {
      showToast(`拉取失败：${err.message}`);
    }
  };

  $('btnSaveSettings').onclick = async () => {
    state.settings.baseUrl = $('setBaseUrl').value.trim();
    state.settings.apiKey = $('setApiKey').value.trim();
    state.settings.model = $('setModel').value.trim();
    state.settings.proxyUrl = $('setProxyUrl').value.trim();
    state.settings.temperature = parseFloat($('setTemp').value) || 0.85;
    state.settings.historyLimit = Math.max(
      8,
      Math.min(60, parseInt($('setHistoryLimit').value, 10) || 24)
    );
    await window.neonDB.setKV('settings', state.settings);
    window.closeModal('settingsModal');
    renderHeader();
    showToast('设置已保存 ✓');
  };

  // Full backup export / import (Android/PC -> iPhone seamless transfer)
  $('btnExportBackup').onclick = async () => {
    const includeApiKey = $('chkExportIncludeKey') ? $('chkExportIncludeKey').checked : true;
    const data = await window.neonDB.exportAll({ includeApiKey });
    const blob = new Blob([JSON.stringify(data)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `NeonChat-Memory-Pack-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
    showToast(
      includeApiKey
        ? '已导出完整迁移包（含 API Key，注意私密传输）'
        : '已导出脱敏记忆包（不含 API Key）'
    );
  };

  // Auto-digest protection when app goes to background on iOS
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden' && !state.isStreaming) {
      const nb = getActiveNotebook();
      const sess = getActiveSession();
      if (nb && nb.autoDigest && sess) {
        maybeDigestSession(nb, sess, true);
      }
    }
  });

  $('fileImportBackup').onchange = async (e) => {
    const f = e.target.files[0];
    if (!f) return;
    try {
      const data = JSON.parse(await f.text());
      await window.neonDB.importAll(data);
      showToast('✅ 导入成功！正在刷新载入全部记忆...');
      setTimeout(() => location.reload(), 900);
    } catch (err) {
      showToast(`导入失败：${err.message}`);
    }
    e.target.value = '';
  };
}

window.addEventListener('DOMContentLoaded', initApp);
