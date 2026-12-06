import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  Compass,
  Download,
  FileCode2,
  Image as ImageIcon,
  Layers,
  Lock,
  Maximize2,
  Search,
  Sparkles,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import { AtlasGraphResponse, AtlasNodeLayout, PlanDocument } from '../types';
import {
  buildClientAnkiTsv,
  buildClientObsidianMarkdown,
  downloadAtlasPosterPng,
  downloadTextFile,
} from '../utils/export';

interface AtlasCanvasProps {
  graph: AtlasGraphResponse;
  doc: PlanDocument | null;
  selectedNodeId: string | null;
  onSelectNode: (nodeId: string) => void;
}

const CARD_W = 236;
const CARD_H = 94;

function splitTitleTwoLines(title: string): [string, string | null] {
  const maxCharsPerLine = 14;
  if (title.length <= maxCharsPerLine) return [title, null];
  // Prefer splitting near punctuation / space / middle dot
  const breakChars = ['：', ':', '·', '、', '与', ' '];
  for (let i = 10; i <= Math.min(16, title.length - 2); i++) {
    if (breakChars.includes(title[i])) {
      const l1 = title.slice(0, i + (title[i] === ' ' ? 0 : 1)).trim();
      const rest = title.slice(i + 1).trim();
      return [l1, rest.length > 16 ? rest.slice(0, 15) + '…' : rest];
    }
  }
  const l1 = title.slice(0, maxCharsPerLine);
  const l2 = title.slice(maxCharsPerLine);
  return [l1, l2.length > 15 ? l2.slice(0, 14) + '…' : l2];
}

export const AtlasCanvas: React.FC<AtlasCanvasProps> = ({
  graph,
  doc,
  selectedNodeId,
  onSelectNode,
}) => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [scale, setScale] = useState(0.88);
  const [offset, setOffset] = useState({ x: 30, y: 20 });
  const [hoveredId, setHoveredId] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const draggingRef = useRef<{ active: boolean; startX: number; startY: number; origX: number; origY: number }>({
    active: false,
    startX: 0,
    startY: 0,
    origX: 0,
    origY: 0,
  });

  // Slightly widen horizontal spacing client-side if cards are 236px wide so edges always breathe cleanly
  const spacedNodes = useMemo(() => {
    const minX = Math.min(...graph.nodes.map((n) => n.x), 140);
    return graph.nodes.map((n) => ({
      ...n,
      rx: minX + (n.x - minX) * 1.12,
      ry: n.y * 1.06,
    }));
  }, [graph.nodes]);

  const nodeMap = useMemo(() => new Map(spacedNodes.map((n) => [n.id, n])), [spacedNodes]);

  const fitView = useCallback(() => {
    const el = containerRef.current;
    if (!el || spacedNodes.length === 0) return;
    const vw = el.clientWidth || 1000;
    const vh = el.clientHeight || 620;

    const minX = Math.min(...spacedNodes.map((n) => n.rx - CARD_W / 2));
    const maxX = Math.max(...spacedNodes.map((n) => n.rx + CARD_W / 2));
    const minY = Math.min(...spacedNodes.map((n) => n.ry - CARD_H / 2));
    const maxY = Math.max(...spacedNodes.map((n) => n.ry + CARD_H / 2));

    const contentW = Math.max(1, maxX - minX);
    const contentH = Math.max(1, maxY - minY);
    const padX = 56;
    const padTop = 104;
    const padBottom = 72;

    const fitScale = Math.max(
      0.42,
      Math.min(1.02, Math.min((vw - padX * 2) / contentW, (vh - padTop - padBottom) / contentH))
    );
    const nextX = (vw - contentW * fitScale) / 2 - minX * fitScale;
    const nextY = padTop + (vh - padTop - padBottom - contentH * fitScale) / 2 - minY * fitScale;

    setScale(Math.round(fitScale * 100) / 100);
    setOffset({ x: Math.round(nextX), y: Math.round(nextY) });
  }, [spacedNodes]);

  useEffect(() => {
    fitView();
    const el = containerRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => fitView());
    ro.observe(el);
    return () => ro.disconnect();
  }, [graph.slug, fitView]);

  const searchMatches = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return new Set<string>();
    return new Set(
      spacedNodes
        .filter(
          (n) =>
            n.title.toLowerCase().includes(q) ||
            n.id.toLowerCase().includes(q) ||
            n.groupName.toLowerCase().includes(q)
        )
        .map((n) => n.id)
    );
  }, [searchQuery, spacedNodes]);

  const activeFocusId = hoveredId || selectedNodeId;
  const highlightedIds = useMemo(() => {
    if (searchQuery.trim()) return searchMatches;
    if (!activeFocusId) return new Set<string>();
    const set = new Set<string>([activeFocusId]);
    const walkParents = (id: string) => {
      const n = nodeMap.get(id);
      if (!n) return;
      for (const p of n.parents) {
        if (!set.has(p)) {
          set.add(p);
          walkParents(p);
        }
      }
    };
    const walkChildren = (id: string) => {
      const n = nodeMap.get(id);
      if (!n) return;
      for (const c of n.children) {
        if (!set.has(c)) {
          set.add(c);
          walkChildren(c);
        }
      }
    };
    walkParents(activeFocusId);
    walkChildren(activeFocusId);
    return set;
  }, [activeFocusId, nodeMap, searchMatches, searchQuery]);

  const handlePointerDown = (e: React.PointerEvent<SVGSVGElement>) => {
    if ((e.target as HTMLElement).closest('[data-node-card="true"]')) return;
    draggingRef.current = {
      active: true,
      startX: e.clientX,
      startY: e.clientY,
      origX: offset.x,
      origY: offset.y,
    };
    (e.currentTarget as Element).setPointerCapture(e.pointerId);
  };

  const handlePointerMove = (e: React.PointerEvent<SVGSVGElement>) => {
    if (!draggingRef.current.active) return;
    setOffset({
      x: draggingRef.current.origX + (e.clientX - draggingRef.current.startX),
      y: draggingRef.current.origY + (e.clientY - draggingRef.current.startY),
    });
  };

  const handlePointerUp = () => {
    draggingRef.current.active = false;
  };

  const handleWheel = (e: React.WheelEvent<SVGSVGElement>) => {
    e.preventDefault();
    const delta = e.deltaY > 0 ? -0.08 : 0.08;
    setScale((s) => Math.max(0.35, Math.min(1.8, Math.round((s + delta) * 100) / 100)));
  };

  const nodeStrokeColor = (n: AtlasNodeLayout) => {
    if (n.decaying) return '#fbbf24';
    if (n.state === 'overlearned' || n.state === 'passed') return '#34d399';
    if (n.state === 'locked') return '#334155';
    return '#38bdf8';
  };

  const stateLabel = (n: AtlasNodeLayout) => {
    if (n.decaying) return '记忆衰减 · 需抢救';
    switch (n.state) {
      case 'overlearned': return '深度内化';
      case 'passed': return '已点亮';
      case 'in_progress': return '攻克中';
      case 'available': return '可探索';
      default: return '前置未解锁';
    }
  };

  const handleExportObsidian = () => {
    if (!doc) return;
    downloadTextFile(`${doc.slug}-obsidian.md`, buildClientObsidianMarkdown(doc, graph), 'text/markdown;charset=utf-8');
  };

  const handleExportAnki = () => {
    if (!doc) return;
    downloadTextFile(`${doc.slug}-anki.tsv`, buildClientAnkiTsv(doc), 'text/tab-separated-values;charset=utf-8');
  };

  const hasFilter = Boolean(activeFocusId || searchQuery.trim());

  return (
    <div ref={containerRef} className="atlas-container">
      {/* Top HUD */}
      <div className="atlas-hud-top">
        <div className="atlas-hud-card">
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4, flexWrap: 'wrap' }}>
            <Compass size={16} color="#38bdf8" aria-hidden="true" />
            <strong style={{ fontSize: 15 }}>{graph.topic}</strong>
            <span className="badge badge-cyan">{graph.stats.passedNodes}/{graph.stats.totalNodes} 点亮</span>
            {graph.stats.decayingNodes > 0 && (
              <span className="badge badge-amber">
                <AlertTriangle size={11} aria-hidden="true" /> {graph.stats.decayingNodes} 衰减
              </span>
            )}
          </div>
          <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>
            已自动居中适配全图 · 点击任意节点进入精读 / 三题自测 / Function Calling 费曼道场。
          </div>
        </div>

        <div className="atlas-controls">
          <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
            <Search size={13} color="#94a3b8" style={{ position: 'absolute', left: 8, pointerEvents: 'none' }} aria-hidden="true" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="搜节点..."
              aria-label="搜索星图节点"
              style={{
                width: 120,
                padding: '4px 8px 4px 26px',
                borderRadius: 7,
                border: '1px solid var(--border-subtle)',
                background: 'var(--bg-canvas)',
                fontSize: 12,
              }}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && searchMatches.size > 0) {
                  const first = Array.from(searchMatches)[0];
                  onSelectNode(first);
                }
              }}
            />
          </div>
          <button className="btn btn-ghost btn-sm" onClick={() => setScale((s) => Math.min(1.8, s + 0.15))} aria-label="放大星图" title="放大">
            <ZoomIn size={15} />
          </button>
          <button className="btn btn-ghost btn-sm" onClick={() => setScale((s) => Math.max(0.35, s - 0.15))} aria-label="缩小星图" title="缩小">
            <ZoomOut size={15} />
          </button>
          <button className="btn btn-ghost btn-sm" onClick={fitView} aria-label="自动适配全图" title="居中适配全图">
            <Maximize2 size={15} />
          </button>
          <span style={{ width: 1, height: 18, background: 'var(--border-subtle)', margin: '0 2px' }} />
          <button className="btn btn-ghost btn-sm" onClick={() => downloadAtlasPosterPng(graph)} title="导出高清认知星图海报">
            <ImageIcon size={14} aria-hidden="true" /> 导出海报
          </button>
          <button className="btn btn-ghost btn-sm" onClick={handleExportObsidian} disabled={!doc} title="导出 Obsidian 双链笔记">
            <FileCode2 size={14} aria-hidden="true" /> Obsidian
          </button>
          <button className="btn btn-ghost btn-sm" onClick={handleExportAnki} disabled={!doc} title="导出 Anki 复习牌组">
            <Download size={14} aria-hidden="true" /> Anki
          </button>
        </div>
      </div>

      {/* Interactive SVG Star-Map */}
      <svg
        width="100%"
        height="100%"
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={handlePointerUp}
        onWheel={handleWheel}
        style={{ cursor: draggingRef.current.active ? 'grabbing' : 'grab', display: 'block' }}
        role="img"
        aria-label={`${graph.topic} 知识依赖星图`}
      >
        <defs>
          <filter id="glowCyan" x="-30%" y="-30%" width="160%" height="160%">
            <feGaussianBlur stdDeviation="4" result="blur" />
            <feMerge>
              <feMergeNode in="blur" />
              <feMergeNode in="SourceGraphic" />
            </feMerge>
          </filter>
          <marker id="arrowActive" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#34d399" />
          </marker>
          <marker id="arrowUnlocked" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#38bdf8" />
          </marker>
          <marker id="arrowLocked" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M 0 1 L 10 5 L 0 9 z" fill="#475569" />
          </marker>
        </defs>

        <g transform={`translate(${offset.x}, ${offset.y}) scale(${scale})`}>
          {/* Dependency Edges */}
          {graph.edges.map((e) => {
            const s = nodeMap.get(e.from);
            const t = nodeMap.get(e.to);
            if (!s || !t) return null;
            const x1 = s.rx + CARD_W / 2 + 2;
            const y1 = s.ry;
            const x2 = t.rx - CARD_W / 2 - 4;
            const y2 = t.ry;
            const mx = (x1 + x2) / 2;
            const isHi = !hasFilter || (highlightedIds.has(e.from) && highlightedIds.has(e.to));
            const stroke = e.active ? '#34d399' : e.unlocked ? '#38bdf8' : '#334155';
            const marker = e.active ? 'url(#arrowActive)' : e.unlocked ? 'url(#arrowUnlocked)' : 'url(#arrowLocked)';

            return (
              <path
                key={`${e.from}->${e.to}`}
                d={`M ${x1} ${y1} C ${mx} ${y1}, ${mx} ${y2}, ${x2} ${y2}`}
                fill="none"
                stroke={stroke}
                strokeWidth={e.active ? 2.5 : e.unlocked ? 2.0 : 1.3}
                strokeDasharray={e.active || e.unlocked ? undefined : '5 5'}
                className={e.active || e.unlocked ? 'edge-flow' : undefined}
                opacity={isHi ? (e.active ? 0.95 : 0.76) : 0.16}
                markerEnd={marker}
              />
            );
          })}

          {/* Constellation Nodes */}
          {spacedNodes.map((n) => {
            const stroke = nodeStrokeColor(n);
            const isSelected = n.id === selectedNodeId;
            const isDimmed = hasFilter && !highlightedIds.has(n.id);
            const isAvailable = n.state === 'available' || n.state === 'in_progress';
            const isPassed = n.state === 'passed' || n.state === 'overlearned';
            const [line1, line2] = splitTitleTwoLines(n.title);

            return (
              <g
                key={n.id}
                data-node-card="true"
                transform={`translate(${n.rx - CARD_W / 2}, ${n.ry - CARD_H / 2})`}
                opacity={isDimmed ? 0.25 : 1}
                style={{ cursor: 'pointer', transition: 'opacity 160ms ease' }}
                onClick={() => onSelectNode(n.id)}
                onMouseEnter={() => setHoveredId(n.id)}
                onMouseLeave={() => setHoveredId(null)}
                role="button"
                tabIndex={0}
                aria-label={`${n.id} ${n.title}，状态：${stateLabel(n)}`}
                onKeyDown={(ev) => {
                  if (ev.key === 'Enter' || ev.key === ' ') {
                    ev.preventDefault();
                    onSelectNode(n.id);
                  }
                }}
              >
                {(isAvailable || n.decaying) && (
                  <rect
                    x={-4}
                    y={-4}
                    width={CARD_W + 8}
                    height={CARD_H + 8}
                    rx={16}
                    fill="none"
                    stroke={n.decaying ? '#fbbf24' : '#38bdf8'}
                    strokeWidth={1.6}
                    className="node-pulse"
                  />
                )}

                <rect
                  x={0}
                  y={0}
                  width={CARD_W}
                  height={CARD_H}
                  rx={13}
                  fill={n.state === 'locked' ? '#0b101d' : '#10192d'}
                  stroke={isSelected ? '#f8fafc' : stroke}
                  strokeWidth={isSelected ? 2.4 : isPassed ? 2 : 1.5}
                  strokeDasharray={n.state === 'locked' ? '5 4' : undefined}
                  filter={isPassed || isSelected ? 'url(#glowCyan)' : undefined}
                />

                <rect x={1} y={1} width={CARD_W - 2} height={4} rx={2} fill={n.state === 'locked' ? '#334155' : n.groupColor} opacity={0.9} />

                <text x={14} y={23} fill={stroke} fontSize={11} fontWeight={700} fontFamily="var(--font-mono)">
                  {n.id.toUpperCase()} · {n.groupName}
                </text>

                {n.citationIds.length > 0 && (
                  <g transform={`translate(${CARD_W - 56}, 10)`}>
                    <rect width={44} height={17} rx={8} fill="rgba(167,139,250,0.2)" stroke="rgba(167,139,250,0.5)" strokeWidth={0.8} />
                    <text x={22} y={12} textAnchor="middle" fill="#c4b5fd" fontSize={9.5} fontFamily="var(--font-mono)">
                      [{n.citationIds[0]}]
                    </text>
                  </g>
                )}

                {/* 2-line complete title without awkward ellipsis truncation */}
                <text x={14} y={line2 ? 43 : 51} fill={n.state === 'locked' ? '#94a3b8' : '#f1f5f9'} fontSize={13.2} fontWeight={600}>
                  {line1}
                </text>
                {line2 && (
                  <text x={14} y={61} fill={n.state === 'locked' ? '#64748b' : '#e2e8f0'} fontSize={12.8} fontWeight={600}>
                    {line2}
                  </text>
                )}

                <text x={14} y={81} fill={n.decaying ? '#fbbf24' : '#94a3b8'} fontSize={10.5} fontFamily="var(--font-mono)">
                  {stateLabel(n)}
                  {n.stability > 0 ? ` · S=${n.stability}d · R=${Math.round(n.retrievability * 100)}%` : ` · L${n.difficulty}`}
                </text>
              </g>
            );
          })}
        </g>
      </svg>

      {/* Semantic Legend */}
      <div className="atlas-legend">
        <span className="legend-item"><Lock size={12} color="#64748b" aria-hidden="true" /> 迷雾锁死</span>
        <span className="legend-item"><Compass size={12} color="#38bdf8" aria-hidden="true" /> 可探索 / 脉冲</span>
        <span className="legend-item"><CheckCircle2 size={12} color="#34d399" aria-hidden="true" /> 已点亮掌握</span>
        <span className="legend-item"><AlertTriangle size={12} color="#fbbf24" aria-hidden="true" /> FSRS 遗忘预警</span>
        <span className="legend-item"><Sparkles size={12} color="#c4b5fd" aria-hidden="true" /> [Cxx] 原文溯源锚点</span>
        <span className="legend-item"><Layers size={12} color="#94a3b8" aria-hidden="true" /> 滚轮缩放 · 拖拽画布</span>
      </div>
    </div>
  );
};
