import React, { useState } from 'react';
import { CheckCircle2, Copy, KeyRound, Plug, Shield, X } from 'lucide-react';
import { LlmSettingsView } from '../types';
import { api, isBackendOnline } from '../api/client';

interface SettingsModalProps {
  settings: LlmSettingsView;
  onClose: () => void;
  onSaved: (next: LlmSettingsView) => void;
}

export const SettingsModal: React.FC<SettingsModalProps> = ({ settings, onClose, onSaved }) => {
  const [baseUrl, setBaseUrl] = useState(settings.baseUrl || 'https://api.deepseek.com/v1');
  const [model, setModel] = useState(settings.model || 'deepseek-chat');
  const [apiKey, setApiKey] = useState('');
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [copiedMcp, setCopiedMcp] = useState(false);
  const [notice, setNotice] = useState<{ ok: boolean; text: string } | null>(null);

  const isLoopbackUrl = /^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::\d+)?(\/|$)/i.test(baseUrl.trim());
  const mcpEndpoint = `${window.location.protocol === 'http:' ? window.location.origin : 'http://127.0.0.1:8180'}/api/mcp`;

  const applyPreset = (url: string, mdl: string) => {
    setBaseUrl(url);
    setModel(mdl);
    setNotice(null);
  };

  const handleCopyMcp = () => {
    void navigator.clipboard?.writeText(mcpEndpoint);
    setCopiedMcp(true);
    window.setTimeout(() => setCopiedMcp(false), 1800);
  };

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setNotice(null);
    try {
      const updated = await api.saveSettings({ baseUrl, model, apiKey: apiKey.trim() || undefined });
      onSaved(updated);
      setApiKey('');
      setNotice({
        ok: true,
        text: isBackendOnline()
          ? '配置已通过 AES-256-GCM 加密写入服务端数据库，立即生效。'
          : '已保存到当前浏览器 localStorage（浏览器直连 DeepSeek 模式已启用，可立即点击下方「测试模型连通」）。',
      });
    } catch (err) {
      setNotice({ ok: false, text: err instanceof Error ? err.message : '保存失败' });
    } finally {
      setSaving(false);
    }
  };

  const handleTest = async () => {
    setTesting(true);
    setNotice(null);
    try {
      const res = await api.testConnection();
      if (res.success) {
        setNotice({
          ok: true,
          text: `连通成功！模型 ${res.model}，耗时 ${res.latencyMs}ms（Tokens: ${res.promptTokens}/${res.completionTokens}）`,
        });
      } else {
        setNotice({ ok: false, text: `连通失败 (${res.errorCode})：${res.errorMessage}` });
      }
    } catch (err) {
      setNotice({ ok: false, text: err instanceof Error ? err.message : '测试失败' });
    } finally {
      setTesting(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <div className="modal-card" role="dialog" aria-modal="true" aria-label="大模型网关配置">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 14 }}>
          <h2 className="card-title" style={{ margin: 0 }}>
            <KeyRound size={17} color="#38bdf8" /> 大模型网关配置（DeepSeek / OpenAI 兼容）
          </h2>
          <button className="btn btn-ghost btn-sm" onClick={onClose} aria-label="关闭设置">
            <X size={16} />
          </button>
        </div>

        <form onSubmit={handleSave} style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            <button type="button" className="btn btn-sm" onClick={() => applyPreset('https://api.deepseek.com/v1', 'deepseek-chat')}>
              DeepSeek 官方
            </button>
            <button type="button" className="btn btn-sm" onClick={() => applyPreset('http://127.0.0.1:8080/v1', 'Qwen3.6-35B-A3B')}>
              本地 llama.cpp（免 Key）
            </button>
            <button type="button" className="btn btn-sm" onClick={() => applyPreset('http://127.0.0.1:11434/v1', 'qwen2.5:14b')}>
              本地 Ollama（免 Key）
            </button>
          </div>
          <div className="field">
            <label htmlFor="cfg-url">Base URL</label>
            <input id="cfg-url" className="input mono" value={baseUrl} onChange={(e) => setBaseUrl(e.target.value)} required />
          </div>
          <div className="field">
            <label htmlFor="cfg-model">模型名称</label>
            <input id="cfg-model" className="input mono" value={model} onChange={(e) => setModel(e.target.value)} required />
          </div>
          <div className="field">
            <label htmlFor="cfg-key">
              API Key {settings.configured && <span className="badge badge-emerald" style={{ marginLeft: 6 }}>已配置 {settings.maskedApiKey}</span>}
              {isLoopbackUrl && <span className="badge badge-emerald" style={{ marginLeft: 6 }}>回环地址可免填</span>}
            </label>
            <input
              id="cfg-key"
              type="password"
              className="input mono"
              value={apiKey}
              onChange={(e) => setApiKey(e.target.value)}
              placeholder={isLoopbackUrl ? '本机 llama.cpp / Ollama 留空即可直连' : settings.configured ? '留空表示沿用当前加密密钥' : '粘贴 sk-... 密钥'}
            />
          </div>

          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8, padding: '8px 10px', borderRadius: 9, background: 'rgba(168, 117, 255, 0.08)', border: '1px solid rgba(168, 117, 255, 0.28)', fontSize: 12, color: 'var(--text-secondary)' }}>
            <div>
              <strong style={{ color: 'var(--text-primary)' }}>MCP 2025-03-26 工具总线</strong>
              <div className="mono" style={{ fontSize: 11, marginTop: 2 }}>POST {mcpEndpoint}</div>
            </div>
            <button type="button" className="btn btn-sm" onClick={handleCopyMcp}>
              <Copy size={12} /> {copiedMcp ? '已复制' : '复制接入地址'}
            </button>
          </div>

          <div style={{ display: 'flex', gap: 8, padding: '8px 10px', borderRadius: 9, background: 'rgba(56, 189, 248, 0.08)', border: '1px solid rgba(56, 189, 248, 0.25)', fontSize: 12, color: 'var(--text-secondary)' }}>
            <Shield size={16} color="#38bdf8" style={{ flexShrink: 0, marginTop: 2 }} />
            <span>
              {isBackendOnline()
                ? <>安全边界：密钥由 Java 后端 <code>CryptoService</code> 使用 AES-256-GCM 加密落库，绝不明文返回前端或打印到审计日志。</>
                : <>浏览器直连模式：密钥仅保存在你当前浏览器的 <code>localStorage</code>，请求由浏览器直接发往 DeepSeek 官方接口，不经过任何中转服务器。</>}
            </span>
          </div>

          {notice && (
            <div className={`badge ${notice.ok ? 'badge-emerald' : 'badge-rose'}`} style={{ padding: '8px 12px', whiteSpace: 'normal' }}>
              {notice.ok && <CheckCircle2 size={14} />} {notice.text}
            </div>
          )}

          <div style={{ display: 'flex', justifyContent: 'space-between', marginTop: 6 }}>
            <button type="button" className="btn" disabled={testing} onClick={handleTest}>
              <Plug size={14} /> {testing ? '测试连通中...' : '测试模型连通'}
            </button>
            <div style={{ display: 'flex', gap: 8 }}>
              <button type="button" className="btn btn-ghost" onClick={onClose}>取消</button>
              <button type="submit" className="btn btn-primary" disabled={saving}>
                {saving ? '保存中...' : '加密保存'}
              </button>
            </div>
          </div>
        </form>
      </div>
    </div>
  );
};
