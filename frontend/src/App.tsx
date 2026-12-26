import React, { useCallback, useEffect, useState } from 'react';
import {
  CheckCircle2,
  Compass,
  Copy,
  Cpu,
  Download,
  Gauge,
  LayoutDashboard,
  Network,
  RotateCcw,
  Settings,
  Sparkles,
  Upload,
} from 'lucide-react';
import {
  AtlasGraphResponse,
  DashboardSummary,
  LlmSettingsView,
  PlanDocument,
  PlanSummary,
} from './types';
import {
  api,
  exportLocalBackupJson,
  importLocalBackupJson,
  isBackendOnline,
  resetLocalState,
} from './api/client';
import { downloadTextFile } from './utils/export';
import { AtlasCanvas } from './components/AtlasCanvas';
import { NodeDrawer } from './components/NodeDrawer';
import { AgentStudio } from './components/AgentStudio';
import { TodayDashboard } from './components/TodayDashboard';
import { ObservabilityView } from './components/ObservabilityView';
import { SettingsModal } from './components/SettingsModal';

type ViewTab = 'atlas' | 'today' | 'studio' | 'observability';

export const App: React.FC = () => {
  const [view, setView] = useState<ViewTab>('atlas');
  const [plans, setPlans] = useState<PlanSummary[]>([]);
  const [activeSlug, setActiveSlug] = useState<string>('java-backend-agent-engineering');
  const [graph, setGraph] = useState<AtlasGraphResponse | null>(null);
  const [doc, setDoc] = useState<PlanDocument | null>(null);
  const [dashboard, setDashboard] = useState<DashboardSummary | null>(null);
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null);
  const [settings, setSettings] = useState<LlmSettingsView>({
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    configured: false,
    maskedApiKey: '',
    circuitState: 'CLOSED',
  });
  const [showSettings, setShowSettings] = useState(false);
  const [loading, setLoading] = useState(true);
  const [toast, setToast] = useState<string | null>(null);

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    window.setTimeout(() => setToast((cur) => (cur === msg ? null : cur)), 4200);
  }, []);

  const loadTopicData = useCallback(async (slug: string) => {
    const [g, d, dash] = await Promise.all([
      api.getAtlasGraph(slug),
      api.getPlanDocument(slug),
      api.getDashboard(slug),
    ]);
    setGraph(g);
    setDoc(d);
    setDashboard(dash);
  }, []);

  const refreshAll = useCallback(async (preferredSlug?: string) => {
    const [list, cfg] = await Promise.all([api.listPlans(), api.getSettings()]);
    setPlans(list);
    setSettings(cfg);
    const targetSlug = preferredSlug || (list.some((p) => p.slug === activeSlug) ? activeSlug : list[0]?.slug);
    if (targetSlug) {
      setActiveSlug(targetSlug);
      await loadTopicData(targetSlug);
    }
    setLoading(false);
  }, [activeSlug, loadTopicData]);

  useEffect(() => {
    refreshAll().catch(() => setLoading(false));
  }, []);

  const handleSelectPlan = async (slug: string) => {
    setActiveSlug(slug);
    setSelectedNodeId(null);
    await loadTopicData(slug);
  };

  const handleCloneActive = async () => {
    if (!activeSlug) return;
    const cloned = await api.clonePlan(activeSlug);
    await refreshAll(cloned.slug);
    showToast(`已克隆星图副本：${cloned.topic}`);
  };

  const handleExportBackup = () => {
    downloadTextFile(
      `cogniatlas-backup-${new Date().toISOString().slice(0, 10)}.json`,
      exportLocalBackupJson(),
      'application/json;charset=utf-8'
    );
    showToast('已导出本地星图与学习进度备份 JSON');
  };

  const handleImportBackup = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const text = await file.text();
      const res = importLocalBackupJson(text);
      await refreshAll();
      showToast(`导入成功：恢复 ${res.restoredPlans} 份自建星图与 ${res.restoredProgressTopics} 项进度`);
    } catch {
      showToast('备份文件格式无效，请选择 CogniAtlas JSON 备份');
    }
    e.target.value = '';
  };

  const handleResetLocal = async () => {
    resetLocalState();
    await refreshAll('java-backend-agent-engineering');
    showToast('已重置浏览器本地进度与自定义星图');
  };

  const selectedNodeDef = doc?.nodes.find((n) => n.id === selectedNodeId) || null;
  const selectedNodeLayout = graph?.nodes.find((n) => n.id === selectedNodeId) || null;

  return (
    <div className="app-shell">
      {/* Top Bar */}
      <header className="topbar">
        <div className="brand">
          <div className="brand-mark" aria-hidden="true">
            <Network size={18} />
          </div>
          <div>
            <div className="brand-title">
              CogniAtlas <span className="brand-version">v2.2</span>
            </div>
            <div className="brand-sub">Spring Boot 3.5 · ReAct · Hybrid RAG · MCP 2025-03-26 · FSRS</div>
          </div>
        </div>

        <nav className="nav-tabs" role="tablist" aria-label="主功能视图">
          <button className={`nav-tab ${view === 'atlas' ? 'active' : ''}`} role="tab" aria-selected={view === 'atlas'} onClick={() => setView('atlas')}>
            <Compass size={15} aria-hidden="true" /> 认知星图
          </button>
          <button className={`nav-tab ${view === 'today' ? 'active' : ''}`} role="tab" aria-selected={view === 'today'} onClick={() => setView('today')}>
            <LayoutDashboard size={15} aria-hidden="true" /> 今日与记忆曲线
          </button>
          <button className={`nav-tab ${view === 'studio' ? 'active' : ''}`} role="tab" aria-selected={view === 'studio'} onClick={() => setView('studio')}>
            <Cpu size={15} aria-hidden="true" /> Agent 规划台
          </button>
          <button className={`nav-tab ${view === 'observability' ? 'active' : ''}`} role="tab" aria-selected={view === 'observability'} onClick={() => setView('observability')}>
            <Gauge size={15} aria-hidden="true" /> 网关可观测 & Eval
          </button>
        </nav>

        <div className="topbar-right">
          <div className="status-pill" title="后端与模型网关状态">
            <span className={`status-dot ${!isBackendOnline() && !settings.configured ? 'demo' : settings.circuitState === 'OPEN' ? 'warn' : ''}`} />
            <span>
              {!isBackendOnline()
                ? settings.configured
                  ? `Direct · ${settings.model}`
                  : 'Static Demo'
                : settings.configured
                ? settings.model
                : 'Java Local · L1'}
            </span>
          </div>
          <button className="btn btn-sm" onClick={() => setShowSettings(true)}>
            <Settings size={14} aria-hidden="true" /> 模型设置
          </button>
        </div>
      </header>

      {/* Main Workspace */}
      <div className="workspace">
        {/* Left Sidebar */}
        <aside className="sidebar">
          <div className="side-section">
            <div className="side-label">
              <span>知识星图库 ({plans.length})</span>
              <button className="btn btn-ghost btn-sm" style={{ padding: '2px 7px', fontSize: 11 }} onClick={() => setView('studio')}>
                <Sparkles size={11} /> 新建
              </button>
            </div>
            <div className="plan-list">
              {plans.map((p) => (
                <button
                  key={p.slug}
                  className={`plan-item ${p.slug === activeSlug ? 'active' : ''}`}
                  onClick={() => handleSelectPlan(p.slug)}
                >
                  <div className="plan-item-title">
                    <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{p.topic}</span>
                  </div>
                  <div className="plan-item-meta">
                    <span>{p.passedCount}/{p.nodeCount} 点亮</span>
                    <span>{p.sourceType}</span>
                  </div>
                </button>
              ))}
            </div>
          </div>

          {graph && (
            <div className="side-section">
              <div className="side-label">
                <span>当前进度</span>
                <span className="mono">{graph.stats.masteryPercent}%</span>
              </div>
              <div className="progress-track">
                <div className="progress-fill" style={{ width: `${graph.stats.masteryPercent}%` }} />
              </div>
              <div className="stat-grid">
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#34d399' }}>{graph.stats.passedNodes}</div>
                  <div className="stat-key">已点亮</div>
                </div>
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#38bdf8' }}>{graph.stats.availableNodes}</div>
                  <div className="stat-key">可探索</div>
                </div>
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#94a3b8' }}>{graph.stats.lockedNodes}</div>
                  <div className="stat-key">迷雾锁死</div>
                </div>
                <div className="stat-box">
                  <div className="stat-val" style={{ color: '#fbbf24' }}>{graph.stats.decayingNodes}</div>
                  <div className="stat-key">记忆衰减</div>
                </div>
              </div>
              <button className="btn btn-ghost btn-sm" onClick={handleCloneActive}>
                <Copy size={13} /> 克隆当前星图为个人副本
              </button>
            </div>
          )}

          {!isBackendOnline() && (
            <div className="side-section">
              <div className="side-label">本地进度持久化</div>
              <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>
                星图、进度与 Eval 已自动保存在本机浏览器，刷新不丢失。
              </div>
              <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                <button className="btn btn-ghost btn-sm" style={{ flex: 1 }} onClick={handleExportBackup}>
                  <Download size={12} /> 导出
                </button>
                <label className="btn btn-ghost btn-sm" style={{ flex: 1, cursor: 'pointer' }}>
                  <Upload size={12} /> 导入
                  <input type="file" accept="application/json" hidden onChange={handleImportBackup} />
                </label>
                <button className="btn btn-ghost btn-sm" onClick={handleResetLocal} title="重置本地进度" aria-label="重置本地进度">
                  <RotateCcw size={12} />
                </button>
              </div>
            </div>
          )}

          <div className="side-section" style={{ marginTop: 'auto' }}>
            <div className="side-label">工程架构速览</div>
            <div style={{ fontSize: 11.5, color: 'var(--text-muted)', lineHeight: 1.65 }}>
              Spring Boot 3.5 · Redis Lua / CAS Limiter · Function Calling · Hybrid RAG (BM25+RRF) · Kahn DAG + FSRS-4.5 · OpenAPI
            </div>
          </div>
        </aside>

        {/* Primary View Pane */}
        <main className="main-pane">
          {loading ? (
            <div style={{ padding: 48, textAlign: 'center', color: 'var(--text-muted)' }}>正在加载认知星图引擎...</div>
          ) : view === 'atlas' && graph ? (
            <AtlasCanvas
              graph={graph}
              doc={doc}
              selectedNodeId={selectedNodeId}
              onSelectNode={(id) => setSelectedNodeId(id)}
            />
          ) : view === 'today' && graph && dashboard ? (
            <TodayDashboard
              graph={graph}
              dashboard={dashboard}
              onOpenNode={(id) => setSelectedNodeId(id)}
              onRefresh={() => loadTopicData(activeSlug)}
            />
          ) : view === 'studio' ? (
            <AgentStudio
              onPlanConfirmed={async (newSlug) => {
                await refreshAll(newSlug);
                setView('atlas');
                showToast('新认知星图已确认保存并持久化！');
              }}
            />
          ) : (
            <ObservabilityView llmConfigured={settings.configured} />
          )}
        </main>
      </div>

      {/* Node Slide-Over Drawer */}
      {selectedNodeDef && selectedNodeLayout && graph && (
        <NodeDrawer
          planSlug={activeSlug}
          nodeDef={selectedNodeDef}
          nodeLayout={selectedNodeLayout}
          sourceChunks={graph.sourceChunks || []}
          llmConfigured={settings.configured}
          onClose={() => setSelectedNodeId(null)}
          onProgressChanged={async (unlockedIds) => {
            await refreshAll(activeSlug);
            if (unlockedIds && unlockedIds.length > 0) {
              showToast(`节点点亮成功！新解锁下游星图节点：${unlockedIds.map((x) => x.toUpperCase()).join('、')}`);
            }
          }}
        />
      )}

      {/* Settings Modal */}
      {showSettings && (
        <SettingsModal
          settings={settings}
          onClose={() => setShowSettings(false)}
          onSaved={(next) => {
            setSettings(next);
            showToast(next.configured ? `已启用 ${next.model} 模型连接` : '配置已更新');
          }}
        />
      )}

      {/* Unlock / Status Toast */}
      {toast && (
        <div className="toast-banner" role="status" aria-live="polite">
          <CheckCircle2 size={17} color="#34d399" aria-hidden="true" />
          <span>{toast}</span>
        </div>
      )}
    </div>
  );
};

export default App;
