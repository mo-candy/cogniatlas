import { AtlasGraphResponse, PlanDocument } from '../types';

export function downloadTextFile(filename: string, content: string, mime = 'text/plain;charset=utf-8') {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}

export function buildClientObsidianMarkdown(doc: PlanDocument, graph: AtlasGraphResponse): string {
  const stateById = new Map(graph.nodes.map((n) => [n.id, n.state]));
  const lines: string[] = [
    `# ${doc.topic}`,
    '',
    `> ${doc.description}`,
    '',
    `- **Slug**: \`${doc.slug}\``,
    `- **Mastery**: ${graph.stats.passedNodes}/${graph.stats.totalNodes} (${graph.stats.masteryPercent}%)`,
    `- **Exported by**: CogniAtlas v2.0`,
    '',
    '## 认知依赖图谱（Obsidian 双链）',
    '',
  ];
  for (const n of doc.nodes) {
    const st = stateById.get(n.id);
    const box = st === 'passed' || st === 'overlearned' ? '[x]' : '[ ]';
    const parents = n.parents?.length ? ` ← 前置：${n.parents.map((p) => `[[${p}]]`).join(', ')}` : '';
    lines.push(`- ${box} [[${n.id} ${n.title}]]${parents}`);
  }
  lines.push('', '---', '');
  for (const n of doc.nodes) {
    lines.push(`## ${n.id} ${n.title}`, '', `**核心机制**：${n.summary}`, '');
    if (n.key_terms?.length) {
      lines.push(`**关键术语**：${n.key_terms.join(' · ')}`, '');
    }
    for (const q of n.questions || []) {
      lines.push(`- **[${q.kind}]** ${q.prompt}`);
      lines.push(`  - 参考要点：${q.reference}`);
    }
    lines.push('');
  }
  return lines.join('\n');
}

export function buildClientAnkiTsv(doc: PlanDocument): string {
  const rows = ['#separator:tab', '#html:false', '#tags column:3'];
  const clean = (s: string) => (s || '').replace(/[\t\r\n]+/g, ' ').trim();
  for (const n of doc.nodes) {
    for (const q of n.questions || []) {
      const front = `[${n.title} · ${q.kind}] ${clean(q.prompt)}`;
      const back = `${clean(q.reference)} | 关键词: ${(n.key_terms || []).join(', ')}`;
      rows.push(`${front}\t${back}\tcogniatlas ${doc.slug} ${n.group} ${q.kind}`);
    }
  }
  return rows.join('\n');
}

/**
 * Renders a crisp high-DPI Cognitive Atlas Achievement Poster (PNG) directly via Canvas2D
 * for sharing on GitHub / Xiaohongshu / Moments / portfolio.
 */
export function downloadAtlasPosterPng(graph: AtlasGraphResponse) {
  const width = 1200;
  const height = 740;
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  // Deep space background
  const grad = ctx.createLinearGradient(0, 0, width, height);
  grad.addColorStop(0, '#050814');
  grad.addColorStop(0.55, '#0b1328');
  grad.addColorStop(1, '#070b18');
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, width, height);

  // Subtle star grid
  ctx.fillStyle = 'rgba(148, 163, 184, 0.14)';
  for (let gx = 40; gx < width; gx += 40) {
    for (let gy = 40; gy < height; gy += 40) {
      ctx.fillRect(gx, gy, 1.5, 1.5);
    }
  }

  // Header
  ctx.fillStyle = '#38bdf8';
  ctx.font = '700 16px monospace';
  ctx.fillText('COGNIATLAS v2.1  //  COGNITIVE SKILL ATLAS POSTER', 48, 56);

  ctx.fillStyle = '#f8fafc';
  ctx.font = '700 34px "Microsoft YaHei", sans-serif';
  ctx.fillText(graph.topic, 48, 102);

  ctx.fillStyle = '#94a3b8';
  ctx.font = '400 15px "Microsoft YaHei", sans-serif';
  const desc = graph.description.length > 68 ? graph.description.slice(0, 68) + '…' : graph.description;
  ctx.fillText(desc, 48, 134);

  // Metric pills top-right
  const metrics = [
    { label: '点亮进度', value: `${graph.stats.passedNodes}/${graph.stats.totalNodes}`, color: '#34d399' },
    { label: '掌握率', value: `${graph.stats.masteryPercent}%`, color: '#38bdf8' },
    { label: '平均留存', value: `${Math.round(graph.stats.avgRetrievability * 100)}%`, color: '#a78bfa' },
  ];
  metrics.forEach((m, idx) => {
    const bx = 760 + idx * 134;
    ctx.fillStyle = 'rgba(20, 30, 51, 0.9)';
    ctx.strokeStyle = 'rgba(148, 163, 184, 0.25)';
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.roundRect(bx, 42, 122, 74, 12);
    ctx.fill();
    ctx.stroke();

    ctx.fillStyle = m.color;
    ctx.font = '700 24px monospace';
    ctx.fillText(m.value, bx + 16, 80);
    ctx.fillStyle = '#94a3b8';
    ctx.font = '500 12px "Microsoft YaHei", sans-serif';
    ctx.fillText(m.label, bx + 16, 102);
  });

  // Fit DAG into poster frame
  const minX = Math.min(...graph.nodes.map((n) => n.x), 0);
  const maxX = Math.max(...graph.nodes.map((n) => n.x), 800);
  const minY = Math.min(...graph.nodes.map((n) => n.y), 0);
  const maxY = Math.max(...graph.nodes.map((n) => n.y), 400);
  const padX = 110;
  const padTop = 210;
  const padBottom = 100;
  const scaleX = (width - padX * 2) / Math.max(1, maxX - minX);
  const scaleY = (height - padTop - padBottom) / Math.max(1, maxY - minY);
  const scale = Math.min(scaleX, scaleY, 1.15);

  const mapX = (x: number) => padX + (x - minX) * scale;
  const mapY = (y: number) => padTop + (y - minY) * scale;
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));

  // Edges
  for (const e of graph.edges) {
    const s = byId.get(e.from);
    const t = byId.get(e.to);
    if (!s || !t) continue;
    ctx.strokeStyle = e.active ? 'rgba(52, 211, 153, 0.8)' : e.unlocked ? 'rgba(56, 189, 248, 0.45)' : 'rgba(148, 163, 184, 0.2)';
    ctx.lineWidth = e.active ? 2.5 : 1.5;
    ctx.beginPath();
    ctx.moveTo(mapX(s.x), mapY(s.y));
    ctx.bezierCurveTo(
      (mapX(s.x) + mapX(t.x)) / 2, mapY(s.y),
      (mapX(s.x) + mapX(t.x)) / 2, mapY(t.y),
      mapX(t.x), mapY(t.y)
    );
    ctx.stroke();
  }

  // Nodes
  for (const n of graph.nodes) {
    const cx = mapX(n.x);
    const cy = mapY(n.y);
    const isPassed = n.state === 'passed' || n.state === 'overlearned';
    const color = n.decaying ? '#fbbf24' : isPassed ? '#34d399' : n.state === 'locked' ? '#475569' : '#38bdf8';

    ctx.beginPath();
    ctx.arc(cx, cy, 18, 0, Math.PI * 2);
    ctx.fillStyle = '#0e1526';
    ctx.fill();
    ctx.lineWidth = 3;
    ctx.strokeStyle = color;
    ctx.stroke();

    ctx.fillStyle = color;
    ctx.font = '700 11px monospace';
    ctx.textAlign = 'center';
    ctx.fillText(n.id.toUpperCase(), cx, cy + 4);

    ctx.fillStyle = n.state === 'locked' ? '#64748b' : '#e2e8f0';
    ctx.font = '600 12px "Microsoft YaHei", sans-serif';
    const shortTitle = n.title.length > 13 ? n.title.slice(0, 12) + '…' : n.title;
    ctx.fillText(shortTitle, cx, cy + 36);
  }

  // Footer
  ctx.textAlign = 'left';
  ctx.fillStyle = '#64748b';
  ctx.font = '500 13px monospace';
  ctx.fillText(`Generated by CogniAtlas Meta-Learning Agent · Java Spring Boot 3 + DAG + FSRS + Feynman  |  ${new Date().toISOString().slice(0, 10)}`, 48, height - 28);

  const a = document.createElement('a');
  a.download = `${graph.slug}-cognitive-atlas.png`;
  a.href = canvas.toDataURL('image/png');
  a.click();
}
