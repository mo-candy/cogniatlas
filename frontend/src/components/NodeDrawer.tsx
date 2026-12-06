import React, { useEffect, useState } from 'react';
import {
  AlertCircle,
  BookOpen,
  Bot,
  CheckCircle2,
  ClipboardCheck,
  FileText,
  GraduationCap,
  RotateCcw,
  Send,
  ShieldAlert,
  Sparkles,
  Undo2,
  Wrench,
  X,
} from 'lucide-react';
import {
  AtlasNodeLayout,
  FeynmanSessionView,
  NodeDef,
  QuizEvaluationResponse,
  SourceChunk,
} from '../types';
import { api } from '../api/client';

interface NodeDrawerProps {
  planSlug: string;
  nodeDef: NodeDef;
  nodeLayout: AtlasNodeLayout;
  sourceChunks: SourceChunk[];
  llmConfigured: boolean;
  onClose: () => void;
  onProgressChanged: (unlockedIds?: string[]) => Promise<void>;
}

export const NodeDrawer: React.FC<NodeDrawerProps> = ({
  planSlug,
  nodeDef,
  nodeLayout,
  sourceChunks,
  llmConfigured,
  onClose,
  onProgressChanged,
}) => {
  const [tab, setTab] = useState<'lesson' | 'quiz' | 'feynman'>('lesson');
  const [answers, setAnswers] = useState<Record<string, string>>({});
  const [useAiJudge, setUseAiJudge] = useState<boolean>(llmConfigured);
  const [submittingQuiz, setSubmittingQuiz] = useState(false);
  const [quizResult, setQuizResult] = useState<QuizEvaluationResponse | null>(null);
  const [quizError, setQuizError] = useState<string | null>(null);

  // Feynman L3 Dojo state
  const [persona, setPersona] = useState<'interviewer' | 'curious_novice'>('interviewer');
  const [session, setSession] = useState<FeynmanSessionView | null>(null);
  const [replyText, setReplyText] = useState('');
  const [feynmanBusy, setFeynmanBusy] = useState(false);
  const [feynmanError, setFeynmanError] = useState<string | null>(null);

  useEffect(() => {
    setAnswers({});
    setQuizResult(null);
    setQuizError(null);
    setSession(null);
    setReplyText('');
    setFeynmanError(null);
    setUseAiJudge(llmConfigured);
  }, [nodeDef.id, planSlug, llmConfigured]);

  const citedChunks = sourceChunks.filter((c) => nodeDef.citation_ids?.includes(c.chunk_id));

  const handleSubmitQuiz = async () => {
    setSubmittingQuiz(true);
    setQuizError(null);
    try {
      const payload = {
        planSlug,
        nodeId: nodeDef.id,
        useAiJudge,
        answers: (nodeDef.questions || []).map((q) => ({
          kind: q.kind,
          answer: answers[q.kind] || '',
        })),
      };
      const res = await api.submitQuiz(payload);
      setQuizResult(res);
      await onProgressChanged(res.newlyUnlockedNodeIds);
    } catch (e) {
      setQuizError(e instanceof Error ? e.message : '提交评判失败');
    } finally {
      setSubmittingQuiz(false);
    }
  };

  const handleStartFeynman = async () => {
    setFeynmanBusy(true);
    setFeynmanError(null);
    try {
      const s = await api.startFeynman(planSlug, nodeDef.id, persona);
      setSession(s);
    } catch (e) {
      setFeynmanError(e instanceof Error ? e.message : '启动费曼道场失败');
    } finally {
      setFeynmanBusy(false);
    }
  };

  const handleReplyFeynman = async () => {
    if (!session || !replyText.trim()) return;
    setFeynmanBusy(true);
    setFeynmanError(null);
    try {
      const updated = await api.replyFeynman(session.sessionId, replyText.trim());
      setSession(updated);
      setReplyText('');
      if (updated.status !== 'ACTIVE') {
        await onProgressChanged(updated.newlyUnlockedNodeIds);
      }
    } catch (e) {
      setFeynmanError(e instanceof Error ? e.message : '发送回复失败');
    } finally {
      setFeynmanBusy(false);
    }
  };

  const handleUndo = async () => {
    try {
      await api.undoNode(planSlug, nodeDef.id);
      await onProgressChanged();
    } catch (e) {
      setQuizError(e instanceof Error ? e.message : '无法撤销');
    }
  };

  const handleRelearn = async () => {
    try {
      await api.relearnNode(planSlug, nodeDef.id);
      await onProgressChanged();
    } catch (e) {
      setQuizError(e instanceof Error ? e.message : '重学重置失败');
    }
  };

  const kindLabel = (k: string) =>
    k === 'recall' ? '复述机制 (Recall)' : k === 'apply' ? '工程应用 (Apply)' : '边界反例 (Counter)';

  return (
    <div className="drawer-overlay" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <aside className="drawer-panel" aria-label={`知识节点详情：${nodeDef.title}`}>
        <div className="drawer-head">
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4 }}>
              <span className="badge badge-cyan">{nodeDef.id.toUpperCase()}</span>
              <span className="badge">{nodeLayout.groupName}</span>
              <span className={`badge ${nodeLayout.state === 'passed' || nodeLayout.state === 'overlearned' ? 'badge-emerald' : nodeLayout.decaying ? 'badge-amber' : 'badge-violet'}`}>
                {nodeLayout.state}
              </span>
              {nodeLayout.stability > 0 && (
                <span className="badge">S={nodeLayout.stability}d · R={Math.round(nodeLayout.retrievability * 100)}%</span>
              )}
            </div>
            <h2 style={{ margin: 0, fontSize: 18 }}>{nodeDef.title}</h2>
          </div>
          <button className="btn btn-ghost btn-sm" onClick={onClose} aria-label="关闭抽屉">
            <X size={16} />
          </button>
        </div>

        <div className="drawer-tabs" role="tablist">
          <button className={`nav-tab ${tab === 'lesson' ? 'active' : ''}`} role="tab" aria-selected={tab === 'lesson'} onClick={() => setTab('lesson')}>
            <BookOpen size={15} aria-hidden="true" /> 精读与溯源
          </button>
          <button className={`nav-tab ${tab === 'quiz' ? 'active' : ''}`} role="tab" aria-selected={tab === 'quiz'} onClick={() => setTab('quiz')}>
            <ClipboardCheck size={15} aria-hidden="true" /> 三题自测 (L1/L2)
          </button>
          <button className={`nav-tab ${tab === 'feynman' ? 'active' : ''}`} role="tab" aria-selected={tab === 'feynman'} onClick={() => setTab('feynman')}>
            <Bot size={15} aria-hidden="true" /> 费曼道场 (L3)
          </button>
        </div>

        <div className="drawer-body">
          {/* TAB 1: LESSON & CITATIONS */}
          {tab === 'lesson' && (
            <>
              <div className="card" style={{ padding: 15 }}>
                <div className="side-label" style={{ marginBottom: 8 }}>核心机制摘要</div>
                <p style={{ margin: 0, color: 'var(--text-secondary)', lineHeight: 1.7 }}>{nodeDef.summary}</p>
                {nodeDef.key_terms?.length > 0 && (
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginTop: 12 }}>
                    {nodeDef.key_terms.map((t) => (
                      <span key={t} className="badge badge-cyan">{t}</span>
                    ))}
                  </div>
                )}
              </div>

              {nodeDef.lesson && (
                <div className="card" style={{ padding: 15 }}>
                  <div className="side-label" style={{ marginBottom: 8 }}>精读讲义</div>
                  <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--accent-cyan)', marginBottom: 10 }}>
                    目标：{nodeDef.lesson.goal}
                  </div>
                  {nodeDef.lesson.paragraphs?.map((p, idx) => (
                    <p key={idx} style={{ margin: '0 0 10px', color: 'var(--text-secondary)', lineHeight: 1.7 }}>{p}</p>
                  ))}
                  {nodeDef.lesson.practice && (
                    <div style={{ marginTop: 10, padding: '10px 12px', borderRadius: 10, background: 'rgba(52, 211, 153, 0.09)', border: '1px solid rgba(52, 211, 153, 0.3)' }}>
                      <div style={{ fontSize: 11, fontWeight: 700, color: 'var(--accent-emerald)', marginBottom: 4 }}>动手练习</div>
                      <div style={{ fontSize: 13 }}>{nodeDef.lesson.practice}</div>
                    </div>
                  )}
                </div>
              )}

              {citedChunks.length > 0 && (
                <div className="card" style={{ padding: 15, borderColor: 'rgba(167, 139, 250, 0.35)' }}>
                  <div className="card-title" style={{ fontSize: 13.5, color: 'var(--accent-violet)' }}>
                    <FileText size={15} aria-hidden="true" /> Document-to-DAG 原文溯源片段
                  </div>
                  {citedChunks.map((c) => (
                    <div key={c.chunk_id} style={{ padding: '10px 12px', borderRadius: 9, background: 'var(--bg-canvas)', border: '1px solid var(--border-subtle)', marginBottom: 8 }}>
                      <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
                        <span className="badge badge-violet">[{c.chunk_id}] {c.heading}</span>
                        <span className="mono" style={{ fontSize: 11, color: 'var(--text-muted)' }}>{c.char_count} chars</span>
                      </div>
                      <div style={{ fontSize: 12.5, color: 'var(--text-secondary)', whiteSpace: 'pre-wrap' }}>{c.content}</div>
                    </div>
                  ))}
                </div>
              )}

              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
                <button className="btn btn-primary" onClick={() => setTab('feynman')}>
                  <GraduationCap size={15} aria-hidden="true" /> 直接进入费曼考官实战
                </button>
                <button className="btn" onClick={() => setTab('quiz')}>
                  <ClipboardCheck size={15} aria-hidden="true" /> 做三题自测过关
                </button>
                {nodeLayout.reps > 0 && (
                  <>
                    <button className="btn btn-ghost btn-sm" onClick={handleUndo}><Undo2 size={14} /> 撤销上次</button>
                    <button className="btn btn-ghost btn-sm" onClick={handleRelearn}><RotateCcw size={14} /> 标记重学</button>
                  </>
                )}
              </div>
            </>
          )}

          {/* TAB 2: L1/L2 QUIZ */}
          {tab === 'quiz' && (
            <>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '10px 12px', borderRadius: 10, background: 'var(--bg-canvas)', border: '1px solid var(--border-subtle)' }}>
                <div>
                  <div style={{ fontSize: 13, fontWeight: 600 }}>分层评判模式</div>
                  <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>
                    开启 AI 裁判将使用 L2 三维 Rubric（准确度/因果/边界）+ 盲区诊断；异常自动降级 L1。
                  </div>
                </div>
                <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, cursor: 'pointer', fontSize: 12.5 }}>
                  <input type="checkbox" checked={useAiJudge} onChange={(e) => setUseAiJudge(e.target.checked)} />
                  L2 AI 裁判
                </label>
              </div>

              {(nodeDef.questions || []).map((q, idx) => (
                <div key={q.kind} className="card" style={{ padding: 14 }}>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 6 }}>
                    <span className="badge badge-cyan">{idx + 1}. {kindLabel(q.kind)}</span>
                  </div>
                  <div style={{ fontSize: 13.5, fontWeight: 600, marginBottom: 8 }}>{q.prompt}</div>
                  <textarea
                    className="textarea"
                    placeholder="用自己的话写出因果机制与边界反例..."
                    value={answers[q.kind] || ''}
                    onChange={(e) => setAnswers((prev) => ({ ...prev, [q.kind]: e.target.value }))}
                  />
                </div>
              ))}

              {quizError && (
                <div className="badge badge-rose" style={{ padding: '8px 12px', whiteSpace: 'normal' }}>
                  <AlertCircle size={14} /> {quizError}
                </div>
              )}

              <button className="btn btn-primary" disabled={submittingQuiz} onClick={handleSubmitQuiz}>
                <Sparkles size={15} aria-hidden="true" />
                {submittingQuiz ? '评判与更新 FSRS 参数中...' : '提交三题并触发分层评判'}
              </button>

              {quizResult && (
                <div className="card" style={{ borderColor: quizResult.passed ? 'rgba(52, 211, 153, 0.45)' : 'rgba(251, 113, 133, 0.45)' }}>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 }}>
                    <strong style={{ fontSize: 15, color: quizResult.passed ? 'var(--accent-emerald)' : 'var(--accent-rose)', display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                      {quizResult.passed ? <CheckCircle2 size={17} /> : <ShieldAlert size={17} />}
                      {quizResult.passed ? '节点点亮通关！' : '暂未通关 · 已生成盲区诊断'}
                    </strong>
                    <div style={{ display: 'flex', gap: 6 }}>
                      <span className="badge badge-cyan">{quizResult.overallScore} 分</span>
                      <span className="badge">{quizResult.gradingTier}</span>
                    </div>
                  </div>

                  {quizResult.newlyUnlockedNodeIds.length > 0 && (
                    <div className="badge badge-emerald" style={{ marginBottom: 10, padding: '5px 10px' }}>
                      新解锁后续节点：{quizResult.newlyUnlockedNodeIds.join(', ').toUpperCase()}
                    </div>
                  )}

                  {quizResult.questionGrades.map((g) => (
                    <div key={g.kind} style={{ padding: '10px 12px', borderRadius: 9, background: 'var(--bg-canvas)', border: '1px solid var(--border-subtle)', marginBottom: 8 }}>
                      <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
                        <strong style={{ fontSize: 12.5 }}>{kindLabel(g.kind)}</strong>
                        <span className={`badge ${g.passed ? 'badge-emerald' : 'badge-rose'}`}>{g.score} 分 · {g.tier}</span>
                      </div>
                      <div className="mono" style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 6 }}>
                        准确度 {g.rubric.accuracy} | 因果链 {g.rubric.causality} | 边界反例 {g.rubric.boundary}
                      </div>
                      <div style={{ fontSize: 12.5, color: 'var(--text-secondary)', marginBottom: 4 }}>{g.feedback}</div>
                      <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>参考要点：{g.reference}</div>
                    </div>
                  ))}
                </div>
              )}
            </>
          )}

          {/* TAB 3: L3 MULTI-TURN FEYNMAN DOJO */}
          {tab === 'feynman' && (
            <>
              {!session ? (
                <div className="card">
                  <div className="card-title"><Bot size={16} color="#38bdf8" /> 选择你的费曼考官人格</div>
                  <p style={{ margin: '0 0 12px', color: 'var(--text-muted)', fontSize: 12.5 }}>
                    真正学会的标准不是背诵定义，而是顶住连续 3 轮精准追问。系统内置 Prompt 注入隔离防作弊，通关后自动升级 FSRS 长期记忆稳定性。
                  </p>
                  <div className="grid-2" style={{ marginBottom: 14 }}>
                    <button
                      className={`plan-item ${persona === 'interviewer' ? 'active' : ''}`}
                      onClick={() => setPersona('interviewer')}
                    >
                      <div className="plan-item-title">大厂架构师面试官</div>
                      <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>顺着你回答里的逻辑薄弱点深挖底层原理、高并发与故障反例。</div>
                    </button>
                    <button
                      className={`plan-item ${persona === 'curious_novice' ? 'active' : ''}`}
                      onClick={() => setPersona('curious_novice')}
                    >
                      <div className="plan-item-title">好奇心爆棚的小白</div>
                      <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>不断追问“为什么不能直接用最简单的办法”，倒逼你用大白话讲透本质。</div>
                    </button>
                  </div>
                  <button className="btn btn-primary" disabled={feynmanBusy} onClick={handleStartFeynman}>
                    <Sparkles size={15} /> {feynmanBusy ? '正在唤起考官...' : '开启 3 轮费曼实战考核'}
                  </button>
                </div>
              ) : (
                <>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div style={{ display: 'flex', gap: 6 }}>
                      <span className="badge badge-violet">{session.persona === 'interviewer' ? '架构师面试官' : '好奇小白'}</span>
                      <span className={`badge ${session.status === 'PASSED' ? 'badge-emerald' : session.status === 'FAILED' ? 'badge-rose' : 'badge-cyan'}`}>
                        {session.status}
                      </span>
                      {session.usedFallback && <span className="badge badge-amber">确定性离线考官</span>}
                    </div>
                    <button className="btn btn-ghost btn-sm" onClick={() => setSession(null)}>重开考核</button>
                  </div>

                  <div className="chat-feed">
                    {session.turns.map((t) => (
                      <div key={t.turnIndex} className={`chat-msg ${t.role}`}>
                        <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4, fontSize: 11, color: 'var(--text-muted)' }}>
                          <span className="mono">{t.role === 'tutor' ? 'FEYNMAN AGENT' : 'YOU'}</span>
                          {t.probeFocus && <span className="badge badge-cyan">{t.probeFocus}</span>}
                        </div>
                        {t.toolCalls && t.toolCalls.length > 0 && (
                          <div className="tool-trace-list">
                            {t.toolCalls.map((tc, idx) => (
                              <div key={idx} className="tool-trace-chip">
                                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', color: 'var(--accent-cyan)', marginBottom: 2 }}>
                                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                                    <Wrench size={11} aria-hidden="true" /> Tool: <strong>{tc.toolName}</strong>({tc.argumentsSummary})
                                  </span>
                                  <span style={{ color: 'var(--text-muted)' }}>{tc.latencyMs}ms</span>
                                </div>
                                <div style={{ color: 'var(--text-secondary)' }}>↳ {tc.resultSummary}</div>
                              </div>
                            ))}
                          </div>
                        )}
                        <div style={{ whiteSpace: 'pre-wrap' }}>{t.content}</div>
                      </div>
                    ))}
                  </div>

                  {session.finalRubric && (
                    <div className="card" style={{ borderColor: session.status === 'PASSED' ? 'rgba(52,211,153,0.45)' : 'rgba(251,113,133,0.45)' }}>
                      <div className="card-title" style={{ marginBottom: 8 }}>
                        最终三维 Rubric 评估（总分 {session.finalRubric.overall}）
                      </div>
                      <div className="grid-3">
                        <div className="stat-box"><div className="stat-val" style={{ color: '#38bdf8' }}>{session.finalRubric.accuracy}</div><div className="stat-key">概念准确度</div></div>
                        <div className="stat-box"><div className="stat-val" style={{ color: '#a78bfa' }}>{session.finalRubric.causality}</div><div className="stat-key">因果推理链</div></div>
                        <div className="stat-box"><div className="stat-val" style={{ color: '#34d399' }}>{session.finalRubric.boundary}</div><div className="stat-key">边界反例</div></div>
                      </div>
                      {session.newlyUnlockedNodeIds.length > 0 && (
                        <div className="badge badge-emerald" style={{ marginTop: 10 }}>
                          已解锁后续星图节点：{session.newlyUnlockedNodeIds.join(', ').toUpperCase()}
                        </div>
                      )}
                    </div>
                  )}

                  {session.status === 'ACTIVE' && (
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                      <textarea
                        className="textarea"
                        placeholder="输入你的技术推演或大白话解释（Ctrl+Enter 发送）..."
                        value={replyText}
                        onChange={(e) => setReplyText(e.target.value)}
                        onKeyDown={(e) => {
                          if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') handleReplyFeynman();
                        }}
                      />
                      <button className="btn btn-primary" disabled={feynmanBusy || !replyText.trim()} onClick={handleReplyFeynman}>
                        <Send size={14} /> {feynmanBusy ? '考官思考追问中...' : '发送回答'}
                      </button>
                    </div>
                  )}
                </>
              )}
              {feynmanError && <div className="badge badge-rose">{feynmanError}</div>}
            </>
          )}
        </div>
      </aside>
    </div>
  );
};
