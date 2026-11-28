<p align="center">
  <img src="assets/brand/parrotbox-icon.png" width="128" alt="ParrotBox 图标" />
</p>

<h1 align="center">ParrotBox</h1>

Turn text into shareable pages with AI images and narration, exposed via MCP and HTTP.

ParrotBox 把一段 Markdown 文字（周报、群聊总结、读书笔记……）变成一个公开分享页：自动配一张封面图、生成朗读音频，返回一个链接。链接发到 iMessage、微信等聊天软件里会显示带封面的预览卡片。

它是一个独立的小服务，供 [BubblePilot](https://github.com/shigella520/BubblePilot) 这类 AI 应用通过 MCP 调用，也可以被任何程序通过 HTTP 调用。配图、朗读和分享页的做法来自 [LinkPeek](https://github.com/shigella520/LinkPeek) 的“分享总结”。

## 功能

- **分享页** `/p/{id}`：标题、副标题、来源、封面、朗读播放器（支持拖动进度、记住播放位置）、正文。没有朗读音频时可以用浏览器自带的朗读。带完整的 Open Graph 标签，禁止搜索引擎收录。
- **后台生成**：创建后立即返回链接，封面和朗读在后台生成；打开着的页面会在生成完成后自动补上，无需刷新。调用方可以设置 `wait_seconds`，等生成完成再拿结果。
- **封面**：OpenAI Images 兼容接口，按提示词模板（标题、副标题、正文摘要、风格）生成，统一裁成 1200×630，重新编码时去掉原图元数据。
- **朗读**：OpenAI `/v1/audio/speech` 兼容接口或小米 MiMo TTS。标题、副标题和正文转成纯文本后整篇合成（代码块不朗读，超过字数上限时在句号处截断）。
- **管理**：撤下（可恢复）、永久删除、重新生成封面或朗读（链接不变，新的生成好之前继续显示旧的）、设置有效期。
- **调用方**：每个调用方一个访问密钥（只保存哈希），只能看到和管理自己创建的页面，可随时停用。
- **管理后台** `/admin/`：分享页列表与详情、调用方密钥、封面和朗读的服务商配置（含测试按钮）、默认有效期。

## 接口

### MCP

`POST /mcp`，Streamable HTTP（无状态，直接返回 JSON），鉴权 `Authorization: Bearer <调用方密钥>`。

| 工具 | 作用 |
| --- | --- |
| `create_share_page` | `title`、`markdown` 必填；可选 `subtitle`、`source_name`、`source_url`、`image_style`、`cover`、`narration`、`expires_in_days`（0 为永久）、`wait_seconds`（0–170） |
| `get_share_page` | `id`（页面 id 或完整链接），可选 `wait_seconds` |
| `list_share_pages` | 可选 `status`（active / revoked / expired）、`limit` |
| `regenerate_share_page` | `id`，可选 `cover`、`narration`（默认都为 true） |
| `revoke_share_page` | `id` |

返回结构（`structuredContent`，HTTP 接口相同）：

```json
{
  "id": "g62UZczrTKZz2DXY4JwBVQ",
  "url": "https://parrotbox.example.com/p/g62UZczrTKZz2DXY4JwBVQ",
  "title": "家庭群周报",
  "status": "active",
  "ready": false,
  "cover": { "status": "generating" },
  "narration": { "status": "ready", "url": "https://.../audio.mp3?v=1" },
  "created_at": "2026-11-28T03:16:00Z",
  "expires_at": null
}
```

封面和朗读的 `status`：`pending`、`generating`、`ready`、`failed`（附 `error`）、`skipped`（未请求或服务端未启用，附 `reason`）。

### HTTP

同样用 `Authorization: Bearer <调用方密钥>`，字段与 MCP 相同（snake_case）。

| 方法与路径 | 作用 |
| --- | --- |
| `POST /api/v1/pages` | 创建，返回 201 |
| `GET /api/v1/pages?status=&limit=&offset=` | 列出自己创建的页面 |
| `GET /api/v1/pages/{id}?wait_seconds=` | 查询 |
| `POST /api/v1/pages/{id}/regenerate` | 重新生成，body 可带 `cover`、`narration` |
| `POST /api/v1/pages/{id}/revoke` | 撤下 |
| `DELETE /api/v1/pages/{id}` | 永久删除（含文件） |

错误返回 `{"error": "invalid_argument" | "not_found" | "conflict" | "unauthorized", "message": "..."}`。

通过公网地址（经过 Cloudflare）调用时注意两点：Cloudflare 会掐断超过 100 秒的响应，所以 `wait_seconds` 不要超过 90；Cloudflare 的浏览器完整性检查会拦截 Python 默认的 `Python-urllib` User-Agent（错误码 1010），请求时带上自己的 User-Agent。局域网直连没有这两个限制。

## 运行

```sh
ADMIN_PASSWORD=change-me ./mvnw spring-boot:run
# 打开 http://localhost:8080/admin/
```

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `BASE_URL` | `http://localhost:8080` | 对外地址，用于分享链接和 Open Graph |
| `PORT` | `8080` | 监听端口 |
| `DATA_DIR` | `./data` | SQLite 数据库和生成的文件 |
| `ADMIN_PASSWORD` | 空 | 管理后台密码，空则关闭后台 |
| `ADMIN_COOKIE_SECURE` | `auto` | `BASE_URL` 是 https 时自动加 Secure |
| `WORKER_THREADS` | `3` | 同时进行的生成任务数 |

服务商（地址、Key、模型、音色等）都在管理后台配置，保存在数据库里，不需要环境变量。

### 部署

镜像发布与 BubblePilot、MindTrain 相同：

- `CI`：推送到 `main`、`dev` 和 PR 时自动运行测试并构建镜像（不推送）；推送 `v*.*.*` 标签时把 `ghcr.io/shigella520/parrotbox:<版本号>` 和 `:latest` 推到 GHCR。
- `Publish Dev Image`：只能在 `dev` 分支手动触发（`gh workflow run publish-dev-image.yml --ref dev`），测试通过后推送 `:dev` 和 `:sha-<提交>`。NAS 上的 `parrotbox-dev` 用的是 `:dev`。`deploy/compose.yaml` 是 NAS（Dockge）上的栈文件，真实值放在栈的 `.env` 里，参考 `deploy/.env.example`。容器以 UID 1000 运行，`data/` 目录需要它可写。

### 接入 BubblePilot

`bubblepilot-plugin/` 是插件包（`plugin.json`、`mcp.json`、技能说明）。在 ParrotBox 后台新建一个调用方拿到密钥，在 BubblePilot 插件管理导入这个目录，`PARROTBOX_MCP_TOKEN` 填 `Bearer <密钥>`。BubblePilot 与 ParrotBox 在同一局域网时需要在连接上允许内网地址；想让模型等封面生成完再发链接，把连接的调用超时调到 180 秒。

## 开发

```sh
./mvnw -B verify
node --test src/test/js/*.test.mjs
```

测试使用临时数据目录和本地模拟的生图、语音服务，不会调用真实接口。

## 已知限制

- 朗读是整篇一次合成，没有分段拼接；很长的正文受服务商单次输入上限影响，超过“最多朗读字数”的部分不朗读，结果里会标记 `truncated`。
- 生成任务不跨重启：服务重启时正在生成的封面或朗读会标为失败，可在后台重新生成。
- 管理后台登录状态保存在内存里，重启后需要重新登录。
- 只做一张封面图，正文里不插图。

## License

MIT
