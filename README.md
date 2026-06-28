# RAG Agent · 企业文档知识库问答系统

基于 **Spring Boot 3 + LangChain4j + Vue3** 的检索增强生成（RAG）应用。

用户上传 Word / PDF / TXT 等文档，系统自动解析、分块、向量化入库；之后用户用自然语言提问，系统从已上传文档中检索相关片段，交给大模型生成**有出处、防幻觉**的答案，并以打字机效果流式返回。

---

## 目录

- [核心特性](#核心特性)
- [技术栈](#技术栈)
- [系统架构](#系统架构)
- [项目结构](#项目结构)
- [快速开始](#快速开始)
- [配置说明](#配置说明)
- [API 文档](#api-文档)
- [数据模型](#数据模型)
- [实现细节与设计取舍](#实现细节与设计取舍)
- [常见问题（踩坑记录）](#常见问题踩坑记录)
- [安全提醒](#安全提醒)

---

## 核心特性

- **文档入库**：拖拽上传，后端用 Apache Tika 解析（支持 PDF / Word / PPT / TXT 等），按字符递归分块（默认 500 字 / 50 字重叠），调用 Embedding 模型向量化后存入向量库。
- **RAG 问答**：问题向量化 → 向量库检索 Top-K 相关片段 → 拼接「系统提示 + 多轮历史 + 参考资料」→ 调用大模型生成。
- **流式输出**：后端通过 SSE 逐字推送，前端打字机式渲染。
- **引用溯源**：每条回答附带来源片段（文件名、相似度分数、片段摘要），可折叠查看。
- **防幻觉**：System Prompt 强制「只根据参考资料回答，找不到就明确说找不到」；并用**相似度阈值**（默认 0.6）过滤不相关片段，避免硬凑来源。
- **多轮对话**：会话与消息持久化到 MySQL，支持左侧多会话切换、上下文追问（默认带入最近 10 条历史）。
- **文档管理**：列表查看处理状态 / 切块数 / 大小；删除时同步清理向量库、磁盘文件和数据库记录。

---

## 技术栈

| 层 | 选型 |
|----|------|
| 前端 | Vue 3 + Vite 6 + Vue Router + Element Plus + axios |
| 后端 | Spring Boot 3.4.1（Java 21）+ LangChain4j 1.16.1 |
| 文档解析 | Apache Tika（`langchain4j-document-parser-apache-tika 1.16.1-beta26`） |
| Embedding | 硅基流动 `BAAI/bge-m3`（**1024 维**，OpenAI 兼容接口） |
| 向量库 | Redis Stack（RediSearch 模块）+ `langchain4j-community-redis 1.15.0-beta25` |
| LLM | DeepSeek `deepseek-chat`（OpenAI 兼容接口，流式） |
| 元数据 / 会话 | MySQL 8.0 + Spring Data JPA |
| 部署 | Docker Compose（Redis Stack） |

> Embedding 和 LLM 都走 OpenAI 兼容接口，理论上可替换为任意兼容厂商，只需改 `base-url` / `api-key` / `model`（注意 Embedding 维度要与向量库 `dimension` 一致）。

---

## 系统架构

```
┌─────────────┐   /api (SSE/REST)    ┌──────────────────────────────┐
│  Vue3 前端   │  ───────────────▶   │      Spring Boot 后端         │
│ (5173)      │  ◀───────────────   │           (8080)              │
└─────────────┘                     │                              │
                                    │  Controller                  │
                                    │   ├─ DocumentController       │
                                    │   ├─ ChatController (SSE)     │
                                    │   └─ PingController           │
                                    │  Service                     │
                                    │   ├─ DocumentService         │
                                    │   └─ ChatService             │
                                    └───┬──────────┬──────────┬────┘
                                        │          │          │
                          ┌─────────────▼──┐  ┌────▼─────┐  ┌─▼──────────┐
                          │ 硅基流动 bge-m3 │  │ DeepSeek │  │  MySQL     │
                          │  (Embedding)   │  │  (LLM)   │  │ 文档/会话/  │
                          └─────────────┬──┘  └──────────┘  │  消息       │
                                        │                   └────────────┘
                                ┌───────▼────────┐
                                │  Redis Stack   │
                                │  (RediSearch)  │
                                │   向量检索      │
                                └────────────────┘
```

**文档入库流程**：上传 → 存磁盘 → 落 `PROCESSING` 记录 → Tika 解析 → 递归分块 → 向量化 → 存 Redis → 更新为 `COMPLETED`（失败则 `FAILED` 并记录错误）。

**问答流程**：新建/复用会话 → 取历史并落当前问题 → 问题向量化检索 Top-K → 拼 Prompt → DeepSeek 流式生成 → SSE 推送（`meta` → `sources` → `token*` → `done`）→ 回答落库。

---

## 项目结构

```
RAG Agent/
├── docker-compose.yml              # Redis Stack（向量库），宿主机 6380
├── pom.xml                         # Maven 依赖（含 jedis 版本覆盖）
├── PLAN.md                         # 开发计划与阶段记录
├── src/main/
│   ├── java/com/ragagent/
│   │   ├── RagAgentApplication.java
│   │   ├── config/
│   │   │   └── LangChain4jConfig.java   # Embedding / Chat / 向量库三大 Bean
│   │   ├── controller/
│   │   │   ├── ChatController.java       # /api/chat（SSE 问答、会话、消息）
│   │   │   ├── DocumentController.java   # /api/documents（上传、列表、删除）
│   │   │   └── PingController.java       # /api/ping（链路连通性自检）
│   │   ├── service/
│   │   │   ├── ChatService.java          # RAG 检索 + 流式生成 + 落库
│   │   │   └── DocumentService.java      # 解析 → 分块 → 向量化 → 入库
│   │   ├── entity/                       # JPA 实体：Document/Conversation/Message + 枚举
│   │   └── repository/                   # Spring Data JPA Repository
│   └── resources/
│       └── application.yml.example       # 配置模板（复制为 application.yml 填真实值）
└── frontend/
    ├── vite.config.js              # 端口 5173，/api 代理到 8080
    ├── package.json
    └── src/
        ├── main.js / App.vue / router.js / api.js
        └── views/
            ├── ChatView.vue        # 多会话 + 流式问答 + 引用展示
            └── DocumentsView.vue   # 拖拽上传 + 文档列表
```

---

## 快速开始

### 0. 前置依赖

- JDK 21、Maven 3.9+
- Node.js 18+（前端）
- Docker（运行 Redis Stack）
- 本机 MySQL 8.0
- 两个 API Key：
  - [硅基流动](https://siliconflow.cn/)（Embedding，`bge-m3`）
  - [DeepSeek](https://platform.deepseek.com/)（Chat，`deepseek-chat`）

### 1. 启动向量库（Redis Stack）

```bash
docker compose up -d
```

> 宿主机映射端口为 **6380**（容器内仍是 6379），因为 6379 常被本地普通 Redis 占用，而普通 Redis **没有 RediSearch 模块、不能做向量检索**。RedisInsight 可视化界面在 `http://localhost:8001`。

### 2. 准备 MySQL

确保本机 MySQL 已启动（默认 `localhost:3306`），创建数据库：

```sql
CREATE DATABASE rag_agent CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

表结构由 JPA `ddl-auto: update` 自动创建，无需手动建表。

### 3. 配置后端

复制配置模板并填入真实值（见 [配置说明](#配置说明)）：

```bash
cp src/main/resources/application.yml.example src/main/resources/application.yml
```

> `application.yml` 含真实 Key，已在 `.gitignore` 中，**不会被提交**。

也可不写进文件，改用环境变量注入 Key：

```bash
export SILICONFLOW_API_KEY=sk-xxxx
export DEEPSEEK_API_KEY=sk-xxxx
```

### 4. 启动后端

```bash
mvn spring-boot:run
```

后端启动在 `http://localhost:8080`。可访问自检接口确认链路通畅：

```bash
curl "http://localhost:8080/api/ping/embedding"   # 返回向量维度（应为 1024）
curl "http://localhost:8080/api/ping/chat"        # 返回模型一句话回答
```

### 5. 启动前端

```bash
cd frontend
npm install
npm run dev
```

浏览器打开 `http://localhost:5173`，先在「文档」页上传文档，再到「对话」页提问。

---

## 配置说明

`application.yml.example` 提供了基础模板，但代码中还读取了几个**未包含在模板里的配置项**。以下为完整配置（请补齐后使用）：

```yaml
server:
  port: 8080

spring:
  datasource:
    url: jdbc:mysql://localhost:3306/rag_agent?useSSL=false&serverTimezone=Asia/Shanghai&characterEncoding=utf8&allowPublicKeyRetrieval=true
    username: root
    password: "你的MySQL密码"
  jpa:
    hibernate:
      ddl-auto: update          # 自动建表/更新表结构
    open-in-view: false
  servlet:
    multipart:
      max-file-size: 50MB       # 单文件上限
      max-request-size: 50MB

rag:
  # —— Embedding：硅基流动 ——
  siliconflow:
    api-key: ${SILICONFLOW_API_KEY:你的硅基流动Key}
    base-url: https://api.siliconflow.cn/v1
    embedding-model: BAAI/bge-m3
  # —— LLM：DeepSeek ——
  deepseek:
    api-key: ${DEEPSEEK_API_KEY:你的DeepSeekKey}
    base-url: https://api.deepseek.com
    chat-model: deepseek-chat
  # —— 向量库：Redis Stack ——
  vector:
    host: localhost
    port: 6380                  # 对应 docker-compose 映射端口
    dimension: 1024             # 必须与 bge-m3 维度一致
    index-name: rag-embeddings
  # —— 以下为代码使用、模板缺失，需手动补齐 ——
  upload:
    dir: ./uploads              # 上传文件落盘目录（必填，无默认值）
  chunk:
    size: 500                   # 分块字符数（必填，无默认值）
    overlap: 50                 # 块间重叠字符数（必填，无默认值）
  retrieve:
    top-k: 4                    # 检索返回片段数（默认 4）
    history-limit: 10           # 带入 Prompt 的历史消息上限（默认 10）
    min-score: 0.6              # 相似度阈值，低于此分数视为不相关（默认 0.6）
```

> ⚠️ **务必补齐 `rag.upload.dir`、`rag.chunk.size`、`rag.chunk.overlap`**：它们在代码中以 `@Value` 注入且**没有默认值**，缺失会导致启动失败。`top-k` / `history-limit` / `min-score` 有默认值，可不填。
>
> ⚠️ 模板里 `vector.port` 与 `data.redis.port` 写的是 6379，若按本文用 Docker 映射的 6380，请相应改成 **6380**。

| 配置项 | 含义 | 默认 |
|--------|------|------|
| `rag.chunk.size` / `overlap` | 文档分块大小 / 重叠 | 必填（建议 500 / 50） |
| `rag.retrieve.top-k` | 每次问答检索的片段数 | 4 |
| `rag.retrieve.history-limit` | 多轮对话带入的历史条数 | 10 |
| `rag.retrieve.min-score` | 相似度下限，过滤不相关片段 | 0.6 |
| `rag.vector.dimension` | 向量维度，须与 Embedding 模型一致 | 1024 |

---

## API 文档

所有接口前缀 `/api`，前端通过 Vite 代理转发到 `8080`。

### 文档管理 `/api/documents`

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/documents/upload` | 上传并入库文档，表单字段 `file`（multipart） |
| `GET` | `/api/documents` | 列出所有文档（含状态、切块数、大小） |
| `DELETE` | `/api/documents/{id}` | 删除文档（同步清理向量库 + 磁盘 + 数据库） |

上传响应示例：

```json
{
  "id": 1,
  "fileName": "员工手册.pdf",
  "contentType": "application/pdf",
  "fileSize": 102400,
  "status": "COMPLETED",
  "chunkCount": 12,
  "errorMessage": null,
  "createdAt": "2026-06-28T10:00:00"
}
```

### 问答 `/api/chat`

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/chat` | 提问，**SSE 流式**返回（`text/event-stream`） |
| `GET` | `/api/chat/conversations` | 会话列表（按更新时间倒序） |
| `GET` | `/api/chat/conversations/{id}/messages` | 某会话的历史消息 |

**提问请求体**：

```json
{ "conversationId": null, "question": "年假有几天？" }
```

> `conversationId` 传 `null` 则新建会话（自动用问题前 20 字作标题）；传已有 id 则在该会话续聊。

**SSE 事件序列**：

| 事件 `name` | data 内容 | 说明 |
|-------------|-----------|------|
| `meta` | `{conversationId, title}` | 会话信息，前端据此续聊 |
| `sources` | `[{documentId, fileName, score, snippet}]` | 引用来源 |
| `token` | `{text}` | 答案文本片段（多次推送） |
| `done` | `{}` | 生成结束 |
| `error` | `{message}` | 出错信息 |

### 连通性自检 `/api/ping`

| 方法 | 路径 | 说明 |
|------|------|------|
| `GET` | `/api/ping/embedding?text=...` | 验证 Embedding，返回向量维度与前 5 位 |
| `GET` | `/api/ping/chat?q=...` | 验证 LLM，返回一句话回答 |

> Windows 下用 curl 测试中文问答时，需将请求体存为 UTF-8 文件并用 `--data-binary @file`，直接 `-d` 会按 GBK 编码导致 `Invalid UTF-8`。

---

## 数据模型

MySQL 三张表（由 JPA 自动建表）：

- **document**：文档元数据。`status` 枚举为 `PROCESSING` / `COMPLETED` / `FAILED`，含 `chunkCount`（切块数）、`storedPath`（磁盘路径）、`errorMessage`（失败原因）。
- **conversation**：会话，含 `title`、`createdAt`、`updatedAt`。
- **message**：消息。`role` 枚举为 `USER` / `ASSISTANT`；助手消息的 `sources` 字段以 JSON 字符串保存引用来源。

向量数据存于 Redis Stack 的 RediSearch 索引（`rag-embeddings`），每个向量携带 `documentId`、`fileName` 元数据，用于检索溯源和按文档删除。

---

## 实现细节与设计取舍

- **三大核心 Bean**（`LangChain4jConfig`）：`EmbeddingModel`（硅基流动）、`ChatModel` + `StreamingChatModel`（DeepSeek）、`EmbeddingStore`（Redis）。向量库声明 `metadataKeys=["documentId","fileName"]` 以支持检索溯源与删除过滤。
- **同步入库**：当前文档上传是同步处理（解析→向量化→存储一气呵成），逻辑清晰；大文件场景后续可改异步 + 进度反馈。
- **防幻觉双保险**：① System Prompt 约束「只依据参考资料、找不到就直说」；② `min-score` 相似度阈值过滤，宁可少给来源也不硬凑 Top-K。
- **多轮上下文**：取历史时**先取再落当前问题**，避免把当前问题重复带入；带入历史按 `history-limit` 截断防止 token 超长。
- **流式实现**：`EventSource` 不支持 POST，前端用 `fetch` 读取 `ReadableStream` 手动解析 SSE（见 `frontend/src/api.js`）。
- **删除幂等**：删除文档时即使向量或磁盘文件已不存在（如 `FAILED` 文档），也不影响数据库记录删除。

---


