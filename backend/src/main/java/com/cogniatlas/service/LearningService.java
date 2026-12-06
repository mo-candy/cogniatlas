package com.cogniatlas.service;

import com.cogniatlas.domain.KnowledgeModels.*;
import com.cogniatlas.domain.ProgressModels.*;
import com.cogniatlas.engine.DagEngine;
import com.cogniatlas.engine.FsrsScheduler;
import com.cogniatlas.engine.PlanValidator;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
public class LearningService {

    private final PlanRepository planRepository;
    private final DagEngine dagEngine;
    private final FsrsScheduler fsrsScheduler;
    private final PlanValidator planValidator;

    public LearningService(
            PlanRepository planRepository,
            DagEngine dagEngine,
            FsrsScheduler fsrsScheduler,
            PlanValidator planValidator) {
        this.planRepository = planRepository;
        this.dagEngine = dagEngine;
        this.fsrsScheduler = fsrsScheduler;
        this.planValidator = planValidator;
    }

    public void initializeProgressForPlan(PlanDocument doc) {
        Map<String, NodeProgress> existing = planRepository.findProgressMap(doc.slug());
        for (NodeDef node : doc.nodes()) {
            if (!existing.containsKey(node.id())) {
                boolean unlocked = node.parents() == null || node.parents().isEmpty();
                planRepository.upsertNodeProgress(fsrsScheduler.initialProgress(doc.slug(), node.id(), unlocked));
            }
        }
    }

    public List<PlanSummary> listPlans() {
        Instant now = Instant.now();
        List<PlanSummary> summaries = new ArrayList<>();
        for (PlanRepository.PlanRow row : planRepository.findAllPlanRows()) {
            summaries.add(toSummary(row, now));
        }
        return summaries;
    }

    public PlanSummary getPlanSummary(String slug) {
        Instant now = Instant.now();
        return planRepository.findAllPlanRows().stream()
                .filter(r -> r.slug().equals(slug))
                .findFirst()
                .map(r -> toSummary(r, now))
                .orElseThrow(() -> new IllegalArgumentException("未找到学习计划：" + slug));
    }

    public PlanDocument getPlanDocument(String slug) {
        PlanDocument doc = planRepository.findPlanDocument(slug)
                .orElseThrow(() -> new IllegalArgumentException("未找到学习计划：" + slug));
        if (doc.schedule() == null || doc.schedule().isEmpty()) {
            List<ScheduleDay> schedule = planValidator.buildDeterministicSchedule(
                    doc.nodes(), Math.max(5, doc.durationWeeks() * 4), 35);
            List<JournalEntry> journal = planValidator.buildDeterministicJournal(schedule, doc.nodes());
            return new PlanDocument(
                    doc.topic(), doc.slug(), doc.durationWeeks(), doc.targetLevel(),
                    doc.createdAt(), doc.description(), doc.groups(), doc.nodes(),
                    schedule, journal, doc.sourceChunks() == null ? List.of() : doc.sourceChunks()
            );
        }
        return doc;
    }

    public AtlasGraphResponse getAtlasGraph(String slug) {
        PlanDocument doc = getPlanDocument(slug);
        initializeProgressForPlan(doc);

        Instant now = Instant.now();
        Map<String, NodeProgress> rawMap = planRepository.findProgressMap(slug);
        Map<String, NodeProgress> progressMap = new LinkedHashMap<>();
        for (NodeDef n : doc.nodes()) {
            NodeProgress base = rawMap.getOrDefault(n.id(),
                    fsrsScheduler.initialProgress(slug, n.id(), n.parents() == null || n.parents().isEmpty()));
            progressMap.put(n.id(), fsrsScheduler.enrichDynamicFields(base, now));
        }

        Map<String, GroupDef> groupMap = new HashMap<>();
        if (doc.groups() != null) {
            doc.groups().forEach(g -> groupMap.put(g.id(), g));
        }
        Map<String, DagEngine.NodeCoord> coords = dagEngine.computeLayeredLayout(doc.nodes());

        List<AtlasNodeLayout> layoutNodes = new ArrayList<>();
        List<AtlasEdge> edges = new ArrayList<>();

        int passedCount = 0;
        int availableCount = 0;
        int lockedCount = 0;
        int decayingCount = 0;
        double sumR = 0.0;
        int reviewedCount = 0;

        for (NodeDef n : doc.nodes()) {
            NodeProgress p = progressMap.get(n.id());
            GroupDef g = groupMap.getOrDefault(n.group(), new GroupDef(n.group(), n.group(), "#38bdf8"));
            DagEngine.NodeCoord c = coords.get(n.id());

            boolean isPassed = "passed".equals(p.state()) || "overlearned".equals(p.state());
            if (isPassed) passedCount++;
            else if ("locked".equals(p.state())) lockedCount++;
            else availableCount++;

            if (p.decaying()) decayingCount++;
            if (p.lastReviewedAt() != null) {
                sumR += p.retrievability();
                reviewedCount++;
            }

            layoutNodes.add(new AtlasNodeLayout(
                    n.id(), n.group(), g.name(), g.color(), n.title(),
                    n.parents() == null ? List.of() : n.parents(),
                    c != null ? c.children() : List.of(),
                    c != null ? c.layer() : 0,
                    c != null ? c.x() : 140.0,
                    c != null ? c.y() : 200.0,
                    n.difficulty(), p.state(), p.retrievability(), p.decaying(),
                    p.stability(), p.reps(), p.lapses(), p.dueAt(),
                    n.citationIds() == null ? List.of() : n.citationIds()
            ));

            if (n.parents() != null) {
                for (String parentId : n.parents()) {
                    NodeProgress parentProg = progressMap.get(parentId);
                    boolean parentPassed = parentProg != null
                            && ("passed".equals(parentProg.state()) || "overlearned".equals(parentProg.state()));
                    boolean childUnlocked = !"locked".equals(p.state());
                    edges.add(new AtlasEdge(parentId, n.id(), parentPassed && isPassed, parentPassed && childUnlocked));
                }
            }
        }

        int total = Math.max(1, doc.nodes().size());
        AtlasStats stats = new AtlasStats(
                doc.nodes().size(),
                passedCount,
                availableCount,
                lockedCount,
                decayingCount,
                Math.round((passedCount * 1000.0) / total) / 10.0,
                reviewedCount == 0 ? 0.0 : Math.round((sumR / reviewedCount) * 1000.0) / 1000.0
        );

        return new AtlasGraphResponse(
                doc.slug(), doc.topic(), doc.description(),
                layoutNodes, edges,
                doc.groups() == null ? List.of() : doc.groups(),
                doc.schedule() == null ? List.of() : doc.schedule(),
                doc.journal() == null ? List.of() : doc.journal(),
                doc.sourceChunks() == null ? List.of() : doc.sourceChunks(),
                stats
        );
    }

    public DashboardSummary getDashboard(String slug) {
        AtlasGraphResponse graph = getAtlasGraph(slug);
        Instant now = Instant.now();
        Map<String, NodeProgress> map = planRepository.findProgressMap(slug);
        List<NodeProgress> enriched = map.values().stream()
                .map(p -> fsrsScheduler.enrichDynamicFields(p, now))
                .toList();

        List<NodeProgress> dueQueue = enriched.stream()
                .filter(p -> p.decaying() || "available".equals(p.state()) || "in_progress".equals(p.state()))
                .sorted(Comparator
                        .comparing((NodeProgress p) -> !p.decaying())
                        .thenComparing(p -> p.dueAt() == null ? Instant.MAX : p.dueAt()))
                .limit(12)
                .toList();

        List<BlindSpot> blindSpots = planRepository.findOpenBlindSpots(slug);
        List<RetentionPoint> forecast = fsrsScheduler.buildRetentionForecast(enriched, 14, now);
        List<HeatmapCell> heatmap = planRepository.findHeatmapLast30Days(null);

        return new DashboardSummary(slug, graph.stats(), dueQueue, blindSpots, forecast, heatmap);
    }

    /**
     * Records a completed quiz/Feynman attempt, updates FSRS state, and unlocks dependent child nodes.
     */
    public ReviewOutcome applyNodeReview(String slug, String nodeId, boolean passed, double score, String mode) {
        PlanDocument doc = getPlanDocument(slug);
        initializeProgressForPlan(doc);

        Instant now = Instant.now();
        Map<String, NodeProgress> map = planRepository.findProgressMap(slug);
        NodeProgress current = map.get(nodeId);
        if (current == null) {
            throw new IllegalArgumentException("未找到知识节点：" + nodeId);
        }

        NodeProgress updated = fsrsScheduler.applyReview(current, passed, score, mode, now);
        planRepository.upsertNodeProgress(updated);
        planRepository.recordReviewActivity(slug, nodeId, mode, passed, score);
        map.put(nodeId, updated);

        List<String> newlyUnlocked = propagateUnlocks(doc, map);
        return new ReviewOutcome(updated, newlyUnlocked, fsrsScheduler.scoreToRating(passed, score));
    }

    public record ReviewOutcome(NodeProgress updatedProgress, List<String> newlyUnlocked, int fsrsRating) {}

    public NodeProgress undoLastReview(String slug, String nodeId) {
        Map<String, NodeProgress> map = planRepository.findProgressMap(slug);
        NodeProgress current = map.get(nodeId);
        if (current == null) {
            throw new IllegalArgumentException("未找到节点进度：" + nodeId);
        }
        NodeProgress restored = fsrsScheduler.undoLast(current, Instant.now());
        if (restored == null) {
            throw new IllegalStateException("该节点暂无可撤销的历史记录");
        }
        planRepository.upsertNodeProgress(restored);
        return restored;
    }

    public NodeProgress relearnNode(String slug, String nodeId) {
        Map<String, NodeProgress> map = planRepository.findProgressMap(slug);
        NodeProgress current = map.get(nodeId);
        if (current == null) {
            throw new IllegalArgumentException("未找到节点进度：" + nodeId);
        }
        NodeProgress reset = fsrsScheduler.resetForRelearn(current, Instant.now());
        planRepository.upsertNodeProgress(reset);
        planRepository.recordReviewActivity(slug, nodeId, "relearn", false, 0.0);
        return reset;
    }

    public PlanSummary clonePublicPlan(String sourceSlug) {
        PlanDocument src = getPlanDocument(sourceSlug);
        String newSlug = sourceSlug + "-clone-" + UUID.randomUUID().toString().substring(0, 5);
        PlanDocument copy = new PlanDocument(
                src.topic() + "（克隆副本）", newSlug, src.durationWeeks(), src.targetLevel(),
                src.createdAt(), src.description(), src.groups(), src.nodes(),
                src.schedule(), src.journal(), src.sourceChunks()
        );
        planRepository.savePlan(copy, "cloned", false);
        planRepository.incrementCloneCount(sourceSlug);
        initializeProgressForPlan(copy);
        return getPlanSummary(newSlug);
    }

    public String exportObsidianMarkdown(String slug) {
        PlanDocument doc = getPlanDocument(slug);
        Map<String, NodeProgress> prog = planRepository.findProgressMap(slug);
        List<BlindSpot> spots = planRepository.findOpenBlindSpots(slug);

        StringBuilder md = new StringBuilder();
        md.append("# ").append(doc.topic()).append("\n\n");
        md.append("> ").append(doc.description()).append("\n\n");
        md.append("- **Slug**: `").append(doc.slug()).append("`\n");
        md.append("- **目标级别**: `").append(doc.targetLevel()).append("`\n");
        md.append("- **导出引擎**: CogniAtlas v2.0 (DAG + FSRS + Feynman)\n\n");

        md.append("## 知识依赖目录（Obsidian 双链）\n\n");
        for (NodeDef n : doc.nodes()) {
            NodeProgress p = prog.get(n.id());
            String badge = p != null && ("passed".equals(p.state()) || "overlearned".equals(p.state())) ? "[x]" : "[ ]";
            md.append("- ").append(badge).append(" [[").append(n.id()).append(" ").append(n.title()).append("]]");
            if (n.parents() != null && !n.parents().isEmpty()) {
                md.append(" ← 前置：").append(String.join(", ", n.parents().stream().map(pid -> "[[" + pid + "]]").toList()));
            }
            md.append("\n");
        }

        md.append("\n---\n\n");
        for (NodeDef n : doc.nodes()) {
            md.append("## ").append(n.id()).append(" ").append(n.title()).append("\n\n");
            md.append("**核心摘要**：").append(n.summary()).append("\n\n");
            if (n.keyTerms() != null && !n.keyTerms().isEmpty()) {
                md.append("**关键术语**：").append(String.join(" · ", n.keyTerms())).append("\n\n");
            }
            if (n.questions() != null) {
                md.append("### 自测与反例\n");
                for (QuestionDef q : n.questions()) {
                    md.append("- **[").append(q.kind()).append("]** ").append(q.prompt()).append("\n");
                    md.append("  - 参考要点：").append(q.reference()).append("\n");
                }
                md.append("\n");
            }
        }

        if (!spots.isEmpty()) {
            md.append("## 待清零认知盲区\n\n");
            for (BlindSpot b : spots) {
                md.append("- **").append(b.concept()).append("** (`").append(b.nodeId()).append("`)：")
                        .append(b.misconception()).append(" → 补救：").append(b.remediation()).append("\n");
            }
        }
        return md.toString();
    }

    public String exportAnkiTsv(String slug) {
        PlanDocument doc = getPlanDocument(slug);
        StringBuilder tsv = new StringBuilder();
        tsv.append("#separator:tab\n#html:false\n#tags column:3\n");
        for (NodeDef n : doc.nodes()) {
            if (n.questions() == null) continue;
            for (QuestionDef q : n.questions()) {
                String front = "[" + n.title() + " · " + q.kind() + "] " + cleanTsv(q.prompt());
                String back = cleanTsv(q.reference())
                        + (n.keyTerms() != null ? " | 关键词: " + String.join(", ", n.keyTerms()) : "");
                String tags = "cogniatlas " + doc.slug() + " " + n.group() + " " + q.kind();
                tsv.append(front).append('\t').append(back).append('\t').append(tags).append('\n');
            }
        }
        return tsv.toString();
    }

    private List<String> propagateUnlocks(PlanDocument doc, Map<String, NodeProgress> map) {
        Set<String> passedIds = new HashSet<>();
        for (var e : map.entrySet()) {
            String st = e.getValue().state();
            if ("passed".equals(st) || "overlearned".equals(st)) {
                passedIds.add(e.getKey());
            }
        }

        List<String> newlyUnlocked = new ArrayList<>();
        for (NodeDef node : doc.nodes()) {
            NodeProgress cur = map.get(node.id());
            if (cur != null && "locked".equals(cur.state()) && dagEngine.areParentsSatisfied(node, passedIds)) {
                NodeProgress unlocked = new NodeProgress(
                        cur.planSlug(), cur.nodeId(), "available",
                        cur.stability(), cur.difficulty(), cur.reps(), cur.lapses(),
                        cur.correctStreak(), cur.lastScore(), cur.dueAt(), cur.lastReviewedAt(),
                        cur.retrievability(), cur.decaying(), cur.history()
                );
                planRepository.upsertNodeProgress(unlocked);
                newlyUnlocked.add(node.id());
            }
        }
        return newlyUnlocked;
    }

    private PlanSummary toSummary(PlanRepository.PlanRow row, Instant now) {
        Map<String, NodeProgress> map = planRepository.findProgressMap(row.slug());
        int nodeCount = row.doc() != null && row.doc().nodes() != null ? row.doc().nodes().size() : 0;
        int passed = 0;
        int due = 0;
        for (NodeProgress p : map.values()) {
            NodeProgress e = fsrsScheduler.enrichDynamicFields(p, now);
            if ("passed".equals(e.state()) || "overlearned".equals(e.state())) passed++;
            if (e.decaying()) due++;
        }
        return new PlanSummary(
                row.slug(), row.topic(), row.description(), row.targetLevel(),
                row.durationWeeks(), row.sourceType(), row.isPublic(), row.cloneCount(),
                nodeCount, passed, due, row.updatedAt().toString()
        );
    }

    private String cleanTsv(String text) {
        if (text == null) return "";
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }
}
