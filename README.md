# CogniAtlas v2.2 · 元学习 AI Agent 引擎（含 MCP 2025-03-26 工具总线）

[![CI](https://github.com/mo-candy/cogniatlas/actions/workflows/ci.yml/badge.svg)](https://github.com/mo-candy/cogniatlas/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5.7-6DB33F?logo=springboot&logoColor=white)
![React 18 + TS](https://img.shields.io/badge/React%2018-TypeScript-3178C6?logo=react&logoColor=white)
![Tests 22/22 Passing](https://img.shields.io/badge/JUnit%205%20%2B%20MCP%20%2B%20Concurrency-22%2F22%20Passing-22c55e)
[![MCP 2025-03-26](https://img.shields.io/badge/MCP-2025--03--26%20Server-A875FF)](#2-ai-agent-可靠性工程mcp-总线与评测闭环)
[![Live Demo](https://img.shields.io/badge/Live%20Demo-cogniatlas--21.pages.dev-38bdf8)](https://cogniatlas-21.pages.dev)

> **Java Spring Boot 3.5 + ReAct Function Calling Agent + Hybrid RAG (BM25 + RRF) + Streamable HTTP MCP 2025-03-26 Server (`/api/mcp`) + Redis Lua 分布式限流 + 本地离线 `llama.cpp (Qwen3.6)` 免 Key 支持 + React/TypeScript 交互式认知星图**  
> 在线体验（免配 Key 静态演示 / 支持浏览器直连 DeepSeek）：**https://cogniatlas-21.pages.dev**  
> 跨项目协同：可直接通过 `/api/mcp` 挂载进 [**RoundTable Studio**](https://github.com/mo-candy/roundtable-studio) 多模型圆桌进行实时 Hybrid RAG 检索与出题。

![CogniAtlas v2.1 交互式认知星图实机截图](docs/screenshots/atlas-v2.1.png)

### 跨应用实机联调：`CogniAtlas v2.2` (`/api/mcp`) ⇄ `RoundTable Studio v1.0`

> 实机录制：启动本机 Spring Boot 3.5（`127.0.0.1:8180/api/mcp`）后，在开源桌面工作台 [**RoundTable Studio**](https://github.com/mo-candy/roundtable-studio) 右侧插件栏添加 `http://127.0.0.1:8180/api/mcp` 即可动态拉取 4 个 MCP 工具；席位在 ReAct 循环中先后调用 `cogniatlas_get_due_nodes`（46ms）与 `cogniatlas_hybrid_search`（31ms），现场检索 Okapi BM25 + Bigram + RRF 得分并输出可溯源的复习提纲。

![CogniAtlas v2.2 MCP Server connected live in RoundTable Studio](docs/screenshots/mcp-roundtable-bridge.gif)

---

## 核心工程亮点（AI Agent × Java 后端 × 全栈）

### 1. Java 后端高可用工程底座
- **舱壁隔离与异步编排状态机**：自定义有界线程池（`AsyncConfig`）+ 持久化状态机（`agent_runs` / `agent_steps`：`QUEUED → CHUNKING → GENERATING_DAG → VALIDATING → REPAIRING → SCHEDULING → AWAITING_CONFIRM → CONFIRMED`），避免 15~40s 慢 LLM I/O 拖垮 Servlet 主线程池。
- **并发幂等防重与 SSE 断线重放**：接口支持 `Idempotency-Key` + 数据库唯一索引 + `DataIntegrityViolationException` 竞态兜底（已通过 **20 线程并发风暴实测：0 重复创建**）；`SseBroadcaster` 实现实时流式推送、三类回调防连接泄漏与断线重放，并显式配置 `X-Accel-Buffering: no`。
- **双模分布式令牌桶限流（`RateLimiter` 策略模式）**：本地零依赖模式采用 Caffeine + `AtomicReference` CAS 无锁令牌桶（30 线程并发精准控突）；生产 `prod` Profile 切换 **`RedisLuaRateLimiter` + `lua/token_bucket.lua` 原子脚本**，多实例零超发。
- **统一 LLM 网关治理（`LlmGateway`）**：兼容 DeepSeek / OpenAI / 通义千问 / Ollama / **本地离线 `llama.cpp`（如 `http://127.0.0.1:8080/v1` Qwen3.6-35B 免 API Key 自动识别）**，支持 `chat` 与 **`chatWithTools`（Function Calling）**；仅对 429/5xx/超时指数退避重试，内置三态熔断器、AES-256-GCM 服务端密钥加密落库及逐次 Token/延迟审计表。
- **工程规范完备**：Spring `JdbcClient` + **Flyway SQL 迁移**、**SpringDoc OpenAPI / Swagger UI（`/swagger-ui.html`）**、**GitHub Actions CI（`.github/workflows/ci.yml`）** 与 **22 项 JUnit 5 单元/集成/MCP/并发压测套件**。

### 2. AI Agent 可靠性工程、MCP 总线与评测闭环
- **Streamable HTTP MCP 2025-03-26 Server（`POST /api/mcp` · `McpController`）**：零额外 SDK 依赖实现标准 JSON-RPC 2.0 握手与 `Mcp-Session-Id` 会话管理（含跨站 Origin 防护与限流），向外暴露 4 个实时工具——`cogniatlas_list_plans`、`cogniatlas_hybrid_search`（直连 Okapi BM25 + Bigram + RRF 检索引擎）、`cogniatlas_get_due_nodes`（FSRS-4.5 到期/衰减雷达）与 `cogniatlas_get_node_detail`，可直接在 [RoundTable Studio](https://github.com/mo-candy/roundtable-studio) 中添加 `http://127.0.0.1:8180/api/mcp` 跨应用协同。
- **真·Function Calling 费曼考官（`FeynmanTutorAgent`）**：多轮 ReAct 工具循环，考官可自主调用三大受控工具：
  - `lookup_source_chunk(query)` → 触发 `HybridRetriever` 核验原文依据；
  - `record_blind_spot(...)` → 发现概念混淆主动写入盲区雷达；
  - `finalize_assessment(...)` → 提交三维 Rubric 结案并联动 FSRS 升级与 DAG 解锁；
  - 并在前端聊天流中实时可视化每次 Tool Call 轨迹与耗时，配合 `PromptInjectionGuard` 防越狱注入。
- **Hybrid RAG（BM25 + Bigram 向量 + RRF 融合）与 Document-to-DAG 溯源**：`DocumentChunker` 按 Markdown 标题/段落语义切分 `[C01..C20]` 并校验外部 URL 防 SSRF；`HybridRetriever` 融合 Okapi BM25 稀疏词法与字符 Bigram 余弦相似度，经倒数排名融合（RRF, $k=60$）召回 Top-K 原文依据。
- **Structured Output 四层可靠性防线**：`宽容整形 → Kahn 拓扑环检测 → 字段级报错回喂 Reflector 自修复 → 确定性 DFS 断环兜底`，15 场景故障注入 Eval 实测将可用率由基线 `53.3%` 拉升至 **`100%`**，DAG 无环率 **`100%`**，引文命中率 **`100%`**。

### 3. 全栈交互体验与双态部署
- **React 18 + TypeScript + Vite 认知星图**：`ResizeObserver` 自动居中适配全图、双行完整节点标题、节点搜索、解锁流光动效与悬停高亮依赖链路；支持 FSRS-4.5 14 天衰减预测曲线、一键导出 **高清星图海报 PNG / Obsidian 双链 / Anki 牌组 / `EVAL_REPORT.md`**。
- **双态零门槛体验**：本地/Docker 连 Java Spring Boot 3 后端；纯静态托管（Cloudflare Pages）自动启用全量 `localStorage` 持久化 + **浏览器直连 DeepSeek 模式**（支持直连规划、Function Calling 费曼对话与 Live Eval）。

---

## 系统架构图

```mermaid
flowchart LR
    FE["React 18 + TypeScript 前端\n认知星图 · 费曼道场 · SSE 观测台"] -->|REST / SSE| API["Spring Boot 3.5 Web\nIdempotency-Key · 令牌桶限流"]
    API --> ORCH["PlanningOrchestrator\n有界线程池 + 持久化状态机"]
    API --> FEYN["FeynmanTutorAgent\nL1/L2/L3 考官 + 注入防护"]
    API --> LEARN["LearningService\nDagEngine · FsrsScheduler"]
    ORCH --> CHUNK["DocumentChunker\nMarkdown 切片 + SSRF 校验"]
    ORCH --> VAL["PlanValidator\n整形 · 校验 · DFS 断环兜底"]
    ORCH --> GW["LlmGateway\nDeepSeek/OpenAI · 重试 · 熔断 · AES加密"]
    FEYN --> GW
    GW --> DB["Flyway + JdbcClient\n本地 H2 / 生产 PostgreSQL + Redis"]
    EVAL["EvalRunnerService\n15 场景自动化评测"] -.-> ORCH
```

### Agent 异步规划状态机

```mermaid
stateDiagram-v2
    [*] --> QUEUED: POST /api/agent/runs (Idempotency-Key)
    QUEUED --> CHUNKING: 文档切片 + SSRF 链接清洗
    CHUNKING --> GENERATING_DAG: LlmGateway 生成结构化 JSON
    GENERATING_DAG --> VALIDATING: Schema 整形 + Kahn 拓扑校验
    VALIDATING --> REPAIRING: 检测到成环/缺题/虚假引文
    REPAIRING --> SCHEDULING: Reflector 修复 / DFS 断环兜底
    VALIDATING --> SCHEDULING: 一次校验通过
    SCHEDULING --> AWAITING_CONFIRM: 生成拓扑排期与认知日记
    AWAITING_CONFIRM --> CONFIRMED: 人工确认闸门 (POST /confirm)
    CONFIRMED --> [*]
```

---

## 快速启动

### 方式一：本地一键启动全栈（零外部数据库依赖）
要求 **JDK 21+**、**Maven 3.9+**。
1. （可选）复制 `.env.example` 为 `.env`，填入你的 DeepSeek API Key（不填也可完整体验 6 套内置星图、L1 评判、离线费曼考官与 15 场景压力 Eval；也可以启动后在网页右上角「模型设置」中加密保存）。
2. 双击根目录 **`启动全栈.bat`**，或执行：
   ```bash
   mvn -f backend/pom.xml spring-boot:run
   ```
3. 浏览器打开 **`http://127.0.0.1:8180/`**。

### 方式二：前后端分离开发模式（热更新）
```bash
# 终端 1：启动 Spring Boot 后端（8180）
mvn -f backend/pom.xml spring-boot:run

# 终端 2：启动 Vite + React + TS 开发服务器（5175，自动代理 /api）
cd frontend && npm install && npm run dev
```

### 方式三：Docker Compose 生产模式（PostgreSQL 16 + Redis 7 + Nginx SSE）
```bash
cp .env.example .env   # 可选填入 COGNIATLAS_LLM_API_KEY
docker compose up --build -d
# 访问 http://127.0.0.1:8080/
```

---

## 测试与自动化 Eval 评测

```bash
# 1. 运行全套 JUnit 5 单元 + Spring Boot MockMvc + MCP + 并发压测套件（22/22）
mvn -f backend/pom.xml test

# 2. 后端运行状态下，一键生成离线对抗压力 Eval 报告
node eval/run-eval.mjs --url http://127.0.0.1:8180 --mode deterministic --cases 15

# 3. 配置 DeepSeek Key 后，一键运行真实大模型端到端 Live Eval
node eval/run-eval.mjs --url http://127.0.0.1:8180 --mode live --cases 5
```

---

## 目录结构

```text
21-元学习引擎-v2/
├── backend/                  # Spring Boot 3.5 + Java 21 后端与核心引擎
│   ├── src/main/java/com/cogniatlas/
│   │   ├── config/           # 隔离线程池、CAS 无锁令牌桶限流、AES-GCM 加密
│   │   ├── domain/           # Java 21 Record 领域模型
│   │   ├── engine/           # DagEngine、FsrsScheduler、DocumentChunker、PlanValidator、LocalGrader
│   │   ├── llm/              # LlmGateway（重试/熔断/审计）、PromptInjectionGuard
│   │   ├── agent/            # PlanningOrchestrator、FeynmanTutorAgent、SseBroadcaster
│   │   ├── service/          # PlanRepository、LearningService、SeedLoader、EvalRunnerService
│   │   └── web/              # REST / SSE 控制器与全局 ProblemDetail 异常处理
│   └── src/main/resources/
│       ├── db/migration/     # Flyway V1 SQL 建表与索引迁移
│       └── seeds/            # 6 套精选知识星图（含《Java 后端与 AI Agent 工程实战》）
├── frontend/                 # React 18 + TypeScript + Vite 交互式认知星图前端
├── eval/                     # 独立 Eval 评测集与实测报告（EVAL_REPORT.md）
├── docs/INTERVIEW_GUIDE.md   # 三岗位实习简历 STAR 话术 & Top 12 深度面试题拆解
└── docker-compose.yml        # PostgreSQL + Redis + Spring Boot + Nginx 一键部署
```
