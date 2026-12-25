<p align="center">
  <img src="assets/brand/parrotbox-icon.png" width="128" alt="ParrotBox 图标" />
</p>

<h1 align="center">ParrotBox</h1>

<p align="center">
  <strong>把一段文字，变成带封面图和朗读的分享页。</strong>
</p>

<p align="center">
  <a href="https://parrotbox.jianyutan.com/p/MZme_YVSvd0zZ2WwkimU1w">示例页面</a> ·
  <a href="#5-分钟开始使用">快速开始</a> ·
  <a href="#接入-bubblepilot">接入 BubblePilot</a> ·
  <a href="#接口">接口</a>
</p>

<p align="center">
  <a href="https://github.com/shigella520/ParrotBox/actions/workflows/ci.yml"><img src="https://github.com/shigella520/ParrotBox/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-yellow.svg" alt="MIT License" /></a>
  <a href="https://openjdk.org/projects/jdk/17/"><img src="https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white" alt="Java 17" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot 3.3" /></a>
  <img src="https://img.shields.io/badge/MCP-Streamable_HTTP-0A84FF" alt="MCP Streamable HTTP" />
</p>

ParrotBox 是一个小而独立的分享服务。AI 应用或任何程序把一段 Markdown（周报、群聊总结、读书笔记……）交给它，它自动配一张封面图、生成朗读音频，返回一个公开链接。链接发到 iMessage、微信等聊天软件里，会显示带封面的预览卡片。

- **一个链接就够**：标题、封面、朗读播放器和排版好的正文都在一个页面里，手机上直接看、直接听。
- **后台生成，不用等**：创建后立刻拿到链接；封面和朗读生成好后，已经打开的页面会自动补上。
- **给 AI 用的接口**：提供 MCP 工具，[BubblePilot](https://github.com/shigella520/BubblePilot) 这类 AI 应用可以直接调用；不走 MCP 的程序用 HTTP 接口，功能相同。
- **服务商可替换**：封面和朗读都按“渠道”配置，可以配多个渠道并设定先后顺序，前一个失败自动改用下一个。封面用 OpenAI Images 兼容接口；朗读支持 OpenAI 语音兼容接口、小米 MiMo TTS、阿里百炼 Qwen-TTS 和阿里百炼 Qwen-Audio 3.1。
- **可管可撤**：每个调用方一个密钥、只能管理自己的页面；页面可以撤下、重新生成、设置有效期，并且不会被搜索引擎收录。
- **公开主页**：首页一屏介绍项目，并展示分享页总数、近 7 天新增、累计访问、接入的应用数和最近 30 天的新建趋势。只有汇总数字，不会露出任何页面的标题或链接。

配图、朗读和分享页的做法来自 [LinkPeek](https://github.com/shigella520/LinkPeek) 的“分享总结”，ParrotBox 把它独立出来，让更多应用可以用。

## 使用预览

<p align="center">
  <img src="assets/preview/share-page-desktop.png" width="68%" alt="ParrotBox 分享页（电脑）" />
  <img src="assets/preview/share-page-phone.png" width="24%" alt="ParrotBox 分享页（手机）" />
</p>

<p align="center">同一个分享页在电脑和手机上的样子：封面按内容自动生成，朗读可以拖动进度、记住播放位置。</p>

### 如何工作

1. 调用方通过 MCP 工具 `create_share_page` 或 `POST /api/v1/pages` 提交标题和 Markdown 正文。
2. ParrotBox 立即返回分享链接，同时在后台按提示词模板生成封面（按服务商返回的原图尺寸保存、不裁切，只重新编码去掉原图元数据；页面的 `og:image:width/height` 填真实尺寸），并把标题和正文转成纯文本合成朗读。
3. 打开链接的人先看到正文；封面和音频生成完成后，页面自动补上，不需要刷新。
4. 调用方可以设置 `wait_seconds` 等生成完成再发链接，这样聊天软件抓取的预览卡片就带上了封面。

## 5 分钟开始使用

### 前置条件

- Docker，或 Java 17。
- 一个 OpenAI Images 兼容的生图接口（生成封面用）。
- 至少一个语音服务（生成朗读用）：OpenAI `/v1/audio/speech` 兼容接口、小米 MiMo TTS，或阿里百炼的 Qwen-TTS / Qwen-Audio 3.1。

两个都没有也能运行：页面照常生成，只是没有封面和朗读，此时显示默认预览图，并可用浏览器自带的朗读。

### 1. 启动 ParrotBox

```sh
docker run -d --name parrotbox \
  -p 8080:8080 \
  -e BASE_URL=http://localhost:8080 \
  -e ADMIN_PASSWORD=换成一个足够长的随机密码 \
  -v parrotbox-data:/data \
  ghcr.io/shigella520/parrotbox:dev
```

`BASE_URL` 是对外访问的地址，分享链接和预览卡片里的图片地址都用它；部署到公网时改成你的域名。数据库和生成的文件都在 `parrotbox-data` 卷里。容器以 UID 1000 运行，如果改成挂载宿主机目录，需要先让这个目录对 UID 1000 可写。

### 2. 配置封面和朗读

打开 `http://localhost:8080/admin/`，用 `ADMIN_PASSWORD` 登录：

- **封面图**：在“封面图”页添加渠道，每个渠道只填接口地址、API Key 和模型，可以先点“生成测试图”确认可用。渠道按从上到下的顺序使用，第一个启用的渠道失败（例如额度用完返回 429）时依次改用下一个。下方的“公共设置”所有渠道共用：总开关、尺寸、质量、格式、超时、默认风格和提示词模板。升级前配置的那一个生图接口会自动显示为“默认渠道”，不用重新填写。尺寸建议用 1536×1024（横版 3:2；旧设置里的 `auto` 会按 1536×1024 请求），格式建议用 JPG（默认，质量 0.9，比 PNG 小很多，聊天软件抓预览更快）。
- **朗读**：在“朗读”页添加渠道，选择服务类型后会自动填好接口地址、路径和模型，再填 Key 和音色，可以先点“试听”。渠道按从上到下的顺序使用：第一个启用的渠道负责朗读，它失败时依次改用下一个启用的渠道。
  - 阿里百炼有两种类型，用同一个百炼 API Key：**Qwen-TTS**（`qwen3-tts-flash`，音色如 `Rocky`、`Kiki`，“风格”一栏填 `language_type`，默认 `Chinese`）和 **Qwen-Audio 3.1**（`qwen-audio-3.1-tts-flash`，也可填 `qwen-audio-3.1-tts-plus`；“风格”一栏填方言提示，粤语填 `zh-yue`，留空按普通话）。Qwen-Audio 的粤语要用支持方言的音色：`xunanchuan_v3.1`（许南川，男）、`longanhuan_v3.1`、`longanlingxin_v3.1`、`longanfengyue_v3.1`（女）。

### 3. 新建调用方

在“调用方”里新建一个调用方，拿到访问密钥。密钥只显示一次，ParrotBox 只保存它的哈希。

### 4. 创建第一个分享页

```sh
curl -s http://localhost:8080/api/v1/pages \
  -H "Authorization: Bearer <调用方密钥>" \
  -H "Content-Type: application/json" \
  -d '{"title": "本周小结", "subtitle": "三件值得记下的事", "markdown": "## 要点\n\n- 第一件事\n- 第二件事", "wait_seconds": 60}'
```

返回结果里的 `url` 就是分享链接。

## 接入 BubblePilot

`bubblepilot-plugin/` 是现成的 BubblePilot 插件包，包含 MCP 连接配置和一份技能说明（告诉模型什么时候调用、如何等封面生成完再发链接）。

1. 在 ParrotBox 后台新建一个调用方，拿到密钥。
2. 在 BubblePilot 插件管理里从 Git 导入本仓库的 `bubblepilot-plugin` 目录。
3. 连接填写 ParrotBox 的 `/mcp` 地址，认证选 Bearer、填入密钥。ParrotBox 在局域网时打开“允许内网地址”；想让模型等封面生成完再发链接，把调用超时调到 180 秒。
4. 批准工具，在工作流的 AI 节点里勾选这个插件并发布。

工具定义里带有 BubblePilot 的排序标记：`revoke_share_page`、`regenerate_share_page` 声明了 `_meta["bubblepilot/ordering"] = "chat"`，会等同一聊天里更早的请求结束后才执行；`get_share_page`、`list_share_pages` 带 MCP 标准的 `readOnlyHint`，可以并行。从插件 0.1.0 升级到 0.2.0 后，这两个改动类工具会在 BubblePilot 下次同步时进入“待复核”，管理员批准后生效。

其他支持 Streamable HTTP 的 MCP 客户端也可以用同样的地址和密钥接入。

## 接口

### MCP

`POST /mcp`，Streamable HTTP（无状态，直接返回 JSON），鉴权 `Authorization: Bearer <调用方密钥>`。

| 工具 | 作用 |
| --- | --- |
| `create_share_page` | 创建分享页。`title`、`markdown` 必填；可选 `subtitle`、`source_name`、`source_url`、`image_style`、`cover`、`narration`、`expires_in_days`（0 为永久）、`wait_seconds`（0–170） |
| `get_share_page` | 查询状态。`id` 可以是页面 id 或完整链接，可选 `wait_seconds` |
| `list_share_pages` | 列出自己创建的页面，可选 `status`（active / revoked / expired）、`limit` |
| `regenerate_share_page` | 重新生成封面和/或朗读，链接不变，新的生成好之前继续显示旧的 |
| `revoke_share_page` | 撤下页面，链接立即失效 |

返回结构（MCP 的 `structuredContent` 与 HTTP 接口相同）：

```json
{
  "id": "g62UZczrTKZz2DXY4JwBVQ",
  "url": "https://parrotbox.example.com/p/g62UZczrTKZz2DXY4JwBVQ",
  "title": "家庭群周报",
  "status": "active",
  "ready": false,
  "cover": { "status": "generating" },
  "narration": { "status": "ready", "url": "https://parrotbox.example.com/p/g62UZczrTKZz2DXY4JwBVQ/audio.mp3?v=1" },
  "created_at": "2026-11-28T03:16:00Z",
  "expires_at": null
}
```

封面和朗读的 `status`：`pending`、`generating`、`ready`、`failed`（附 `error`）、`skipped`（未请求或服务端未启用，附 `reason`）。

### HTTP

鉴权同样是 `Authorization: Bearer <调用方密钥>`，字段与 MCP 相同（snake_case）。

| 方法与路径 | 作用 |
| --- | --- |
| `POST /api/v1/pages` | 创建，返回 201 |
| `GET /api/v1/pages?status=&limit=&offset=` | 列出自己创建的页面 |
| `GET /api/v1/pages/{id}?wait_seconds=` | 查询 |
| `POST /api/v1/pages/{id}/regenerate` | 重新生成，body 可带 `cover`、`narration` |
| `POST /api/v1/pages/{id}/revoke` | 撤下 |
| `DELETE /api/v1/pages/{id}` | 永久删除（含文件） |

错误返回 `{"error": "invalid_argument" | "not_found" | "conflict" | "unauthorized", "message": "..."}`。

部署在 Cloudflare 之后时注意两点：Cloudflare 会掐断超过 100 秒的响应，所以 `wait_seconds` 不要超过 90；它的浏览器完整性检查会拦截 Python 默认的 `Python-urllib` User-Agent（错误码 1010），请求时带上自己的 User-Agent。局域网直连没有这两个限制。

## 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `BASE_URL` | `http://localhost:8080` | 对外地址，用于分享链接和 Open Graph |
| `PORT` | `8080` | 监听端口 |
| `DATA_DIR` | `./data` | SQLite 数据库和生成的文件 |
| `ADMIN_PASSWORD` | 空 | 管理后台密码，为空时关闭后台 |
| `ADMIN_COOKIE_SECURE` | `auto` | `BASE_URL` 是 https 时自动给登录 Cookie 加 Secure |
| `WORKER_THREADS` | `3` | 同时进行的生成任务数 |
| `MP3_ENCODER` | `lame` | 把 WAV 朗读转成 MP3 的编码器命令，Docker 镜像已内置；留空则保留 WAV |
| `MP3_BITRATE` | `64` | 转码后的 MP3 码率（kbps，32–320） |
| `LOG_LEVEL` | `INFO` | 日志级别 |

封面和朗读的服务商（地址、Key、模型、音色等）、默认有效期都在管理后台配置，保存在数据库里；API Key 不会出现在任何接口响应里。

## 部署与发布

- **镜像**：`ghcr.io/shigella520/parrotbox`。
  - `:dev`：在 `dev` 分支手动触发 `Publish Dev Image` 工作流发布，测试通过后推送 `:dev` 和 `:sha-<提交>`。
  - `:<版本号>` 和 `:latest`：推送 `v*.*.*` 标签时由 `CI` 工作流发布。
- **CI**：推送到 `main`、`dev` 和 PR 时自动运行测试并构建镜像（不推送）。
- **Compose 示例**：`deploy/compose.yaml` 是在 NAS（Dockge）上使用 macvlan 网络的栈文件，真实值放在栈的 `.env` 里，参考 `deploy/.env.example`。
- **反向代理**：只需要把域名转发到容器的 8080 端口；如果用了 Cloudflare，注意上面提到的 100 秒限制。

## 本地开发

```sh
ADMIN_PASSWORD=local-dev ./mvnw spring-boot:run   # 打开 http://localhost:8080/admin/

./mvnw -B verify                    # Java 测试
node --test src/test/js/*.test.mjs  # 前端脚本测试
```

技术栈是 Java 17、Spring Boot 3、SQLite 和不需要构建的原生前端脚本。测试使用临时数据目录和本地模拟的生图、语音服务，不会调用真实接口。开发约定见 [AGENTS.md](AGENTS.md)。

## 已知限制

- OpenAI 兼容接口和小米 MiMo 是整篇一次合成；阿里百炼会按句子拆段、逐段合成后拼成一段音频：Qwen-TTS 单次最多 600 字，每段不超过 500 字；Qwen-Audio 合成较慢（实测约 30 秒一千字），每段不超过 1000 字，免得单次请求超时。分段是依次合成的，长文总耗时会比较长（两千字约一分钟）。超过各渠道“最多朗读字数”的部分不朗读，结果里会标记 `truncated`。
- 阿里百炼（两种类型都按 WAV 请求）和小米 MiMo 返回的是 WAV，ParrotBox 会用 `lame` 转成 64 kbps 的 MP3 再保存：一千字左右的粤语朗读约 3 分钟，WAV 约 10 MB，转码后约 1.6 MB，在 Intel N100 上转码约 2 秒。没有 `lame`（例如不用 Docker 直接运行）或转码失败时保留 WAV，朗读照常可用。
- 生成任务不跨重启：服务重启时正在生成的封面或朗读会标为失败，可在后台重新生成。
- 管理后台的登录状态保存在内存里，重启后需要重新登录。
- 只生成一张封面图，正文里不插图。
- 封面按 iMessage 的预览方式设计：iMessage 按原图比例完整显示，所以不裁成 1200×630。会把预览图裁成 1.91:1 的平台（如 X、Facebook）会裁掉 3:2 封面的上下边缘。

## 许可证

ParrotBox 使用 [MIT License](LICENSE) 开源，可自由使用、修改、分发和商用，但需保留原始版权声明和许可证文本。

## 友情链接

<p align="center">
  <a href="https://linux.do" target="_blank">
    <img src="https://img.shields.io/badge/LINUX-DO-FFB003?style=for-the-badge&logo=linux&logoColor=white" alt="LINUX DO" />
  </a>
</p>
