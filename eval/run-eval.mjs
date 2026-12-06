#!/usr/bin/env node
/**
 * CogniAtlas Offline / Live Eval Runner
 * Usage:
 *   node eval/run-eval.mjs --url http://127.0.0.1:8180 --mode deterministic
 *   node eval/run-eval.mjs --url http://127.0.0.1:8180 --mode live --cases 5
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const getArg = (flag, fallback) => {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : fallback;
};

const baseUrl = getArg('--url', 'http://127.0.0.1:8180').replace(/\/$/, '');
const mode = getArg('--mode', 'deterministic');
const maxCases = Number(getArg('--cases', mode === 'live' ? '5' : '15'));

async function main() {
  console.log(`[CogniAtlas Eval] Triggering ${mode} benchmark (${maxCases} cases) against ${baseUrl} ...`);
  const resp = await fetch(`${baseUrl}/api/eval/run`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ liveLlm: mode === 'live', maxCases })
  });

  if (!resp.ok) {
    throw new Error(`HTTP ${resp.status}: ${await resp.text()}`);
  }
  const report = await resp.json();

  const md = formatMarkdown(report);
  const outPath = path.join(__dirname, 'EVAL_REPORT.md');
  fs.writeFileSync(outPath, md, 'utf8');
  console.log(`\nReport written to ${outPath}`);
  console.log(`- Model: ${report.model} (${report.mode})`);
  console.log(`- First-Pass Valid Rate : ${report.firstPassRate}%`);
  console.log(`- Final Success Rate    : ${report.finalSuccessRate}%`);
  console.log(`- Acyclic DAG Guarantee : ${report.acyclicRate}%`);
  console.log(`- Citation Hit Rate     : ${report.citationHitRate}%`);
  console.log(`- Latency P50 / P95     : ${report.p50LatencyMs} ms / ${report.p95LatencyMs} ms`);
}

function formatMarkdown(r) {
  const lines = [
    '# CogniAtlas v2.0 · Agent Reliability Eval Report',
    '',
    `> Generated: \`${r.createdAt}\` | Report ID: \`${r.reportId}\` | Model: \`${r.model}\` | Mode: \`${r.mode}\``,
    '',
    '## Summary Metrics',
    '',
    '| Metric | Measured Value | Engineering Target |',
    '|---|---:|---|',
    `| Benchmark Cases | **${r.caseCount}** | Cross-domain Goal + Document-to-DAG |`,
    `| First-Pass Schema & DAG Valid Rate | **${r.firstPassRate}%** | Baseline before Reflector self-repair |`,
    `| Post-Reflector + Fallback Final Availability | **${r.finalSuccessRate}%** | ≥ 99% end-to-end reliability |`,
    `| Guaranteed Acyclic DAG Rate | **${r.acyclicRate}%** | 100% (Kahn + DFS 3-color cycle break) |`,
    `| Citation Grounding Hit Rate | **${r.citationHitRate}%** | 100% valid chunk_id binding |`,
    `| P50 / P95 Latency | **${r.p50LatencyMs} ms / ${r.p95LatencyMs} ms** | Bounded latency with retry cap |`,
    `| Avg Total Tokens / Plan | **${r.avgTotalTokens}** | Budgeted structured JSON output |`,
    '',
    '## Per-Case Breakdown',
    '',
    '| Case | Domain | Pipeline | First-Pass | Repairs | Fallback | Acyclic | Citation | Tokens | Latency |',
    '|---|---|---|---:|---:|---:|---:|---:|---:|---:|',
    ...r.cases.map(c =>
      `| ${c.caseId} | ${c.domain} | \`${c.mode}\` | ${c.firstPassValid ? 'PASS' : 'FAIL'} | ${c.repairAttempts} | ${c.usedFallback ? 'YES' : 'NO'} | ${c.acyclic ? 'YES' : 'NO'} | ${c.citationHitRate}% | ${c.totalTokens} | ${c.latencyMs}ms |`
    ),
    ''
  ];
  return lines.join('\n');
}

main().catch(err => {
  console.error('[Eval Failed]', err.message);
  process.exit(1);
});
