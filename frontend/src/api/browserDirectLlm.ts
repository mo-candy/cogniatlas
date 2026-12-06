import { LlmAuditRecord, LlmSettingsView } from '../types';

const STORAGE_KEY = 'cogniatlas:direct_llm_cfg_v1';
const AUDIT_KEY = 'cogniatlas:direct_llm_audit_v1';

export interface DirectLlmConfig {
  baseUrl: string;
  model: string;
  apiKey: string;
}

export interface DirectLlmResult {
  success: boolean;
  content: string;
  promptTokens: number;
  completionTokens: number;
  latencyMs: number;
  model: string;
  errorCode: string;
  errorMessage: string;
}

export function loadDirectConfig(): DirectLlmConfig {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      return {
        baseUrl: normalizeBaseUrl(parsed.baseUrl || 'https://api.deepseek.com/v1'),
        model: (parsed.model || 'deepseek-chat').trim(),
        apiKey: (parsed.apiKey || '').trim(),
      };
    }
  } catch {}
  return {
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    apiKey: '',
  };
}

export function saveDirectConfig(partial: { baseUrl?: string; model?: string; apiKey?: string }): LlmSettingsView {
  const prev = loadDirectConfig();
  const next: DirectLlmConfig = {
    baseUrl: normalizeBaseUrl(partial.baseUrl || prev.baseUrl),
    model: (partial.model || prev.model).trim(),
    apiKey: partial.apiKey && partial.apiKey.trim() ? partial.apiKey.trim() : prev.apiKey,
  };
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  } catch {}
  return toSettingsView(next);
}

export function toSettingsView(cfg: DirectLlmConfig): LlmSettingsView {
  const configured = Boolean(cfg.apiKey && cfg.apiKey.trim().length > 0);
  return {
    baseUrl: cfg.baseUrl,
    model: cfg.model,
    configured,
    maskedApiKey: maskKey(cfg.apiKey),
    circuitState: configured ? 'DIRECT_READY' : 'STATIC_SHOWCASE',
  };
}

export function isDirectConfigured(): boolean {
  return loadDirectConfig().apiKey.trim().length > 0;
}

export function loadDirectAuditLogs(): LlmAuditRecord[] {
  try {
    const raw = localStorage.getItem(AUDIT_KEY);
    if (raw) return JSON.parse(raw) as LlmAuditRecord[];
  } catch {}
  return [];
}

function appendDirectAudit(rec: LlmAuditRecord) {
  try {
    const list = [rec, ...loadDirectAuditLogs()].slice(0, 40);
    localStorage.setItem(AUDIT_KEY, JSON.stringify(list));
  } catch {}
}

export async function directChat(
  operation: string,
  messages: { role: 'system' | 'user' | 'assistant'; content: string }[],
  jsonMode = true,
  temperature = 0.3,
  runId: string | null = null
): Promise<DirectLlmResult> {
  const cfg = loadDirectConfig();
  if (!cfg.apiKey) {
    return {
      success: false,
      content: '',
      promptTokens: 0,
      completionTokens: 0,
      latencyMs: 0,
      model: cfg.model,
      errorCode: 'NOT_CONFIGURED',
      errorMessage: '请先在右上角「模型设置」填入 DeepSeek API Key',
    };
  }

  const endpoint = `${cfg.baseUrl}/chat/completions`;
  const start = performance.now();
  let lastCode = 'NETWORK_ERROR';
  let lastMsg = '请求失败';

  for (let attempt = 0; attempt < 2; attempt++) {
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), 60_000);
    try {
      const body: Record<string, unknown> = {
        model: cfg.model,
        messages,
        temperature,
      };
      if (jsonMode) {
        body.response_format = { type: 'json_object' };
      }

      const resp = await fetch(endpoint, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${cfg.apiKey}`,
        },
        body: JSON.stringify(body),
        signal: controller.signal,
      });
      window.clearTimeout(timer);
      const latencyMs = Math.round(performance.now() - start);

      if (resp.ok) {
        const data = await resp.json();
        const content = data?.choices?.[0]?.message?.content || '';
        const pt = Number(data?.usage?.prompt_tokens || 0);
        const ct = Number(data?.usage?.completion_tokens || 0);
        appendDirectAudit({
          id: `dir-${Date.now().toString(36)}`,
          runId,
          operation,
          providerUrl: cfg.baseUrl,
          model: cfg.model,
          promptTokens: pt,
          completionTokens: ct,
          latencyMs,
          success: true,
          fallbackTriggered: false,
          errorCode: null,
          createdAt: new Date().toISOString(),
        });
        return {
          success: true,
          content,
          promptTokens: pt,
          completionTokens: ct,
          latencyMs,
          model: cfg.model,
          errorCode: '',
          errorMessage: '',
        };
      }

      const errText = await resp.text();
      lastCode = `HTTP_${resp.status}`;
      lastMsg = `HTTP ${resp.status}: ${errText.slice(0, 220)}`;
      if (resp.status === 400 || resp.status === 401 || resp.status === 403 || resp.status === 404) {
        break;
      }
    } catch (err) {
      window.clearTimeout(timer);
      lastCode = err instanceof DOMException && err.name === 'AbortError' ? 'TIMEOUT' : 'FETCH_ERROR';
      lastMsg = err instanceof Error ? err.message : '网络或跨域异常';
    }
    if (attempt === 0) {
      await new Promise((r) => setTimeout(r, 700));
    }
  }

  const latencyMs = Math.round(performance.now() - start);
  appendDirectAudit({
    id: `dir-${Date.now().toString(36)}`,
    runId,
    operation,
    providerUrl: cfg.baseUrl,
    model: cfg.model,
    promptTokens: 0,
    completionTokens: 0,
    latencyMs,
    success: false,
    fallbackTriggered: true,
    errorCode: lastCode,
    createdAt: new Date().toISOString(),
  });
  return {
    success: false,
    content: '',
    promptTokens: 0,
    completionTokens: 0,
    latencyMs,
    model: cfg.model,
    errorCode: lastCode,
    errorMessage: lastMsg,
  };
}

export interface DirectToolCallItem {
  id: string;
  name: string;
  argumentsJson: string;
}

export interface DirectToolChatResult {
  success: boolean;
  content: string;
  toolCalls: DirectToolCallItem[];
  promptTokens: number;
  completionTokens: number;
  latencyMs: number;
  model: string;
  errorCode: string;
  errorMessage: string;
}

export async function directChatWithTools(
  operation: string,
  messages: Record<string, unknown>[],
  tools: Record<string, unknown>[],
  temperature = 0.3,
  runId: string | null = null
): Promise<DirectToolChatResult> {
  const cfg = loadDirectConfig();
  if (!cfg.apiKey) {
    return {
      success: false, content: '', toolCalls: [], promptTokens: 0, completionTokens: 0,
      latencyMs: 0, model: cfg.model, errorCode: 'NOT_CONFIGURED', errorMessage: '未配置 API Key',
    };
  }
  const endpoint = `${cfg.baseUrl}/chat/completions`;
  const start = performance.now();
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), 60_000);
  try {
    const resp = await fetch(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${cfg.apiKey}` },
      body: JSON.stringify({ model: cfg.model, messages, tools, tool_choice: 'auto', temperature }),
      signal: controller.signal,
    });
    window.clearTimeout(timer);
    const latencyMs = Math.round(performance.now() - start);
    if (resp.ok) {
      const data = await resp.json();
      const msg = data?.choices?.[0]?.message || {};
      const content = typeof msg.content === 'string' ? msg.content : '';
      const rawCalls = Array.isArray(msg.tool_calls) ? msg.tool_calls : [];
      const toolCalls: DirectToolCallItem[] = rawCalls.map((tc: any, idx: number) => ({
        id: tc.id || `call_${idx}`,
        name: tc.function?.name || '',
        argumentsJson: tc.function?.arguments || '{}',
      }));
      const pt = Number(data?.usage?.prompt_tokens || 0);
      const ct = Number(data?.usage?.completion_tokens || 0);
      appendDirectAudit({
        id: `dir-${Date.now().toString(36)}`,
        runId, operation, providerUrl: cfg.baseUrl, model: cfg.model,
        promptTokens: pt, completionTokens: ct, latencyMs,
        success: true, fallbackTriggered: false, errorCode: null,
        createdAt: new Date().toISOString(),
      });
      return { success: true, content, toolCalls, promptTokens: pt, completionTokens: ct, latencyMs, model: cfg.model, errorCode: '', errorMessage: '' };
    }
    const errText = await resp.text();
    appendDirectAudit({
      id: `dir-${Date.now().toString(36)}`,
      runId, operation, providerUrl: cfg.baseUrl, model: cfg.model,
      promptTokens: 0, completionTokens: 0, latencyMs,
      success: false, fallbackTriggered: true, errorCode: `HTTP_${resp.status}`,
      createdAt: new Date().toISOString(),
    });
    return { success: false, content: '', toolCalls: [], promptTokens: 0, completionTokens: 0, latencyMs, model: cfg.model, errorCode: `HTTP_${resp.status}`, errorMessage: errText.slice(0, 200) };
  } catch (err) {
    window.clearTimeout(timer);
    const latencyMs = Math.round(performance.now() - start);
    return { success: false, content: '', toolCalls: [], promptTokens: 0, completionTokens: 0, latencyMs, model: cfg.model, errorCode: 'FETCH_ERROR', errorMessage: err instanceof Error ? err.message : '网络异常' };
  }
}

export function extractJsonObject(raw: string): string {
  let s = (raw || '').trim();
  if (s.startsWith('```')) {
    const nl = s.indexOf('\n');
    if (nl > 0) s = s.slice(nl + 1);
    if (s.endsWith('```')) s = s.slice(0, -3);
    s = s.trim();
  }
  const a = s.indexOf('{');
  const b = s.lastIndexOf('}');
  if (a >= 0 && b > a) return s.slice(a, b + 1);
  return s;
}

function normalizeBaseUrl(raw: string): string {
  let s = (raw || 'https://api.deepseek.com/v1').trim();
  while (s.endsWith('/')) s = s.slice(0, -1);
  if (!s.endsWith('/v1') && s.includes('deepseek.com')) {
    s += '/v1';
  }
  return s;
}

function maskKey(k: string): string {
  const t = (k || '').trim();
  if (!t) return '';
  if (t.length <= 8) return '****';
  return `${t.slice(0, 4)}…${t.slice(-4)}`;
}
