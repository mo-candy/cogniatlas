# CogniAtlas v2.0 · Agent Reliability Eval Report

> Generated: `2026-12-05T17:36:34.315528100Z` | Report ID: `eval-6e2da00e-1` | Model: `deterministic-fault-injector` | Mode: `deterministic_sim`

## Summary Metrics

| Metric | Measured Value | Engineering Target |
|---|---:|---|
| Benchmark Cases | **15** | Cross-domain Goal + Document-to-DAG |
| First-Pass Schema & DAG Valid Rate | **53.3%** | Baseline before Reflector self-repair |
| Post-Reflector + Fallback Final Availability | **100%** | ≥ 99% end-to-end reliability |
| Guaranteed Acyclic DAG Rate | **100%** | 100% (Kahn + DFS 3-color cycle break) |
| Citation Grounding Hit Rate | **100%** | 100% valid chunk_id binding |
| P50 / P95 Latency | **1 ms / 4 ms** | Bounded latency with retry cap |
| Avg Total Tokens / Plan | **0** | Budgeted structured JSON output |

## Per-Case Breakdown

| Case | Domain | Pipeline | First-Pass | Repairs | Fallback | Acyclic | Citation | Tokens | Latency |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|
| B01 | Java 并发编程 | `doc_to_dag` | PASS | 0 | NO | YES | 100% | 0 | 4ms |
| B02 | RAG 检索增强 | `doc_to_dag` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B03 | Spring 事务与传播 | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B04 | MySQL MVCC 与索引 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B05 | Redis 高并发架构 | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 2ms |
| B06 | AI Agent 工具调用 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B07 | Rust 异步运行时 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B08 | Kubernetes 调度原理 | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B09 | 分布式消息队列 Kafka | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B10 | React 渲染与状态架构 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B11 | TCP/HTTP2 网络排障 | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B12 | 微服务可观测性 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
| B13 | Python 异步与 FastAPI | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B14 | 算法动态规划建模 | `goal_plan` | FAIL | 1 | YES | YES | 100% | 0 | 1ms |
| B15 | 系统设计高并发秒杀 | `goal_plan` | PASS | 0 | NO | YES | 100% | 0 | 1ms |
