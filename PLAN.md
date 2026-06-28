# RAG Agent 项目计划

## 项目目标
用户上传 Word/PDF 文档，系统解析入库，用户提问后基于已上传文档内容回答（RAG）。

## 技术栈
| 层 | 选型 |
|----|------|
| 前端 | Vue3 |
| 后端 | Spring Boot 3.4.1 + LangChain4j 1.16.1 |
| 文档解析 | Apache Tika（langchain4j-document-parser-apache-tika 1.16.1-beta26） |
| Embedding | 硅基流动 BAAI/bge-m3（**1024 维**，OpenAI 兼容接口） |
| 向量库 | Redis（redis-stack，RediSearch；community-redis 1.15.0-beta25） |
| LLM | DeepSeek（deepseek-chat，OpenAI 兼容接口） |
| 元数据/会话 | MySQL 8.0 |
| 缓存 | Redis |

## 本地环境与端口（重要）
- **MySQL**：用本机已装的 MySQL 8.0，`localhost:3306`，root/123456，库 `rag_agent`（不走 Docker，本地已占用 3306）。
- **Redis**：Docker redis-stack，**宿主机端口 6380**（6379 被本地另一个普通 Redis 占用，且本地 Redis 无 RediSearch 不可用）。
- 应用端口 8080。
- 启动 Redis：`docker compose up -d`
- 启动应用：`mvn spring-boot:run`

## 踩过的坑
1. RedisEmbeddingStore（beta 版）Builder 不支持 `host()/port()`，须用 `.unifiedJedis(new JedisPooled(host, port))`。
2. 向量库报 `ERR unknown command FT._LIST` = 连到了无 RediSearch 的普通 Redis，需确认连的是 redis-stack。
3. Embedding 维度必须与向量库 dimension 一致（bge-m3 = 1024）。
4. **jedis 版本冲突**：community-redis 1.15.0-beta25 需 jedis 7.2.1，但 Spring Boot 3.4.1 默认管理为 5.2.0，导致 `addAll` 报 `NoSuchMethodError: UnifiedJedis.pipelined()`。解决：pom properties 加 `<jedis.version>7.2.1</jedis.version>` 覆盖。

## 阶段规划
- [x] **阶段一：骨架 + 链路验证**（已完成）
  - Spring Boot 骨架、三大 Bean（Embedding/Chat/向量库）、MySQL/Redis 连通
  - 验证接口 `/api/ping/embedding`、`/api/ping/chat` 均通过
- [x] **阶段二：文档入库**（已完成）
  - `document` 表（DocumentEntity）、`POST /api/documents/upload`、`GET /api/documents`
  - DocumentService：保存文件 → Tika 解析 → recursive 分块(500/50) → 向量化 → 存 Redis
  - 验证：上传 test-doc.txt → COMPLETED，chunkCount=1，Redis num_docs=1
- [x] **阶段三：RAG 问答**（已完成）
  - 新增 `StreamingChatModel` Bean（DeepSeek 流式）；`conversation`/`message` 两表
  - `ChatService`：问题向量化 → Redis 检索 Top-K(默认4) → 拼 SystemPrompt+多轮历史+参考资料 → DeepSeek 流式 → 落库
  - `POST /api/chat`（SSE，事件 meta/sources/token/done/error）、`GET /api/chat/conversations`、`GET /api/chat/conversations/{id}/messages`
  - 配置项 `rag.retrieve.top-k`(4)、`rag.retrieve.history-limit`(10)
  - 验证：年假(满五年20/满三年15)✓、续聊病假5/婚假3✓、多轮历史落库✓、来源score0.83✓、防幻觉兜底(问文档外内容回"无法找到")✓
  - 注意：Windows curl 测试中文需用 UTF-8 文件 `--data-binary @file`（直接 -d 会按 GBK 编码报 Invalid UTF-8）
- [x] **阶段四：Vue3 前端**（已完成，待用户浏览器体验）
  - `frontend/` 独立 Vite + Vue3 + Element Plus 工程，端口 5173，vite proxy `/api`→8080
  - `DocumentsView`：拖拽上传 + 文档列表（状态/切块数/大小）
  - `ChatView`：左侧多会话切换、流式逐字渲染、引用来源折叠展示、Enter 发送、停止
  - `api.js`：axios 封装 + `streamChat`（fetch 读 ReadableStream 手动解析 SSE，因 EventSource 不支持 POST）
  - 验证：npm run build 通过(1663 模块)、dev server 就绪、proxy 联调取到后端数据 ✓
  - 启动前端：`cd frontend && npm run dev` → http://localhost:5173

## 启动清单（完整跑起来）
1. Redis 向量库：`docker compose up -d`（6380）
2. 本地 MySQL 已常驻（3306，库 rag_agent）
3. 后端：项目根 `mvn spring-boot:run`（8080）
4. 前端：`cd frontend && npm run dev`（5173），浏览器开 http://localhost:5173

## 安全提醒
- API Key 已在对话中暴露，建议在两个平台后台轮换。
- 含真实 Key 的 `application.yml` 已加入 .gitignore。
