# NeonChat-iOS (PWA 特化版 · 笔记本跨会话记忆)

专为 iOS（同时 100% 兼容 Android 与桌面浏览器）打造的纯前端 PWA 版 NeonChat。无需苹果开发者账号、永不掉签、数据全存本地 IndexedDB。

## 核心特性（v1.1 调优版）
1. **三层笔记本记忆（复刻 Gemini App 笔记本体验）**
   - **灵魂层**：独立保存对话风格说明书 + 黄金 Few-Shot 示例。
   - **核心记忆层**：常驻 `MEMORY.md`，固定在系统提示词前半段以最大化命中前缀缓存。
   - **跨会话记忆本**：切走/新开对话、切后台锁屏或点击右上角 📝 自动凝练摘要（内置并发防重锁），同笔记本内所有新对话共享记忆。
   - **全量旧档库（IndexedDB + 倒排索引 BM25）**：支持 `.txt` / `.md` 以及 OpenAI/ChatGPT `conversations.json` 等常见聊天记录 JSON 智能解析与自动去重，万段旧档毫秒级唤醒原话片段。
2. **iOS 原生级 PWA 适配与安全迁移**
   - 配备高清 `180×180` / `192×192` / `512×512` PNG 图标，Safari「添加到主屏幕」图标清晰不白块；内置 `visualViewport` 软键盘自适应防遮挡。
   - 支持**一键测试 API 连通性**、可配置上下文窗口（8~60 条）、对话重命名、单条消息编辑重发与删除。
   - **一键整包迁移（可勾选是否含 API Key）**：在安卓/电脑配好后一键导出 `.json`，iPhone 端导入即开箱即用。

## 快速上线（GitHub Pages）
1. 将本目录推送到你仓库的 `ios-pwa` 分支（或单独建一个仓库）。
2. 打开 GitHub 仓库 → **Settings → Pages** → Source 选 **GitHub Actions**（或选 `ios-pwa` 分支根目录）。
3. 拿到 `https://<你的用户名>.github.io/<仓库名>/` 链接：
   - **Android 测试**：Chrome / Edge 打开链接即可测试，点菜单「添加到主屏幕」可体验全屏 PWA。
   - **iPhone 安装**：Safari 打开链接 → 底部「分享」→「添加到主屏幕」，桌面即出现独立图标，全屏运行无地址栏。

## 跨域（CORS）说明
如果浏览器直连高校 MaaS 接口报 `Failed to fetch`（CORS 限制），可将自带的 `cloudflare-worker-proxy.js` 粘贴到免费的 Cloudflare Workers 部署，然后把 Worker 地址填进设置里的「CORS 代理前缀」即可秒通。
