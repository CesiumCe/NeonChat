// Three-Layer Notebook Memory Engine (v1.1 - Inverted Index BM25 + Smart JSON Archive Parser)
// Layer 1: Soul (Style Guide + Golden Few-Shot) & Core Memory (MEMORY.md)
// Layer 2: Cross-Session Digests (Gemini Notebook style memory across sessions)
// Layer 3: Full Archive Instant Recall (Client-side CJK/EN BM25 with Inverted Index)

const STOP_WORDS = new Set([
  '的', '了', '在', '是', '我', '你', '她', '他', '它', '们', '这', '那', '就', '都', '也',
  '和', '与', '或', '但', '但是', '因为', '所以', '如果', '然后', '还是', '一个', '什么',
  '怎么', '为什么', '可以', '没有', '不是', '就是', '一下', '有点', '觉得', '感觉', '真的',
  'the', 'is', 'are', 'a', 'an', 'to', 'of', 'in', 'and', 'or', 'for', 'on', 'with', 'that', 'this'
]);

const indexCache = new WeakMap();

function tokenizeForSearch(text) {
  if (!text) return [];
  const lower = String(text).toLowerCase();
  const tokens = [];

  // English / number words
  const enMatches = lower.match(/[a-z0-9_]{2,}/g) || [];
  for (const w of enMatches) {
    if (!STOP_WORDS.has(w)) tokens.push(w);
  }

  // CJK characters -> bigrams (and unigrams for single-char runs)
  const cjkRuns = lower.match(/[\u4e00-\u9fff]+/g) || [];
  for (const run of cjkRuns) {
    if (run.length === 1) {
      if (!STOP_WORDS.has(run)) tokens.push(run);
    } else {
      for (let i = 0; i < run.length - 1; i++) {
        const bi = run.slice(i, i + 2);
        if (!STOP_WORDS.has(bi)) tokens.push(bi);
      }
    }
  }
  return tokens;
}

function normalizeFingerprint(text) {
  return String(text || '')
    .toLowerCase()
    .replace(/\s+/g, '')
    .slice(0, 160);
}

function extractMessageText(content) {
  if (typeof content === 'string') return content.trim();
  if (Array.isArray(content)) {
    return content
      .map((part) => {
        if (typeof part === 'string') return part;
        if (part && typeof part.text === 'string') return part.text;
        return '';
      })
      .filter(Boolean)
      .join('\n')
      .trim();
  }
  if (content && Array.isArray(content.parts)) {
    return content.parts.filter((p) => typeof p === 'string').join('\n').trim();
  }
  return '';
}

function formatRoleLabel(role) {
  const r = String(role || '').toLowerCase();
  if (r === 'user' || r === 'human') return '用户';
  if (r === 'assistant' || r === 'model' || r === 'ai' || r === 'bot') return '助手';
  return role || '对话';
}

function parseArchiveInput(rawText, sourceName = '') {
  const trimmed = String(rawText || '').trim();
  if (!trimmed) return '';

  const looksJson =
    /\.json$/i.test(sourceName) ||
    ((trimmed.startsWith('[') || trimmed.startsWith('{')) &&
      (trimmed.endsWith(']') || trimmed.endsWith('}')));

  if (!looksJson) return trimmed;

  let parsed;
  try {
    parsed = JSON.parse(trimmed);
  } catch (_) {
    return trimmed;
  }

  const sections = [];

  // 1) NeonChat backup format
  if (parsed && parsed.format === 'neonchat-ios-pwa-backup') {
    if (Array.isArray(parsed.sessions)) {
      for (const s of parsed.sessions) {
        const lines = [];
        for (const m of s.messages || []) {
          if (!m || m.isError || m.role === 'system') continue;
          const t = extractMessageText(m.content);
          if (t) lines.push(`${formatRoleLabel(m.role)}：${t}`);
        }
        if (lines.length) {
          sections.push(`## ${s.title || '历史对话'}\n${lines.join('\n')}`);
        }
      }
    }
    if (Array.isArray(parsed.archives)) {
      for (const a of parsed.archives) {
        if (a && a.text) sections.push(String(a.text).trim());
      }
    }
    if (sections.length) return sections.join('\n\n');
  }

  // 2) OpenAI / ChatGPT conversations.json (array of conversation objects with mapping)
  const convArray = Array.isArray(parsed)
    ? parsed
    : Array.isArray(parsed.conversations)
      ? parsed.conversations
      : Array.isArray(parsed.messages)
        ? null
        : null;

  if (convArray && convArray.length > 0 && convArray[0] && convArray[0].mapping) {
    for (const conv of convArray) {
      const nodes = Object.values(conv.mapping || {})
        .filter((n) => n && n.message && n.message.author && n.message.author.role !== 'system')
        .sort((a, b) => (a.message.create_time || 0) - (b.message.create_time || 0));
      const lines = [];
      for (const n of nodes) {
        const role = n.message.author.role;
        const txt = extractMessageText(n.message.content);
        if (txt) lines.push(`${formatRoleLabel(role)}：${txt}`);
      }
      if (lines.length) {
        sections.push(`## ${conv.title || '旧档对话'}\n${lines.join('\n')}`);
      }
    }
    if (sections.length) return sections.join('\n\n');
  }

  // 3) Generic message array: [{role/sender/author, content/text/message}, ...]
  const msgArray = Array.isArray(parsed)
    ? parsed
    : Array.isArray(parsed.messages)
      ? parsed.messages
      : Array.isArray(parsed.data)
        ? parsed.data
        : null;

  if (msgArray && msgArray.length > 0 && typeof msgArray[0] === 'object') {
    const lines = [];
    for (const item of msgArray) {
      if (!item || typeof item !== 'object') continue;
      if (Array.isArray(item.messages)) {
        const subLines = [];
        for (const m of item.messages) {
          const role = m.role || m.sender || m.author || m.name;
          if (String(role || '').toLowerCase() === 'system') continue;
          const txt = extractMessageText(m.content ?? m.text ?? m.message);
          if (txt) subLines.push(`${formatRoleLabel(role)}：${txt}`);
        }
        if (subLines.length) {
          sections.push(`## ${item.title || item.name || '历史对话'}\n${subLines.join('\n')}`);
        }
        continue;
      }
      const role = item.role || item.sender || item.author || item.name;
      if (String(role || '').toLowerCase() === 'system') continue;
      const txt = extractMessageText(item.content ?? item.text ?? item.message);
      if (txt) lines.push(`${formatRoleLabel(role)}：${txt}`);
    }
    if (lines.length) sections.push(lines.join('\n'));
    if (sections.length) return sections.join('\n\n');
  }

  return trimmed;
}

function chunkArchiveText(notebookId, rawText, sourceName = '旧档导入') {
  const chunks = [];
  const prepared = parseArchiveInput(rawText, sourceName);
  const clean = prepared.replace(/\r\n/g, '\n').trim();
  if (!clean) return chunks;

  // Try splitting by Markdown headings or session dividers first, otherwise paragraphs
  const blocks = clean.split(/\n(?=##\s|===|---\s*\n)|\n{2,}/);
  let buffer = '';
  let idx = 0;
  const MAX_CHUNK = 520;
  const baseTs = Date.now();

  const pushChunk = (txt) => {
    const content = txt.trim();
    if (content.length < 20) return;
    idx += 1;
    chunks.push({
      id: `${notebookId}_arch_${baseTs}_${idx}`,
      notebookId,
      sourceName,
      text: content,
      createdAt: baseTs
    });
  };

  for (const block of blocks) {
    const b = block.trim();
    if (!b) continue;
    if ((buffer.length + b.length + 2) <= MAX_CHUNK) {
      buffer = buffer ? `${buffer}\n\n${b}` : b;
    } else {
      if (buffer) pushChunk(buffer);
      if (b.length > MAX_CHUNK * 1.4) {
        // Hard slice oversized paragraph with overlap
        for (let pos = 0; pos < b.length; pos += MAX_CHUNK - 80) {
          pushChunk(b.slice(pos, pos + MAX_CHUNK));
        }
        buffer = '';
      } else {
        buffer = b;
      }
    }
  }
  if (buffer) pushChunk(buffer);
  return chunks;
}

function dedupeArchiveChunks(newChunks, existingChunks = []) {
  const seen = new Set();
  for (const c of existingChunks) {
    const fp = normalizeFingerprint(c && c.text);
    if (fp) seen.add(fp);
  }
  const unique = [];
  let skipped = 0;
  for (const c of newChunks) {
    const fp = normalizeFingerprint(c && c.text);
    if (!fp || seen.has(fp)) {
      skipped += 1;
      continue;
    }
    seen.add(fp);
    unique.push(c);
  }
  return { unique, skipped };
}

function getOrBuildIndex(chunks) {
  const cached = indexCache.get(chunks);
  if (cached) return cached;

  const postings = new Map(); // token -> [{ docIdx, tf }]
  const docLens = new Array(chunks.length);
  const lowerTexts = new Array(chunks.length);
  let totalLen = 0;

  for (let i = 0; i < chunks.length; i++) {
    const text = (chunks[i] && chunks[i].text) || '';
    lowerTexts[i] = text.toLowerCase();
    const tokens = tokenizeForSearch(text);
    docLens[i] = tokens.length || 1;
    totalLen += docLens[i];

    const tfMap = new Map();
    for (const t of tokens) {
      tfMap.set(t, (tfMap.get(t) || 0) + 1);
    }
    for (const [t, tf] of tfMap.entries()) {
      let list = postings.get(t);
      if (!list) {
        list = [];
        postings.set(t, list);
      }
      list.push({ docIdx: i, tf });
    }
  }

  const built = {
    N: chunks.length,
    avgDocLen: chunks.length > 0 ? totalLen / chunks.length : 1,
    postings,
    docLens,
    lowerTexts,
  };
  indexCache.set(chunks, built);
  return built;
}

function retrieveArchiveChunks(query, chunks, topK = 3) {
  if (!query || !chunks || chunks.length === 0) return [];
  const qTokens = tokenizeForSearch(query);
  if (qTokens.length === 0) return [];

  const qSet = Array.from(new Set(qTokens));
  const index = getOrBuildIndex(chunks);
  const { N, avgDocLen, postings, docLens, lowerTexts } = index;

  const k1 = 1.5;
  const b = 0.75;
  const scores = new Map();
  const matchedCounts = new Map();

  for (const t of qSet) {
    const list = postings.get(t);
    if (!list) continue;
    const df = list.length;
    const idf = Math.log(1 + (N - df + 0.5) / (df + 0.5));
    for (let j = 0; j < list.length; j++) {
      const { docIdx, tf } = list[j];
      const norm = 1 - b + b * (docLens[docIdx] / (avgDocLen || 1));
      const bm25 = idf * ((tf * (k1 + 1)) / (tf + k1 * norm));
      scores.set(docIdx, (scores.get(docIdx) || 0) + bm25);
      matchedCounts.set(docIdx, (matchedCounts.get(docIdx) || 0) + 1);
    }
  }

  const cleanQuery = query.trim().toLowerCase();
  const minMatches = qSet.length >= 4 ? 2 : 1;
  const scored = [];

  for (const [docIdx, baseScore] of scores.entries()) {
    const matchedTerms = matchedCounts.get(docIdx) || 0;
    if (matchedTerms < minMatches) continue;
    let finalScore = baseScore;
    if (cleanQuery.length >= 2 && cleanQuery.length <= 24 && lowerTexts[docIdx].includes(cleanQuery)) {
      finalScore *= 1.35;
    }
    if (finalScore > 0.35) {
      scored.push({ chunk: chunks[docIdx], score: finalScore, matchedTerms });
    }
  }

  scored.sort((a, b) => b.score - a.score);
  return scored.slice(0, topK).map((x) => x.chunk);
}

function buildNotebookSystemPrompt(notebook, recalledChunks = [], currentSessionId = null) {
  const parts = [];

  // Layer 1A: Soul & Style (static prefix -> maximizes Prefix Cache hit)
  if (notebook.soulPrompt && notebook.soulPrompt.trim()) {
    parts.push(notebook.soulPrompt.trim());
  } else {
    parts.push('你是一个温暖、真诚、懂情绪且有记忆连贯性的专属陪伴 AI 助手。');
  }

  // Layer 1B: Core Memory (MEMORY.md - static prefix)
  if (notebook.coreMemory && notebook.coreMemory.trim()) {
    parts.push(`\n---\n【核心长期记忆档案 (MEMORY.md)】\n${notebook.coreMemory.trim()}`);
  }

  // Layer 2: Cross-Session Digests (excluding current session to avoid redundancy)
  const digests = (notebook.digests || [])
    .filter((d) => d.sessionId !== currentSessionId && d.summary && d.summary.trim())
    .slice(-12);

  if (digests.length > 0 && notebook.enableCrossSession !== false) {
    const lines = digests.map((d) => `- [${d.dateLabel}] ${d.title ? `(${d.title}) ` : ''}${d.summary.trim()}`);
    parts.push(
      `\n---\n【本笔记本跨会话记忆（你们在最近其他对话里聊过的事）】\n` +
      `请自然地记住以下背景，不要生硬地宣称“根据系统记录”，像老朋友一样自然接话即可：\n` +
      lines.join('\n')
    );
  }

  // Layer 3: Full Archive Instant Recall (dynamic suffix)
  if (recalledChunks && recalledChunks.length > 0) {
    const excerptLines = recalledChunks.map(
      (c, i) => `[回忆片段 ${i + 1}]\n${c.text.trim()}`
    );
    parts.push(
      `\n---\n【自动唤醒的历史对话原话片段】\n` +
      `以下是你和她过去聊过的相关原话片段，供参考细节与情绪（仅在相关时自然融入，切勿编造片段里没有的细节）：\n` +
      excerptLines.join('\n\n')
    );
  }

  return parts.join('\n');
}

window.neonMemory = {
  parseArchiveInput,
  chunkArchiveText,
  dedupeArchiveChunks,
  retrieveArchiveChunks,
  buildNotebookSystemPrompt,
};
