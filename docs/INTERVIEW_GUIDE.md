# CogniAtlas v2.2 · 实习简历话术与技术面试深挖手册

> 这份手册将本项目里**真实写出来的 Java 代码、Agent 机制、MCP 2025-03-26 总线和实测指标**，分别翻译为面向 **AI Agent 工程师 / Java 后端开发 / 全栈开发** 三个实习岗位的简历 STAR 表述，并整理了面试官最爱追问的 13 道深度问题。

---

## 一、三岗位精准简历描述（直接按投递方向微调选用）

### 版本 A：投递「AI Agent 工程师 / 大模型应用开发实习生」
**项目名称**：CogniAtlas — 基于确定性状态机与费曼追问的元学习 AI Agent 平台（Java Spring Boot 3 + React/TS）
- **多阶段 Agent 编排与可靠性工程**：基于持久化状态机与有界线程池构建异步编排引擎（`PlanningOrchestrator`），将“文档切片 → DAG 拆解 → 契约校验 → Reflector 自修复 → 拓扑排期 → 人工确认闸门”全链路解耦并通过 SSE 实时流式推送；针对复杂嵌套 JSON 易成环、字段漂移痛点，设计“宽容整形 + Kahn/DFS 环检测 + 字段级错误回喂自修复 + 确定性断环兜底”四层防线，在 15 场景故障注入 Eval 基准中将端到端可用率由基线提升至 **100%**，DAG 无环率 **100%**。
- **轻量 GraphRAG（Document-to-DAG）与防幻觉溯源**：实现按 Markdown 标题/段落边界切分的 `DocumentChunker`，强制生成节点绑定真实 `chunk_id` 并在服务端白名单二次校验引文合法性，支持点击星图节点直达原文片段；对外部参考 URL 实施 SSRF 内网段拦截。
- **分层混合评判与 ReAct Function Calling 费曼 Agent**：设计 `L1 本地兜底 + L2 LLM-as-a-Judge 三维 Rubric + L3 多轮 Function Calling 费曼考官` 体系，考官通过标准 OpenAI/DeepSeek `tools` 自主调用 `lookup_source_chunk`（Hybrid RAG BM25+RRF 查证）、`record_blind_spot` 与 `finalize_assessment` 并可视化完整 Tool Call 轨迹；封装 `PromptInjectionGuard` 防御越狱注入。
- **LLM 网关治理与自动化 Eval**：统一封装 OpenAI/DeepSeek 兼容网关（`LlmGateway`），实现可恢复错误指数退避重试、连续失败熔断降级、逐次 Token/延迟审计与离线/在线自动化 Eval 评测流水线。

### 版本 B：投递「Java 后端开发实习生」
**项目名称**：CogniAtlas — 高可用 AI 学习编排与知识图谱后端服务（Java 21 + Spring Boot 3.5 + PostgreSQL/H2）
- **高延迟异步任务治理与幂等设计**：针对耗时 15~40s 的 LLM 编排任务，通过自定义有界 `ThreadPoolTaskExecutor` 实现慢 IO 与 Servlet 主线程的舱壁隔离；设计数据库持久化任务状态机与 `Idempotency-Key` 唯一索引防重复提交，结合 `SseEmitter` 断线重放与生命周期回调防连接泄漏（Nginx 侧关闭 `proxy_buffering`）。
- **并发限流、熔断降级与压测验证**：抽象 `RateLimiter` 策略接口，单机采用 Caffeine + `AtomicReference` CAS 无锁令牌桶，生产 Profile 落地 **Redis + `token_bucket.lua` 原子脚本分布式限流**；编写 20 线程并发幂等风暴与 30 线程令牌桶压测套件（`ConcurrencyAndResilienceTest`），并新增 Streamable HTTP **MCP 2025-03-26 Server**（`McpController` + `McpEndpointTest`），配合 SpringDoc OpenAPI (`/swagger-ui.html`)、Flyway 迁移与 GitHub Actions CI，共 **22 项自动化测试**全绿保障核心不变量。
- **图论与调度算法工程化落地**：在后端独立实现 Kahn 拓扑排序、三色 DFS 环检测与最小回边断环算法（`DagEngine`），以及 FSRS-4.5 幂律遗忘曲线调度引擎（`FsrsScheduler`），配套 22 项 JUnit 5 单元、MockMvc、MCP 与并发压测套件保障核心不变量。

### 版本 C：投递「全栈开发实习生」
**项目名称**：CogniAtlas — 交互式认知星图与 AI 费曼学习平台（React 18 + TypeScript + Spring Boot 3）
- 独立负责前后端全链路架构与实现：后端基于 Spring Boot 3.5 + Flyway + SSE 提供异步 Agent 编排、DAG 布局与 FSRS 记忆调度 API；前端基于 React 18 + TypeScript + Vite 构建可缩放拖拽的 SVG 认知星图画布、SSE 实时观测面板、14 天记忆衰减曲线与多轮费曼对战抽屉。
- 实现 Canvas2D 高清认知星图海报、Obsidian 双链 Markdown 与 Anki 牌组一键导出；同时设计**双态兼容架构**（在线连接 Java 后端 / 纯静态部署自动降级为内置种子离线演示），实现零配置 30 秒完整体验。

---

## 二、面试官最高频追问 Top 13 与满分拆解

### 1. 「你为什么不直接同步调 DeepSeek 返回结果，非要搞异步线程池 + 状态机 + SSE？」
- **对应代码**：`AsyncConfig.java`、`PlanningOrchestrator.java`、`SseBroadcaster.java`
- **答题骨架**：
  1. **防线程池雪崩**：Tomcat 默认工作线程有限，LLM 复杂规划耗时 15~40s，同步阻塞在 10 QPS 下就会耗尽 Servlet 线程，导致健康检查和普通查询全挂。
  2. **体验与可观测**：用户盯着转圈 30 秒体验极差；拆成 `QUEUED → CHUNKING → GENERATING_DAG → VALIDATING → REPAIRING → SCHEDULING` 状态机并持久化 `agent_steps`，前端通过 SSE 实时看到每一阶段的耗时、重试与 Token 消耗。
  3. **可恢复与幂等**：客户端刷新或网络闪断重连 SSE 时，从 `agent_steps` 重放已落库进度；配合 `Idempotency-Key` 唯一索引防止超时重试导致重复扣费。

### 2. 「你的无锁令牌桶是怎么实现的？如果部署到 3 台机器怎么办？」
- **对应代码**：`RateLimiterService.java`
- **答题骨架**：
  - 单机版用不可变 `record BucketState(tokens, lastRefillNanos)` + `AtomicReference.compareAndSet` 自旋实现无锁原子扣减，避免 `synchronized` 锁竞争；用 Caffeine 的 `expireAfterAccess` 自动淘汰冷 Key 防内存泄漏。
  - 多实例分布式演进：迁移到 Redis，必须用 **Lua 脚本**把 `读取上次时间 -> 计算补充令牌 -> 判断 >= 1 -> 扣减写回` 合并为单次原子操作（绝不能在 Java 里先 GET 再 SET，否则高并发下存在竞态超发）。

### 3. 「大模型输出复杂嵌套 JSON 经常缺字段或者生成循环依赖，你怎么保证系统不崩？」
- **对应代码**：`PlanValidator.java`、`DagEngine.java`
- **答题骨架**：讲清**四层防线**——① 宽容整形（剥离 Markdown 围栏、清洗非法 slug、剔除悬空父节点）；② 确定性契约校验（Kahn 拓扑排序判环、三题完整度、引文 ID 白名单）；③ Reflector 局部自修复（把精确到字段路径的错误列表回喂给模型，且硬上限 1 次防成本与延迟爆炸）；④ 确定性兜底（DFS 三色标记定位并断开回边 + 拓扑排期，确保最终交付 100% 无环合法）。

### 4. 「为什么不用 Hibernate/JPA 而选用 Spring `JdbcClient` + Flyway？」
- **对应代码**：`PlanRepository.java`、`V1__init_schema.sql`
- **答题骨架**：
  - 本项目核心表以 JSON 文档字段 + 明确的聚合查询（30 天热力图、LLM 审计汇总、状态机流转）为主，`JdbcClient`（Spring 6.1+）代码极简透明、无 N+1 隐患、无运行时代理/懒加载陷阱，启动速度快；
  - 配合 Flyway 显式管理 SQL 迁移脚本与复合索引，既能本地零配置跑 H2（PostgreSQL 模式），也能 Docker 一键切 PostgreSQL 16。

### 5. 「你们的 SSE 线上部署踩过什么坑？怎么防止 `SseEmitter` 内存泄漏？」
- **对应代码**：`SseBroadcaster.java`、`AgentController.java`、`frontend/nginx.conf`
- **答题骨架**：
  1. 在 `SseBroadcaster` 中对每个 `SseEmitter` 必须同时注册 `onCompletion`、`onTimeout`、`onError` 三个回调从 `ConcurrentHashMap` 移除，且发送 `IOException` 时立即清理僵尸连接。
  2. Nginx 反向代理默认开启 `proxy_buffering` 会攒包导致前端卡死几十秒一次性弹出，必须在后端响应头加 `X-Accel-Buffering: no`，并在 Nginx 配置 `proxy_buffering off` 和足够长的 `proxy_read_timeout`。

### 6. 「LLM 网关里的重试和熔断策略你是怎么设计的？」
- **对应代码**：`LlmGateway.java`
- **答题骨架**：
  - **区分可恢复与不可恢复错误**：401/403/400 立刻快速失败不重试；仅对 429 限频、5xx 服务端异常与网络超时执行带随机抖动（Jitter）的指数退避重试（防惊群效应）。
  - **三态熔断器**：连续失败达阈值（5 次）切入 `OPEN` 冷却 45 秒，期间请求直接走 L1 本地确定性兜底避免雪崩；冷却到期切 `HALF_OPEN` 探针放行，成功即恢复 `CLOSED`。

### 7. 「Document-to-DAG 是怎么防止模型瞎编出处（幻觉）的？」
- **对应代码**：`DocumentChunker.java`、`PlanValidator.java`
- **答题骨架**：先按 Markdown 标题与段落语义切片，分配确定性编号 `C01..C20`；Prompt 中把切片包在 `<source_document>` 隔离标签内并强制要求每个节点标注 `citation_ids`；模型返回后由 `PlanValidator` 按真实 `chunk_id` 白名单逐一校验，剔除所有捏造编号，并触发 Reflector 或语义匹配兜底。

### 8. 「你在项目里做了哪些安全防护？」
- **对应代码**：`CryptoService.java`、`DocumentChunker.java`、`PromptInjectionGuard.java`
- **答题骨架**：四大安全边界——① API Key 服务端 **AES-256-GCM**（随机 12 字节 IV + 128-bit 认证标签）加密落库，对外只返回脱敏掩码；② 外部链接 **SSRF 防护**（拦截 `localhost`、`127.0.0.0/8`、`10/172.16/192.168`、`169.254.169.254` 及含账号密码的 URL）；③ 作答区 **Prompt 注入防护**（启发式检测 + `<learner_answer>` 数据隔离边界 + 系统指令优先级声明）；④ `Idempotency-Key` + 令牌桶限流防刷。

### 9. 「为什么把简单的关键词判分改成分层考官 + 三维 Rubric？怎么控制大模型成本？」
- **对应代码**：`LocalGrader.java`、`FeynmanTutorAgent.java`
- **答题骨架**：纯关键词判分对同义改写极不友好；但如果全量无脑调大模型，成本高且单分值方差大。分层架构在离线/短答/熔断时零成本走 L1（关键词 + Bigram + 因果词）；在线走 L2 拆分 `accuracy / causality / boundary` 三维 Rubric 并输出可执行盲区诊断，显著压低打分漂移；L3 多轮费曼追问硬限 `maxTurns=4` 强制收敛控成本。

### 10. 「FSRS 算法相比传统 Leitner 盒子好在哪里？」
- **对应代码**：`FsrsScheduler.java`
- **答题骨架**：Leitner 是固定死间隔（1/3/7/30 天），无法区分简单概念和易错概念。FSRS 显式建模每个节点的**记忆稳定性 $S$**、**个体难度 $D$** 和幂律遗忘公式 $R(t, S) = (1 + t / (9S))^{-1}$，能够精准预测未来 14 天留存衰减曲线，并在跌破 80% 警戒线前主动将节点染成琥珀色推进急救队列。

### 11. 「你的 Eval 评测集怎么证明你的工程优化真的有效？」
- **对应代码**：`EvalRunnerService.java`、`eval/run-eval.mjs`、`eval/EVAL_REPORT.md`
- **答题骨架**：固定 15 个跨领域基准场景（含 Goal 模式与 Document-to-DAG 模式），同时支持**对抗故障注入模式**（人为注入环依赖、虚假引文、缺失题目验证四层防线）与 **DeepSeek 真实 Live 模式**，横向输出首次合法率、修复后最终可用率、无环率、引文命中率、P50/P95 延迟与平均 Token 成本。每次改 Prompt 或换模型前必须跑回归对比。

### 12. 「如果这个项目以后要支撑 1 万日活用户，下一步你怎么演进？」
- **加分架构视野**：
  1. **任务调度解耦**：把内存线程池 + DB 轮询升级为 **Kafka / RabbitMQ** 异步任务队列 + 独立 Worker 消费组，支持水平扩缩容；
  2. **多节点 SSE 路由**：引入 **Redis Pub/Sub** 解决负载均衡下“提交任务在节点 A、SSE 长连接落在节点 B”的跨机推送问题；
  3. **检索升级**：大文档场景引入 `pgvector` + BM25 混合检索（Hybrid Search + RRF）+ Reranker 精排，支撑百页级 PDF 教材入图；
  4. **可观测接入**：接入 OpenTelemetry + Prometheus + Grafana，追踪每个 Agent 阶段的 Trace Span 与模型费用告警。

### 13. 「为什么要给 CogniAtlas 做 Streamable HTTP MCP 2025-03-26 Server？和 RoundTable Studio 怎么联动，做了哪些安全防线？」
- **对应代码**：`McpController.java`、`McpEndpointTest.java`、`LlmGateway.java`
- **答题骨架**：
  1. **业务价值**：知识库和 FSRS 记忆状态不应该被锁死在单一网页里。暴露标准 `POST /api/mcp`（JSON-RPC 2.0：`initialize` / `tools/list` / `tools/call` + `Mcp-Session-Id`）后，任何支持 MCP 的桌面工作台或 IDE（如自研开源的 **RoundTable Studio**）都能零代码改造成本动态发现 4 个工具（`cogniatlas_list_plans`、`cogniatlas_hybrid_search`、`cogniatlas_get_due_nodes`、`cogniatlas_get_node_detail`）。
  2. **跨应用实测闭环**：实机将 Electron/TypeScript 编写的 RoundTable Studio 直连 Java 21 Spring Boot `http://127.0.0.1:8180/api/mcp`，在 ReAct 循环中 `46ms` 完成 FSRS 到期节点查询、`31ms` 完成 Okapi BM25 + Bigram + RRF 检索并输出带精确 RRF/BM25 得分的复习提纲。
  3. **安全防线**：① **Origin CSRF 防护**——校验 HTTP `Origin` 头，拒绝任何非回环源（如恶意网页 `https://evil.example`）的跨站调用（`403 Forbidden`）；② **令牌桶限流复用**——所有 MCP 调用走统一 `RateLimiter.tryConsume("mcp:" + remoteAddr)` 防高频刷爆检索；③ **回环免密本地 LLM**——`LlmGateway` 识别 `127.0.0.1`/`localhost`/`[::1]` 免 API Key 直连本地 `llama.cpp`（Qwen3.6），避免明文假 Key 污染审计。
