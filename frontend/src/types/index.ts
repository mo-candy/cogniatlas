export interface GroupDef {
  id: string;
  name: string;
  color: string;
}

export interface LessonContent {
  goal: string;
  paragraphs: string[];
  practice: string;
}

export interface QuestionDef {
  kind: 'recall' | 'apply' | 'counter';
  prompt: string;
  answer_keywords: string[];
  reference: string;
}

export interface MaterialDef {
  kind: string;
  title: string;
  hint: string;
  url?: string | null;
}

export interface NodeDef {
  id: string;
  group: string;
  title: string;
  parents: string[];
  difficulty: number;
  summary: string;
  key_terms: string[];
  lesson?: LessonContent | null;
  questions: QuestionDef[];
  materials?: MaterialDef[];
  citation_ids?: string[];
}

export interface ScheduleActivity {
  id: string;
  type: string;
  node_id: string;
  minutes: number;
  label: string;
}

export interface ScheduleDay {
  day: number;
  title: string;
  total_minutes: number;
  activities: ScheduleActivity[];
}

export interface JournalEntry {
  day: number;
  focus: string;
  why: string;
  pitfall: string;
}

export interface SourceChunk {
  chunk_id: string;
  heading: string;
  content: string;
  char_count: number;
}

export interface PlanDocument {
  topic: string;
  slug: string;
  duration_weeks: number;
  target_level: string;
  created_at: string;
  description: string;
  groups: GroupDef[];
  nodes: NodeDef[];
  schedule: ScheduleDay[];
  journal: JournalEntry[];
  source_chunks?: SourceChunk[];
}

export interface PlanSummary {
  slug: string;
  topic: string;
  description: string;
  targetLevel: string;
  durationWeeks: number;
  sourceType: string;
  isPublic: boolean;
  cloneCount: number;
  nodeCount: number;
  passedCount: number;
  dueCount: number;
  updatedAt: string;
}

export interface AtlasNodeLayout {
  id: string;
  group: string;
  groupName: string;
  groupColor: string;
  title: string;
  parents: string[];
  children: string[];
  layer: number;
  x: number;
  y: number;
  difficulty: number;
  state: 'locked' | 'available' | 'in_progress' | 'passed' | 'overlearned';
  retrievability: number;
  decaying: boolean;
  stability: number;
  reps: number;
  lapses: number;
  dueAt: string | null;
  citationIds: string[];
}

export interface AtlasEdge {
  from: string;
  to: string;
  active: boolean;
  unlocked: boolean;
}

export interface AtlasStats {
  totalNodes: number;
  passedNodes: number;
  availableNodes: number;
  lockedNodes: number;
  decayingNodes: number;
  masteryPercent: number;
  avgRetrievability: number;
}

export interface AtlasGraphResponse {
  slug: string;
  topic: string;
  description: string;
  nodes: AtlasNodeLayout[];
  edges: AtlasEdge[];
  groups: GroupDef[];
  schedule: ScheduleDay[];
  journal: JournalEntry[];
  sourceChunks: SourceChunk[];
  stats: AtlasStats;
}

export interface NodeProgress {
  planSlug: string;
  nodeId: string;
  state: 'locked' | 'available' | 'in_progress' | 'passed' | 'overlearned';
  stability: number;
  difficulty: number;
  reps: number;
  lapses: number;
  correctStreak: number;
  lastScore: number | null;
  dueAt: string | null;
  lastReviewedAt: string | null;
  retrievability: number;
  decaying: boolean;
}

export interface BlindSpot {
  id: string;
  planSlug: string;
  nodeId: string;
  concept: string;
  misconception: string;
  remediation: string;
  severity: string;
  resolved: boolean;
  createdAt: string;
}

export interface RetentionPoint {
  dayOffset: number;
  dateLabel: string;
  predictedRetention: number;
  dueNodes: number;
}

export interface HeatmapCell {
  date: string;
  count: number;
  avgScore: number;
}

export interface DashboardSummary {
  slug: string;
  stats: AtlasStats;
  dueQueue: NodeProgress[];
  openBlindSpots: BlindSpot[];
  retentionForecast: RetentionPoint[];
  heatmap: HeatmapCell[];
}

export interface RubricScore {
  accuracy: number;
  causality: number;
  boundary: number;
  overall: number;
}

export interface QuestionGrade {
  kind: string;
  passed: boolean;
  score: number;
  tier: string;
  rubric: RubricScore;
  matchedKeywords: string[];
  missedKeywords: string[];
  feedback: string;
  blindSpotConcept: string | null;
  blindSpotMisconception: string | null;
  blindSpotRemediation: string | null;
  reference: string;
}

export interface QuizEvaluationResponse {
  passed: boolean;
  overallScore: number;
  fsrsRating: number;
  gradingTier: string;
  questionGrades: QuestionGrade[];
  newBlindSpots: BlindSpot[];
  updatedProgress: NodeProgress;
  newlyUnlockedNodeIds: string[];
}

export interface ToolCallTrace {
  toolName: string;
  argumentsSummary: string;
  resultSummary: string;
  latencyMs: number;
}

export interface FeynmanTurn {
  turnIndex: number;
  role: 'tutor' | 'learner';
  content: string;
  probeFocus?: string | null;
  at: string;
  toolCalls?: ToolCallTrace[];
}

export interface FeynmanSessionView {
  sessionId: string;
  planSlug: string;
  nodeId: string;
  nodeTitle: string;
  persona: 'interviewer' | 'curious_novice';
  status: 'ACTIVE' | 'PASSED' | 'FAILED';
  turnCount: number;
  maxTurns: number;
  turns: FeynmanTurn[];
  finalRubric: RubricScore | null;
  verdictSummary: string | null;
  discoveredBlindSpots: BlindSpot[];
  updatedProgress: NodeProgress | null;
  newlyUnlockedNodeIds: string[];
  usedFallback: boolean;
}

export interface AgentStepView {
  id: string;
  stepOrder: number;
  stage: string;
  status: string;
  summary: string;
  detailsJson?: string | null;
  promptTokens: number;
  compTokens: number;
  latencyMs: number;
  createdAt: string;
}

export interface AgentRunView {
  runId: string;
  idempotencyKey?: string | null;
  runType: string;
  status: string;
  errorMessage?: string | null;
  repairAttempts: number;
  usedFallback: boolean;
  totalPromptTokens: number;
  totalCompTokens: number;
  totalLatencyMs: number;
  confirmedSlug?: string | null;
  draft?: PlanDocument | null;
  steps: AgentStepView[];
  createdAt: string;
  updatedAt: string;
}

export interface LlmAuditRecord {
  id: string;
  runId?: string | null;
  operation: string;
  providerUrl: string;
  model: string;
  promptTokens: number;
  completionTokens: number;
  latencyMs: number;
  success: boolean;
  fallbackTriggered: boolean;
  errorCode?: string | null;
  createdAt: string;
}

export interface ObservabilitySnapshot {
  circuitState: string;
  consecutiveFailures: number;
  totalCalls: number;
  successRate: number;
  fallbackRate: number;
  avgLatencyMs: number;
  totalPromptTokens: number;
  totalCompletionTokens: number;
  remainingRateBudget: number;
  recentLogs: LlmAuditRecord[];
}

export interface EvalCaseResult {
  caseId: string;
  domain: string;
  mode: string;
  firstPassValid: boolean;
  finalSuccess: boolean;
  acyclic: boolean;
  citationHitRate: number;
  repairAttempts: number;
  usedFallback: boolean;
  totalTokens: number;
  latencyMs: number;
}

export interface EvalReportView {
  reportId: string;
  model: string;
  mode: string;
  caseCount: number;
  firstPassRate: number;
  finalSuccessRate: number;
  acyclicRate: number;
  citationHitRate: number;
  p50LatencyMs: number;
  p95LatencyMs: number;
  avgTotalTokens: number;
  cases: EvalCaseResult[];
  createdAt: string;
}

export interface LlmSettingsView {
  baseUrl: string;
  model: string;
  configured: boolean;
  maskedApiKey: string;
  circuitState: string;
}
