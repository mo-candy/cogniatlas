import React, { useEffect, useRef, useState } from 'react';
import {
  CheckCircle2,
  Cpu,
  FileUp,
  GitBranch,
  Play,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Terminal,
} from 'lucide-react';
import { AgentRunView, AgentStepView } from '../types';
import { api, isBackendOnline } from '../api/client';

interface AgentStudioProps {
  onPlanConfirmed: (slug: string) => Promise<void>;
}

const SAMPLE_MARKDOWN_DOC = `# Spring 事务传播机制
Spring 声明式事务基于 AOP 动态代理实现。常见传播级别包括 REQUIRED（加入当前事务，没有则新建）和 REQUIRES_NEW（挂起外部事务，强制开启独立新事务，常用于记录审计日志）。

# 事务失效的典型坑
1. 同类内部方法自调用（this.method()）绕过了代理对象，导致 @Transactional 完全失效。
2. 异常被 catch 吞掉或抛出非 RuntimeException 的受检异常而未配置 rollbackFor = Exception.class。

# InnoDB MVCC 与隔离级别
InnoDB 通过 Undo Log 版本链和 ReadView 实现多版本并发控制（MVCC），在可重复读（RR）下避免不可重复读，并通过间隙锁（Gap Lock）防止当前读的幻读。

# 高并发下的锁竞争优化
缩短事务粒度，绝不在 @Transactional 事务块内部调用耗时的外部 HTTP 或 LLM 接口，防止长期持有数据库连接耗尽 HikariCP 连接池。`;

export const AgentStudio: React.FC<AgentStudioProps> = ({ onPlanConfirmed }) => {
  const [mode, setMode] = useState<'goal' | 'document'>('document');
  const [goal, setGoal] = useState('两周吃透 Spring 事务机制、MVCC 隔离与高并发数据库连接治理');
  const [currentLevel, setCurrentLevel] = useState('beginner');
  const [targetLevel, setTargetLevel] = useState('intermediate');
  const [daysPerWeek, setDaysPerWeek] = useState(4);
  const [minutesPerDay, setMinutesPerDay] = useState(35);
  const [durationWeeks, setDurationWeeks] = useState(2);
  const [linksText, setLinksText] = useState('');
  const [sourceTitle, setSourceTitle] = useState('Spring 事务与 InnoDB 笔记');
  const [sourceDocument, setSourceDocument] = useState(SAMPLE_MARKDOWN_DOC);
  const [publishToSquare, setPublishToSquare] = useState(true);

  const [activeRun, setActiveRun] = useState<AgentRunView | null>(null);
  const [liveSteps, setLiveSteps] = useState<AgentStepView[]>([]);
  const [recentRuns, setRecentRuns] = useState<AgentRunView[]>([]);
  const [busy, setBusy] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const eventSourceRef = useRef<EventSource | null>(null);

  useEffect(() => {
    api.listAgentRuns().then(setRecentRuns).catch(() => {});
    return () => {
      eventSourceRef.current?.close();
    };
  }, []);

  const handleFileUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const text = await file.text();
    setSourceTitle(file.name.replace(/\.(md|txt)$/i, ''));
    setSourceDocument(text);
    setMode('document');
  };

  const handleLaunch = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setLiveSteps([]);
    eventSourceRef.current?.close();

    try {
      const idemKey = `ui-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
      const links = linksText.split('\n').map((s) => s.trim()).filter(Boolean);
      const run = await api.startAgentRun(
        {
          goal: goal.trim(),
          currentLevel,
          targetLevel,
          daysPerWeek,
          minutesPerDay,
          durationWeeks,
          links,
          sourceDocument: mode === 'document' ? sourceDocument : undefined,
          sourceTitle: mode === 'document' ? sourceTitle : undefined,
        },
        idemKey
      );
      setActiveRun(run);
      setLiveSteps(run.steps || []);

      if (!isBackendOnline()) {
        api.runClientAgentPipeline(
          run.runId,
          (step, st) => {
            setLiveSteps((prev) => (prev.some((s) => s.id === step.id) ? prev : [...prev, step]));
            setActiveRun((prev) => (prev ? { ...prev, status: st } : prev));
          },
          (finalRun) => {
            setActiveRun(finalRun);
            setLiveSteps(finalRun.steps || []);
            setBusy(false);
            api.listAgentRuns().then(setRecentRuns).catch(() => {});
          }
        );
        return;
      }

      const es = api.streamAgentRun(run.runId);
      eventSourceRef.current = es;

      es.addEventListener('step', (ev: MessageEvent) => {
        try {
          const payload = JSON.parse(ev.data);
          if (payload.step) {
            setLiveSteps((prev) =>
              prev.some((s) => s.id === payload.step.id) ? prev : [...prev, payload.step]
            );
          }
        } catch {}
      });

      es.addEventListener('complete', async () => {
        es.close();
        const latest = await api.getAgentRun(run.runId);
        setActiveRun(latest);
        setLiveSteps(latest.steps || []);
        setBusy(false);
        api.listAgentRuns().then(setRecentRuns).catch(() => {});
      });

      es.addEventListener('error', async () => {
        es.close();
        try {
          const latest = await api.getAgentRun(run.runId);
          setActiveRun(latest);
          setLiveSteps(latest.steps || []);
          if (latest.status === 'FAILED') setError(latest.errorMessage || '编排失败');
        } catch {}
        setBusy(false);
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : '提交任务失败');
      setBusy(false);
    }
  };

  const handleConfirm = async () => {
    if (!activeRun) return;
    setConfirming(true);
    setError(null);
    try {
      const saved = await api.confirmAgentRun(activeRun.runId, publishToSquare);
      await onPlanConfirmed(saved.slug);
    } catch (err) {
      setError(err instanceof Error ? err.message : '确认保存失败');
    } finally {
      setConfirming(false);
    }
  };

  const stageBadgeClass = (st: string) => {
    if (st === 'DONE') return 'badge-emerald';
    if (st === 'RETRIED') return 'badge-amber';
    if (st === 'FALLBACK') return 'badge-violet';
    if (st === 'FAILED') return 'badge-rose';
    return 'badge-cyan';
  };

  return (
    <div className="page-pad">
      {!isBackendOnline() && (
        <div className="card" style={{ padding: '10px 14px', borderColor: 'rgba(56, 189, 248, 0.35)', background: 'rgba(56, 189, 248, 0.07)', fontSize: 12.5, color: 'var(--text-secondary)' }}>
          <strong style={{ color: 'var(--accent-cyan)' }}>浏览器直连 / Static Showcase 模式</strong>：在右上角「模型设置」填入 DeepSeek API Key 即可在此<strong>直连调用真实 DeepSeek</strong> 完成 Document-to-DAG 拆解与 Reflector 断环自修复；不填 Key 时自动运行前端模拟流式演示。本地运行 <code>启动全栈.bat</code> 可切换完整 Java Spring Boot 3 后端。
        </div>
      )}
      <div className="grid-2">
        {/* Left: Input Studio */}
        <form className="card" onSubmit={handleLaunch} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <h2 className="card-title" style={{ margin: 0 }}>
              <Cpu size={17} color="#38bdf8" /> Agent 规划工作台
            </h2>
            <div className="nav-tabs">
              <button type="button" className={`nav-tab ${mode === 'document' ? 'active' : ''}`} onClick={() => setMode('document')}>
                Document-to-DAG
              </button>
              <button type="button" className={`nav-tab ${mode === 'goal' ? 'active' : ''}`} onClick={() => setMode('goal')}>
                目标拆解
              </button>
            </div>
          </div>

          <div className="field">
            <label htmlFor="ag-goal">学习目标（越具体越精准）</label>
            <input id="ag-goal" className="input" value={goal} onChange={(e) => setGoal(e.target.value)} required />
          </div>

          <div className="grid-3">
            <div className="field">
              <label>当前水平</label>
              <select className="select" value={currentLevel} onChange={(e) => setCurrentLevel(e.target.value)}>
                <option value="beginner">入门</option>
                <option value="intermediate">中级</option>
                <option value="advanced">高级</option>
              </select>
            </div>
            <div className="field">
              <label>目标水平</label>
              <select className="select" value={targetLevel} onChange={(e) => setTargetLevel(e.target.value)}>
                <option value="beginner">入门</option>
                <option value="intermediate">中级</option>
                <option value="advanced">高级</option>
              </select>
            </div>
            <div className="field">
              <label>每周学习天数</label>
              <input className="input" type="number" min={1} max={7} value={daysPerWeek} onChange={(e) => setDaysPerWeek(Number(e.target.value))} />
            </div>
          </div>

          <div className="grid-2">
            <div className="field">
              <label>每天分钟数</label>
              <input className="input" type="number" min={15} max={240} value={minutesPerDay} onChange={(e) => setMinutesPerDay(Number(e.target.value))} />
            </div>
            <div className="field">
              <label>持续周数</label>
              <input className="input" type="number" min={1} max={12} value={durationWeeks} onChange={(e) => setDurationWeeks(Number(e.target.value))} />
            </div>
          </div>

          {mode === 'document' && (
            <div className="field">
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                <label htmlFor="ag-doc">私有学习资料 / Markdown 笔记（切片提取 + 原文溯源）</label>
                <label className="btn btn-ghost btn-sm" style={{ cursor: 'pointer' }}>
                  <FileUp size={13} /> 导入 .md/.txt
                  <input type="file" accept=".md,.txt" hidden onChange={handleFileUpload} />
                </label>
              </div>
              <input className="input" value={sourceTitle} onChange={(e) => setSourceTitle(e.target.value)} placeholder="文档标题" />
              <textarea
                id="ag-doc"
                className="textarea"
                style={{ minHeight: 150, fontFamily: 'var(--font-mono)', fontSize: 12 }}
                value={sourceDocument}
                onChange={(e) => setSourceDocument(e.target.value)}
                placeholder="粘贴你的技术笔记、论文大纲或教程 Markdown..."
              />
            </div>
          )}

          <div className="field">
            <label htmlFor="ag-links">外部参考链接（可选，每行一个，服务端执行 SSRF 内网拦截校验）</label>
            <textarea
              id="ag-links"
              className="textarea"
              style={{ minHeight: 56 }}
              value={linksText}
              onChange={(e) => setLinksText(e.target.value)}
              placeholder="https://docs.spring.io/spring-boot/"
            />
          </div>

          {error && <div className="badge badge-rose" style={{ padding: '8px 12px', whiteSpace: 'normal' }}>{error}</div>}

          <button className="btn btn-primary" type="submit" disabled={busy}>
            <Play size={15} /> {busy ? '异步 Agent 编排运行中（SSE 实时流式推送）...' : '启动异步 Agent 编排流水线'}
          </button>
        </form>

        {/* Right: Live SSE Telemetry & Draft Human-in-the-Loop Gate */}
        <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <h2 className="card-title" style={{ margin: 0 }}>
              <Terminal size={17} color="#a78bfa" /> 实时 SSE 编排观测台
            </h2>
            {activeRun && (
              <span className={`badge ${activeRun.status === 'AWAITING_CONFIRM' ? 'badge-emerald' : activeRun.status === 'FAILED' ? 'badge-rose' : 'badge-cyan'}`}>
                {activeRun.status}
              </span>
            )}
          </div>

          {!activeRun ? (
            <div style={{ padding: '32px 16px', textAlign: 'center', color: 'var(--text-muted)', border: '1px dashed var(--border-subtle)', borderRadius: 12 }}>
              <GitBranch size={28} style={{ marginBottom: 8, opacity: 0.6 }} />
              <div style={{ fontSize: 13 }}>点击左侧按钮启动异步编排任务。</div>
              <div style={{ fontSize: 12, marginTop: 4 }}>
                系统将通过 `SseEmitter` 实时推送：文档切片 → DAG 生成 → 环检测与校验 → Reflector 自修复 → 拓扑排期 → 人工确认闸门。
              </div>
            </div>
          ) : (
            <>
              <div className="grid-3">
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#38bdf8' }}>{activeRun.totalPromptTokens + activeRun.totalCompTokens}</div>
                  <div className="stat-key">Total Tokens</div>
                </div>
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#a78bfa' }}>{activeRun.repairAttempts}</div>
                  <div className="stat-key">Reflector 修复次数</div>
                </div>
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#34d399' }}>{activeRun.totalLatencyMs}ms</div>
                  <div className="stat-key">端到端耗时</div>
                </div>
              </div>

              <div className="timeline">
                {liveSteps.map((s) => (
                  <div key={s.id} className="timeline-step">
                    <span className={`badge ${stageBadgeClass(s.status)}`}>{s.stage}</span>
                    <div style={{ flex: 1 }}>
                      <div style={{ fontSize: 13 }}>{s.summary}</div>
                      <div className="mono" style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 3 }}>
                        {s.latencyMs}ms · in={s.promptTokens} / out={s.compTokens} tokens
                      </div>
                    </div>
                  </div>
                ))}
              </div>

              {activeRun.status === 'AWAITING_CONFIRM' && activeRun.draft && (
                <div style={{ padding: 14, borderRadius: 12, background: 'rgba(52, 211, 153, 0.08)', border: '1px solid rgba(52, 211, 153, 0.35)' }}>
                  <div style={{ display: 'flex', alignItems: 'center', gap: 7, fontWeight: 700, color: 'var(--accent-emerald)', marginBottom: 6 }}>
                    <ShieldCheck size={16} /> 人工确认闸门（Human-in-the-Loop）
                  </div>
                  <div style={{ fontSize: 13, marginBottom: 8 }}>
                    草稿「<strong>{activeRun.draft.topic}</strong>」已通过无环校验：共 <strong>{activeRun.draft.nodes.length}</strong> 个知识节点、
                    <strong>{activeRun.draft.schedule?.length || 0}</strong> 天学习排期
                    {activeRun.draft.source_chunks?.length ? `、${activeRun.draft.source_chunks.length} 个原文溯源块` : ''}。
                  </div>
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 12 }}>
                    {activeRun.draft.nodes.map((n) => (
                      <span key={n.id} className="badge">{n.id} {n.title}</span>
                    ))}
                  </div>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: 10 }}>
                    <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12.5, cursor: 'pointer' }}>
                      <input type="checkbox" checked={publishToSquare} onChange={(e) => setPublishToSquare(e.target.checked)} />
                      同时公开到技能树广场（可被克隆分享）
                    </label>
                    <button className="btn btn-emerald" disabled={confirming} onClick={handleConfirm}>
                      <CheckCircle2 size={15} /> {confirming ? '保存入库中...' : '确认保存并打开星图'}
                    </button>
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      </div>

      {/* Recent Runs History */}
      {recentRuns.length > 0 && (
        <div className="card">
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 }}>
            <h3 className="card-title" style={{ margin: 0 }}><Sparkles size={15} color="#38bdf8" /> 最近异步编排历史</h3>
            <button className="btn btn-ghost btn-sm" onClick={() => api.listAgentRuns().then(setRecentRuns)}>
              <RefreshCw size={13} /> 刷新
            </button>
          </div>
          <table className="data-table">
            <thead>
              <tr>
                <th>Run ID</th>
                <th>类型</th>
                <th>状态</th>
                <th>修复 / 降级</th>
                <th>Tokens</th>
                <th>耗时</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {recentRuns.map((r) => (
                <tr key={r.runId}>
                  <td className="mono">{r.runId}</td>
                  <td><span className="badge">{r.runType}</span></td>
                  <td><span className={`badge ${r.status === 'CONFIRMED' || r.status === 'AWAITING_CONFIRM' ? 'badge-emerald' : 'badge-cyan'}`}>{r.status}</span></td>
                  <td className="mono">{r.repairAttempts} / {r.usedFallback ? 'Fallback' : 'Live'}</td>
                  <td className="mono">{r.totalPromptTokens + r.totalCompTokens}</td>
                  <td className="mono">{r.totalLatencyMs}ms</td>
                  <td>
                    <button className="btn btn-ghost btn-sm" onClick={async () => {
                      const full = await api.getAgentRun(r.runId);
                      setActiveRun(full);
                      setLiveSteps(full.steps);
                    }}>查看回放</button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
};
