import React, { useEffect, useState } from 'react';
import {
  Activity,
  BarChart3,
  Download,
  FlaskConical,
  Gauge,
  Play,
  RefreshCw,
  ShieldCheck,
  Zap,
} from 'lucide-react';
import { EvalReportView, ObservabilitySnapshot } from '../types';
import { api, isBackendOnline } from '../api/client';
import { downloadTextFile } from '../utils/export';

interface ObservabilityViewProps {
  llmConfigured: boolean;
}

export const ObservabilityView: React.FC<ObservabilityViewProps> = ({ llmConfigured }) => {
  const [obs, setObs] = useState<ObservabilitySnapshot | null>(null);
  const [reports, setReports] = useState<EvalReportView[]>([]);
  const [runningEval, setRunningEval] = useState(false);
  const [evalError, setEvalError] = useState<string | null>(null);

  const loadAll = async () => {
    const [o, r] = await Promise.all([api.getObservability(), api.listEvalReports()]);
    setObs(o);
    setReports(r);
  };

  useEffect(() => {
    loadAll().catch(() => {});
  }, []);

  const handleRunEval = async (liveLlm: boolean) => {
    if (liveLlm && !llmConfigured) {
      setEvalError('请先点击右上角「模型设置」填入 DeepSeek API Key，即可直接在本页面实跑 DeepSeek Live Eval。');
      return;
    }
    setRunningEval(true);
    setEvalError(null);
    try {
      const report = await api.runEval(liveLlm, liveLlm ? 3 : 15);
      setReports((prev) => [report, ...prev]);
      const o = await api.getObservability();
      setObs(o);
    } catch (e) {
      setEvalError(e instanceof Error ? e.message : 'Eval 运行失败');
    } finally {
      setRunningEval(false);
    }
  };

  const handleResetCircuit = async () => {
    await api.resetCircuit();
    await loadAll();
  };

  const latestReport = reports[0];

  const handleDownloadEvalMd = () => {
    if (!latestReport) return;
    const lines = [
      '# CogniAtlas v2.1 · Agent Reliability Eval Report',
      '',
      `> Generated: \`${latestReport.createdAt}\` | Report ID: \`${latestReport.reportId}\` | Model: \`${latestReport.model}\` | Mode: \`${latestReport.mode}\``,
      '',
      '| Metric | Measured Value |',
      '|---|---:|',
      `| Benchmark Cases | **${latestReport.caseCount}** |`,
      `| First-Pass Valid Rate | **${latestReport.firstPassRate}%** |`,
      `| Post-Reflector + Fallback Final Availability | **${latestReport.finalSuccessRate}%** |`,
      `| Acyclic DAG Guarantee | **${latestReport.acyclicRate}%** |`,
      `| Citation Grounding Hit Rate | **${latestReport.citationHitRate}%** |`,
      `| P50 / P95 Latency | **${latestReport.p50LatencyMs} ms / ${latestReport.p95LatencyMs} ms** |`,
      `| Avg Total Tokens / Plan | **${latestReport.avgTotalTokens}** |`,
      '',
      '| Case | Domain | Pipeline | First-Pass | Repairs | Fallback | Acyclic | Citation | Tokens | Latency |',
      '|---|---|---|---:|---:|---:|---:|---:|---:|---:|',
      ...latestReport.cases.map(
        (c) =>
          `| ${c.caseId} | ${c.domain} | \`${c.mode}\` | ${c.firstPassValid ? 'PASS' : 'REPAIRED'} | ${c.repairAttempts} | ${c.usedFallback ? 'YES' : 'NO'} | ${c.acyclic ? 'YES' : 'NO'} | ${c.citationHitRate}% | ${c.totalTokens} | ${c.latencyMs}ms |`
      ),
    ];
    downloadTextFile(`EVAL_REPORT-${latestReport.reportId}.md`, lines.join('\n'), 'text/markdown;charset=utf-8');
  };

  return (
    <div className="page-pad">
      {!isBackendOnline() && (
        <div className="card" style={{ padding: '10px 14px', borderColor: 'rgba(167, 139, 250, 0.35)', background: 'rgba(167, 139, 250, 0.08)', fontSize: 12.5, color: 'var(--text-secondary)' }}>
          <strong style={{ color: 'var(--accent-violet)' }}>浏览器直连可观测 & 实测基准</strong>：在右上角「模型设置」保存 DeepSeek Key 后，本页会实时审计每一笔浏览器直连调用的延迟与 Token，并支持直接点击右侧 <strong>「运行真实 DeepSeek Live Eval (3 例)」</strong>！默认展示本仓库真实跑出的 15 场景基准报告。
        </div>
      )}
      {/* Gateway Telemetry */}
      <div className="card">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 14 }}>
          <h2 className="card-title" style={{ margin: 0 }}>
            <Gauge size={17} color="#38bdf8" /> LLM 网关治理与可观测看板
          </h2>
          <div style={{ display: 'flex', gap: 8 }}>
            {obs && obs.circuitState !== 'CLOSED' && obs.circuitState !== 'OFFLINE_DEMO' && (
              <button className="btn btn-emerald btn-sm" onClick={handleResetCircuit}>
                <ShieldCheck size={14} /> 重置熔断器
              </button>
            )}
            <button className="btn btn-ghost btn-sm" onClick={() => loadAll()}>
              <RefreshCw size={13} /> 刷新指标
            </button>
          </div>
        </div>

        <div className="grid-4">
          <div className="stat-box">
            <div className="stat-val" style={{ color: obs?.circuitState === 'CLOSED' ? '#34d399' : '#fbbf24' }}>
              {obs?.circuitState || '—'}
            </div>
            <div className="stat-key">熔断器状态（连续失败 {obs?.consecutiveFailures ?? 0}）</div>
          </div>
          <div className="stat-box">
            <div className="stat-val" style={{ color: '#38bdf8' }}>{obs?.successRate ?? 100}%</div>
            <div className="stat-key">调用成功率（共 {obs?.totalCalls ?? 0} 次 · 降级率 {obs?.fallbackRate ?? 0}%）</div>
          </div>
          <div className="stat-box">
            <div className="stat-val" style={{ color: '#a78bfa' }}>{obs?.avgLatencyMs ?? 0}ms</div>
            <div className="stat-key">平均响应延迟 · 剩余限流令牌 {obs?.remainingRateBudget ?? 0}</div>
          </div>
          <div className="stat-box">
            <div className="stat-val" style={{ color: '#34d399' }}>
              {((obs?.totalPromptTokens ?? 0) + (obs?.totalCompletionTokens ?? 0)).toLocaleString()}
            </div>
            <div className="stat-key">累计 Tokens (in {obs?.totalPromptTokens ?? 0} / out {obs?.totalCompletionTokens ?? 0})</div>
          </div>
        </div>
      </div>

      {/* Eval Benchmark Runner */}
      <div className="card">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: 10, marginBottom: 14 }}>
          <div>
            <h2 className="card-title" style={{ margin: 0 }}>
              <FlaskConical size={17} color="#a78bfa" /> 自动化 Eval 可靠性评测流水线
            </h2>
            <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 4 }}>
              支持 15 场景故障注入压力测试（验证成环/虚假引文/缺题修复）与真实 DeepSeek 线上端到端评测。
            </div>
          </div>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <button className="btn btn-primary btn-sm" disabled={runningEval} onClick={() => handleRunEval(false)}>
              <Play size={13} /> {runningEval ? '评测运行中...' : '运行 15 场景故障注入 Eval'}
            </button>
            <button
              className="btn btn-emerald btn-sm"
              disabled={runningEval || !llmConfigured}
              onClick={() => handleRunEval(true)}
              title={llmConfigured ? '使用 DeepSeek 实跑 3 个基准用例' : '请先在右上角设置中配置 DeepSeek API Key'}
            >
              <Zap size={13} /> 运行真实 DeepSeek Live Eval (3 例)
            </button>
            {latestReport && (
              <button className="btn btn-ghost btn-sm" onClick={handleDownloadEvalMd} title="下载 Markdown 评测报告用于 GitHub / 简历">
                <Download size={13} /> 导出 EVAL_REPORT.md
              </button>
            )}
          </div>
        </div>

        {evalError && <div className="badge badge-rose" style={{ marginBottom: 12 }}>{evalError}</div>}

        {latestReport ? (
          <>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 12, flexWrap: 'wrap' }}>
              <span className="badge badge-cyan">{latestReport.reportId}</span>
              <span className="badge badge-violet">{latestReport.model}</span>
              <span className="badge">{latestReport.mode}</span>
              <span className="mono" style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>
                P50={latestReport.p50LatencyMs}ms · P95={latestReport.p95LatencyMs}ms · AvgTokens={latestReport.avgTotalTokens}
              </span>
            </div>

            <div className="grid-4" style={{ marginBottom: 14 }}>
              <div className="stat-box">
                <div className="stat-val" style={{ color: '#fbbf24' }}>{latestReport.firstPassRate}%</div>
                <div className="stat-key">首次生成直接合法率（基线）</div>
              </div>
              <div className="stat-box">
                <div className="stat-val" style={{ color: '#34d399' }}>{latestReport.finalSuccessRate}%</div>
                <div className="stat-key">Reflector + 兜底最终可用率</div>
              </div>
              <div className="stat-box">
                <div className="stat-val" style={{ color: '#38bdf8' }}>{latestReport.acyclicRate}%</div>
                <div className="stat-key">DAG 绝对无环保障率</div>
              </div>
              <div className="stat-box">
                <div className="stat-val" style={{ color: '#a78bfa' }}>{latestReport.citationHitRate}%</div>
                <div className="stat-key">文档溯源引文命中率</div>
              </div>
            </div>

            <div style={{ overflowX: 'auto' }}>
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Case</th>
                    <th>领域</th>
                    <th>模式</th>
                    <th>首次合法</th>
                    <th>修复次数</th>
                    <th>兜底触发</th>
                    <th>DAG 无环</th>
                    <th>溯源率</th>
                    <th>Tokens</th>
                    <th>耗时</th>
                  </tr>
                </thead>
                <tbody>
                  {latestReport.cases.map((c) => (
                    <tr key={c.caseId}>
                      <td className="mono">{c.caseId}</td>
                      <td>{c.domain}</td>
                      <td><span className="badge">{c.mode}</span></td>
                      <td><span className={`badge ${c.firstPassValid ? 'badge-emerald' : 'badge-amber'}`}>{c.firstPassValid ? 'PASS' : 'REPAIRED'}</span></td>
                      <td className="mono">{c.repairAttempts}</td>
                      <td className="mono">{c.usedFallback ? 'YES' : 'NO'}</td>
                      <td><span className="badge badge-emerald">{c.acyclic ? 'ACYCLIC' : 'CYCLE'}</span></td>
                      <td className="mono">{c.citationHitRate}%</td>
                      <td className="mono">{c.totalTokens}</td>
                      <td className="mono">{c.latencyMs}ms</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        ) : (
          <div style={{ padding: '24px 12px', textAlign: 'center', color: 'var(--text-muted)', border: '1px dashed var(--border-subtle)', borderRadius: 10 }}>
            <BarChart3 size={24} style={{ marginBottom: 6, opacity: 0.6 }} />
            <div>点击上方按钮即可一键执行 15 场景压力评测或真实 DeepSeek 端到端 Eval。</div>
          </div>
        )}
      </div>

      {/* Audit Log Table */}
      <div className="card">
        <h3 className="card-title"><Activity size={16} color="#34d399" /> LLM 调用审计日志（最近 25 条）</h3>
        {!obs || obs.recentLogs.length === 0 ? (
          <div style={{ color: 'var(--text-muted)', fontSize: 13 }}>暂无大模型调用日志；配置 DeepSeek Key 并测试连接或发起规划后将在此实时审计。</div>
        ) : (
          <div style={{ overflowX: 'auto' }}>
            <table className="data-table">
              <thead>
                <tr>
                  <th>操作</th>
                  <th>模型</th>
                  <th>状态</th>
                  <th>Prompt / Comp Tokens</th>
                  <th>延迟</th>
                  <th>错误码</th>
                  <th>时间</th>
                </tr>
              </thead>
              <tbody>
                {obs.recentLogs.map((l) => (
                  <tr key={l.id}>
                    <td><span className="badge badge-cyan">{l.operation}</span></td>
                    <td className="mono">{l.model}</td>
                    <td>
                      <span className={`badge ${l.success ? 'badge-emerald' : 'badge-rose'}`}>
                        {l.success ? 'OK' : l.fallbackTriggered ? 'FALLBACK' : 'ERR'}
                      </span>
                    </td>
                    <td className="mono">{l.promptTokens} / {l.completionTokens}</td>
                    <td className="mono">{l.latencyMs}ms</td>
                    <td className="mono">{l.errorCode || '—'}</td>
                    <td className="mono" style={{ fontSize: 11 }}>{l.createdAt.slice(0, 19).replace('T', ' ')}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
};
