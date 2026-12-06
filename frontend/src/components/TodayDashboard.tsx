import React from 'react';
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  CalendarDays,
  CheckCircle2,
  Flame,
  ShieldAlert,
  TrendingDown,
} from 'lucide-react';
import { AtlasGraphResponse, DashboardSummary } from '../types';
import { api } from '../api/client';

interface TodayDashboardProps {
  graph: AtlasGraphResponse;
  dashboard: DashboardSummary;
  onOpenNode: (nodeId: string) => void;
  onRefresh: () => Promise<void>;
}

export const TodayDashboard: React.FC<TodayDashboardProps> = ({
  graph,
  dashboard,
  onOpenNode,
  onRefresh,
}) => {
  const nodeTitle = (id: string) => graph.nodes.find((n) => n.id === id)?.title || id;

  // Build SVG retention decay curve polyline
  const forecast = dashboard.retentionForecast || [];
  const chartW = 540;
  const chartH = 155;
  const padL = 36;
  const padR = 16;
  const padT = 16;
  const padB = 26;
  const plotW = chartW - padL - padR;
  const plotH = chartH - padT - padB;

  const points = forecast
    .map((pt, i) => {
      const x = padL + (i / Math.max(1, forecast.length - 1)) * plotW;
      const y = padT + (1 - Math.max(0, Math.min(1, pt.predictedRetention))) * plotH;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(' ');

  const areaPoints = forecast.length
    ? `${padL},${padT + plotH} ${points} ${padL + plotW},${padT + plotH}`
    : '';

  const handleResolveSpot = async (id: string) => {
    await api.resolveBlindSpot(id);
    await onRefresh();
  };

  return (
    <div className="page-pad">
      {/* KPI strip */}
      <div className="grid-4">
        <div className="card" style={{ padding: 15 }}>
          <div className="side-label">星图掌握率</div>
          <div className="stat-val" style={{ color: '#34d399', fontSize: 24, marginTop: 6 }}>
            {dashboard.stats.masteryPercent}%
          </div>
          <div className="stat-key">{dashboard.stats.passedNodes} / {dashboard.stats.totalNodes} 节点点亮</div>
        </div>
        <div className="card" style={{ padding: 15 }}>
          <div className="side-label">平均记忆留存 R(t)</div>
          <div className="stat-val" style={{ color: '#38bdf8', fontSize: 24, marginTop: 6 }}>
            {Math.round(dashboard.stats.avgRetrievability * 100)}%
          </div>
          <div className="stat-key">FSRS 幂律遗忘模型实时估算</div>
        </div>
        <div className="card" style={{ padding: 15 }}>
          <div className="side-label">衰减预警节点</div>
          <div className="stat-val" style={{ color: dashboard.stats.decayingNodes > 0 ? '#fbbf24' : '#94a3b8', fontSize: 24, marginTop: 6 }}>
            {dashboard.stats.decayingNodes}
          </div>
          <div className="stat-key">留存低于 80% 自动推入急救队列</div>
        </div>
        <div className="card" style={{ padding: 15 }}>
          <div className="side-label">待清零认知盲区</div>
          <div className="stat-val" style={{ color: dashboard.openBlindSpots.length > 0 ? '#fb7185' : '#34d399', fontSize: 24, marginTop: 6 }}>
            {dashboard.openBlindSpots.length}
          </div>
          <div className="stat-key">由 L2 裁判与 L3 费曼考官自动沉淀</div>
        </div>
      </div>

      <div className="grid-2">
        {/* Priority Action Queue */}
        <div className="card">
          <h3 className="card-title"><Flame size={16} color="#fbbf24" /> 今日优先队列（到期抢救 + 可解锁前沿）</h3>
          {dashboard.dueQueue.length === 0 ? (
            <div style={{ color: 'var(--text-muted)', fontSize: 13 }}>全部节点均已完成或暂未到期，干得漂亮！</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {dashboard.dueQueue.map((p) => (
                <div
                  key={p.nodeId}
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 10,
                    padding: '10px 12px',
                    borderRadius: 10,
                    background: 'var(--bg-canvas)',
                    border: `1px solid ${p.decaying ? 'rgba(251, 191, 36, 0.45)' : 'var(--border-subtle)'}`,
                  }}
                >
                  <div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 3 }}>
                      <span className="badge badge-cyan">{p.nodeId.toUpperCase()}</span>
                      <strong style={{ fontSize: 13.5 }}>{nodeTitle(p.nodeId)}</strong>
                      {p.decaying && (
                        <span className="badge badge-amber"><AlertTriangle size={11} /> 遗忘抢救</span>
                      )}
                    </div>
                    <div className="mono" style={{ fontSize: 11, color: 'var(--text-muted)' }}>
                      状态 {p.state} · Stability={p.stability}d · Difficulty={p.difficulty} · R={Math.round(p.retrievability * 100)}%
                    </div>
                  </div>
                  <button className="btn btn-primary btn-sm" onClick={() => onOpenNode(p.nodeId)}>
                    去攻克 <ArrowRight size={13} />
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* FSRS 14-Day Retention Forecast Curve */}
        <div className="card">
          <h3 className="card-title"><TrendingDown size={16} color="#38bdf8" /> 未来 14 天 FSRS 记忆留存衰减预测</h3>
          <svg viewBox={`0 0 ${chartW} ${chartH}`} width="100%" style={{ display: 'block' }} role="img" aria-label="14天记忆留存率衰减预测曲线">
            <defs>
              <linearGradient id="retFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor="#38bdf8" stopOpacity="0.32" />
                <stop offset="100%" stopColor="#38bdf8" stopOpacity="0.02" />
              </linearGradient>
            </defs>
            {/* Reference lines */}
            {[100, 80, 60, 40].map((pct) => {
              const y = padT + (1 - pct / 100) * plotH;
              return (
                <g key={pct}>
                  <line x1={padL} y1={y} x2={padL + plotW} y2={y} stroke={pct === 80 ? 'rgba(251,191,36,0.35)' : 'rgba(148,163,184,0.14)'} strokeDasharray={pct === 80 ? '4 4' : undefined} />
                  <text x={padL - 6} y={y + 3} textAnchor="end" fontSize={10} fill="#94a3b8" fontFamily="var(--font-mono)">{pct}%</text>
                </g>
              );
            })}
            {areaPoints && <polygon points={areaPoints} fill="url(#retFill)" />}
            {points && <polyline fill="none" stroke="#38bdf8" strokeWidth={2.4} points={points} />}
            {forecast.map((pt, i) => {
              if (i % 3 !== 0 && i !== forecast.length - 1) return null;
              const x = padL + (i / Math.max(1, forecast.length - 1)) * plotW;
              return (
                <text key={pt.dayOffset} x={x} y={chartH - 6} textAnchor="middle" fontSize={10} fill="#94a3b8" fontFamily="var(--font-mono)">
                  {pt.dateLabel}
                </text>
              );
            })}
          </svg>
          <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 8 }}>
            琥珀色虚线为 80% 记忆抢救警戒线；通过费曼道场可大幅拉升节点 Stability，使衰减曲线趋于平缓。
          </div>

          {/* 30-day activity heatmap */}
          <div style={{ marginTop: 16 }}>
            <div className="side-label" style={{ marginBottom: 8 }}>
              <span><Activity size={12} style={{ verticalAlign: -2 }} /> 近 30 天全站学习热力</span>
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(15, 1fr)', gap: 4 }}>
              {dashboard.heatmap.map((cell) => {
                const bg =
                  cell.count === 0
                    ? 'rgba(148, 163, 184, 0.12)'
                    : cell.count === 1
                    ? 'rgba(56, 189, 248, 0.35)'
                    : cell.count <= 3
                    ? 'rgba(56, 189, 248, 0.65)'
                    : '#34d399';
                return (
                  <div
                    key={cell.date}
                    title={`${cell.date}: ${cell.count} 次考核${cell.count ? ` (均分 ${cell.avgScore})` : ''}`}
                    style={{ height: 18, borderRadius: 4, background: bg }}
                  />
                );
              })}
            </div>
          </div>
        </div>
      </div>

      {/* Blind Spot Radar + Topological Daily Schedule */}
      <div className="grid-2">
        <div className="card">
          <h3 className="card-title"><ShieldAlert size={16} color="#fb7185" /> 认知盲区错题雷达</h3>
          {dashboard.openBlindSpots.length === 0 ? (
            <div style={{ color: 'var(--text-muted)', fontSize: 13 }}>
              当前暂无未清零认知盲区。做题未通过或费曼追问卡壳时，AI 会自动提炼误区诊断并沉淀于此。
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {dashboard.openBlindSpots.map((b) => (
                <div key={b.id} style={{ padding: '10px 12px', borderRadius: 10, background: 'var(--bg-canvas)', border: '1px solid rgba(251, 113, 133, 0.3)' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                    <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                      <span className="badge badge-rose">{b.nodeId.toUpperCase()}</span>
                      <strong style={{ fontSize: 13 }}>{b.concept}</strong>
                    </div>
                    <div style={{ display: 'flex', gap: 6 }}>
                      <button className="btn btn-ghost btn-sm" onClick={() => onOpenNode(b.nodeId)}>复盘</button>
                      <button className="btn btn-emerald btn-sm" onClick={() => handleResolveSpot(b.id)}>
                        <CheckCircle2 size={12} /> 标记清零
                      </button>
                    </div>
                  </div>
                  <div style={{ fontSize: 12.5, color: 'var(--text-secondary)' }}>误区：{b.misconception}</div>
                  <div style={{ fontSize: 12, color: 'var(--accent-emerald)', marginTop: 3 }}>补救：{b.remediation}</div>
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="card">
          <h3 className="card-title"><CalendarDays size={16} color="#a78bfa" /> 拓扑学习排期与认知日记</h3>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8, maxHeight: 320, overflowY: 'auto' }}>
            {(graph.schedule || []).map((day) => {
              const journal = graph.journal?.find((j) => j.day === day.day);
              return (
                <div key={day.day} style={{ padding: '10px 12px', borderRadius: 10, background: 'var(--bg-canvas)', border: '1px solid var(--border-subtle)' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 5 }}>
                    <strong style={{ fontSize: 13 }}>{day.title}</strong>
                    <span className="badge">{day.total_minutes} min</span>
                  </div>
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: journal ? 6 : 0 }}>
                    {day.activities.map((a) => (
                      <button key={a.id} className="btn btn-ghost btn-sm" onClick={() => onOpenNode(a.node_id)}>
                        [{a.type}] {a.node_id.toUpperCase()} · {a.minutes}m
                      </button>
                    ))}
                  </div>
                  {journal && (
                    <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>
                      防踩坑：{journal.pitfall}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </div>
      </div>
    </div>
  );
};
