package com.cogniatlas.engine;

import com.cogniatlas.domain.AgentModels.PlanGenerateRequest;
import com.cogniatlas.domain.KnowledgeModels.*;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Coerces raw LLM outputs, strictly validates DAG & curriculum invariants,
 * collects field-level error lists for Reflector self-repair, and provides
 * a deterministic topological fallback scheduler so generation never fails blank.
 */
@Component
public class PlanValidator {

    private static final Pattern SAFE_SLUG = Pattern.compile("^[a-z0-9][a-z0-9_-]{2,59}$");
    private static final List<String> PALETTE = List.of("#38bdf8", "#a78bfa", "#34d399", "#fb7185", "#fbbf24");

    private final DagEngine dagEngine;

    public PlanValidator(DagEngine dagEngine) {
        this.dagEngine = dagEngine;
    }

    public record ValidationResult(boolean valid, List<String> errors, PlanDocument coerced) {}

    /**
     * Coerces minor formatting noise, filters hallucinated citations/URLs,
     * validates structural invariants, and returns precise error paths for Reflector retry.
     */
    public ValidationResult coerceAndValidate(PlanDocument raw, PlanGenerateRequest req,
                                              List<SourceChunk> sourceChunks, List<String> allowedLinks) {
        List<String> errors = new ArrayList<>();
        if (raw == null) {
            return new ValidationResult(false, List.of("root: plan document is null"), null);
        }

        String topic = trimOr(raw.topic(), req != null ? req.goal() : "自定义学习路径");
        String slug = normalizeSlug(raw.slug(), topic);
        int durationWeeks = clamp(raw.durationWeeks() > 0 ? raw.durationWeeks()
                : (req != null ? req.durationWeeks() : 2), 1, 52);
        String targetLevel = normalizeLevel(raw.targetLevel(), req != null ? req.targetLevel() : "intermediate");
        String description = trimOr(raw.description(), "围绕「" + topic + "」构建的结构化知识依赖图谱与费曼实战路线。");

        List<GroupDef> groups = coerceGroups(raw.groups());
        Set<String> groupIds = new LinkedHashSet<>();
        groups.forEach(g -> groupIds.add(g.id()));

        Set<String> validChunkIds = new LinkedHashSet<>();
        if (sourceChunks != null) {
            sourceChunks.forEach(c -> validChunkIds.add(c.chunkId()));
        }
        Set<String> allowedUrlSet = allowedLinks == null ? Set.of() : new LinkedHashSet<>(allowedLinks);

        List<NodeDef> rawNodes = raw.nodes() == null ? List.of() : raw.nodes();
        if (rawNodes.size() < 4) {
            errors.add("nodes: must contain at least 4 knowledge nodes, got " + rawNodes.size());
        }
        if (rawNodes.size() > 24) {
            errors.add("nodes: must contain at most 24 knowledge nodes, got " + rawNodes.size());
        }

        List<NodeDef> nodes = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        for (int i = 0; i < rawNodes.size() && i < 24; i++) {
            NodeDef n = rawNodes.get(i);
            if (n == null) continue;
            String id = (n.id() == null || n.id().isBlank())
                    ? String.format("n%02d", i + 1)
                    : n.id().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
            if (id.isEmpty() || !seenIds.add(id)) {
                id = String.format("n%02d", i + 1);
                seenIds.add(id);
            }
            String group = (n.group() != null && groupIds.contains(n.group().trim()))
                    ? n.group().trim()
                    : groups.get(Math.min(groups.size() - 1, i * groups.size() / Math.max(1, rawNodes.size()))).id();
            String title = trimOr(n.title(), "");
            if (title.length() < 2) {
                errors.add("nodes[" + id + "].title: missing or too short");
                title = "核心概念 " + (i + 1);
            }
            String summary = trimOr(n.summary(), "");
            if (summary.length() < 20) {
                errors.add("nodes[" + id + "].summary: must be at least 20 characters");
            }
            int diff = clamp(n.difficulty() <= 0 ? 1 : n.difficulty(), 1, 3);
            List<String> keyTerms = cleanTerms(n.keyTerms(), title);
            LessonContent lesson = coerceLesson(n.lesson(), title, summary, keyTerms);
            List<QuestionDef> questions = coerceQuestions(n.questions(), id, title, summary, keyTerms, errors);
            List<MaterialDef> materials = coerceMaterials(n.materials(), allowedUrlSet, title, keyTerms);

            // Strictly validate citation IDs against real chunks (prevents hallucinated references)
            List<String> citations = new ArrayList<>();
            if (n.citationIds() != null && !validChunkIds.isEmpty()) {
                for (String cid : n.citationIds()) {
                    if (cid != null && validChunkIds.contains(cid.trim()) && !citations.contains(cid.trim())) {
                        citations.add(cid.trim());
                    }
                }
            }
            if (!validChunkIds.isEmpty() && citations.isEmpty()) {
                errors.add("nodes[" + id + "].citation_ids: document-backed node must cite at least one valid chunk_id");
            }

            final String nodeId = id;
            List<String> parents = n.parents() == null ? List.of() : n.parents().stream()
                    .filter(Objects::nonNull)
                    .map(s -> s.trim().toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isEmpty() && !s.equals(nodeId))
                    .distinct()
                    .toList();

            nodes.add(new NodeDef(id, group, title, parents, diff, summary, keyTerms, lesson, questions, materials, citations));
        }

        // Filter unknown parent references
        Set<String> allNodeIds = new LinkedHashSet<>();
        nodes.forEach(n -> allNodeIds.add(n.id()));
        List<NodeDef> cleanedParentsNodes = new ArrayList<>(nodes.size());
        for (NodeDef n : nodes) {
            List<String> validParents = n.parents().stream().filter(allNodeIds::contains).toList();
            cleanedParentsNodes.add(new NodeDef(
                    n.id(), n.group(), n.title(), validParents, n.difficulty(),
                    n.summary(), n.keyTerms(), n.lesson(), n.questions(), n.materials(), n.citationIds()
            ));
        }

        // Cycle check
        DagEngine.CycleCheckResult cycleCheck = dagEngine.checkAndSort(cleanedParentsNodes);
        if (!cycleCheck.acyclic()) {
            errors.add("nodes.parents: dependency cycle detected along " + String.join(" -> ", cycleCheck.cyclePath()));
        }

        int totalDays = Math.max(1, (req != null ? req.daysPerWeek() : 4) * durationWeeks);
        int minutesPerDay = clamp(req != null ? req.minutesPerDay() : 35, 15, 240);

        List<ScheduleDay> schedule = (raw.schedule() != null && !raw.schedule().isEmpty())
                ? raw.schedule()
                : buildDeterministicSchedule(cleanedParentsNodes, totalDays, minutesPerDay);
        List<JournalEntry> journal = (raw.journal() != null && !raw.journal().isEmpty())
                ? raw.journal()
                : buildDeterministicJournal(schedule, cleanedParentsNodes);

        PlanDocument coerced = new PlanDocument(
                topic, slug, durationWeeks, targetLevel,
                trimOr(raw.createdAt(), LocalDate.now().toString()),
                description, groups, cleanedParentsNodes, schedule, journal,
                sourceChunks == null ? List.of() : sourceChunks
        );

        return new ValidationResult(errors.isEmpty(), errors, coerced);
    }

    /**
     * Hard deterministic fallback: repairs cycles, binds missing citations by keyword match,
     * fills missing questions, and generates a valid topological schedule.
     */
    public PlanDocument enforceDeterministicFallback(PlanDocument doc, PlanGenerateRequest req,
                                                     List<SourceChunk> sourceChunks) {
        DagEngine.RepairResult repaired = dagEngine.repairCycles(doc.nodes());
        List<NodeDef> fixedNodes = new ArrayList<>(repaired.nodes().size());

        for (NodeDef n : repaired.nodes()) {
            String summary = (n.summary() == null || n.summary().length() < 20)
                    ? "围绕「" + n.title() + "」掌握核心机制、典型工程场景与反例边界，确保能够用自己的话清晰复述并迁移应用。"
                    : n.summary();
            List<String> keyTerms = cleanTerms(n.keyTerms(), n.title());
            List<QuestionDef> qs = ensureThreeQuestions(n.questions(), n.title(), summary, keyTerms);
            List<String> cites = n.citationIds() == null ? List.of() : n.citationIds();
            if (cites.isEmpty() && sourceChunks != null && !sourceChunks.isEmpty()) {
                cites = List.of(matchBestChunkId(n.title() + " " + summary, sourceChunks));
            }
            fixedNodes.add(new NodeDef(
                    n.id(), n.group(), n.title(), n.parents(), n.difficulty(),
                    summary, keyTerms, coerceLesson(n.lesson(), n.title(), summary, keyTerms),
                    qs, n.materials(), cites
            ));
        }

        int durationWeeks = clamp(req != null ? req.durationWeeks() : doc.durationWeeks(), 1, 52);
        int daysPerWeek = clamp(req != null ? req.daysPerWeek() : 4, 1, 7);
        int minutesPerDay = clamp(req != null ? req.minutesPerDay() : 35, 15, 240);
        int totalDays = Math.min(30, Math.max(fixedNodes.size(), durationWeeks * daysPerWeek));

        List<ScheduleDay> schedule = buildDeterministicSchedule(fixedNodes, totalDays, minutesPerDay);
        List<JournalEntry> journal = buildDeterministicJournal(schedule, fixedNodes);

        return new PlanDocument(
                doc.topic(), doc.slug(), durationWeeks, doc.targetLevel(),
                LocalDate.now().toString(), doc.description(),
                doc.groups(), fixedNodes, schedule, journal,
                sourceChunks == null ? List.of() : sourceChunks
        );
    }

    public List<ScheduleDay> buildDeterministicSchedule(List<NodeDef> nodes, int totalDays, int minutesPerDay) {
        if (nodes == null || nodes.isEmpty()) {
            return List.of();
        }
        DagEngine.RepairResult repaired = dagEngine.repairCycles(nodes);
        DagEngine.CycleCheckResult topo = dagEngine.checkAndSort(repaired.nodes());
        Map<String, NodeDef> byId = new LinkedHashMap<>();
        repaired.nodes().forEach(n -> byId.put(n.id(), n));

        List<String> order = topo.topologicalOrder();
        int days = Math.max(1, Math.min(totalDays, Math.max(order.size(), 5)));
        List<ScheduleDay> schedule = new ArrayList<>();

        int cursor = 0;
        for (int d = 1; d <= days; d++) {
            List<ScheduleActivity> acts = new ArrayList<>();
            int spent = 0;
            int remainingDays = days - d + 1;
            int remainingNodes = order.size() - cursor;
            int targetToday = remainingNodes > 0 ? Math.max(1, (int) Math.ceil((double) remainingNodes / remainingDays)) : 0;

            String dayTitle = "第 " + d + " 天 · 进阶巩固";
            for (int k = 0; k < targetToday && cursor < order.size(); k++) {
                NodeDef node = byId.get(order.get(cursor++));
                if (k == 0) {
                    dayTitle = "第 " + d + " 天 · " + node.title();
                }
                int readMin = Math.max(8, Math.min(15, minutesPerDay / 3));
                int quizMin = Math.max(7, Math.min(15, minutesPerDay / 3));
                acts.add(new ScheduleActivity("d" + d + "-" + node.id() + "-read", "read", node.id(), readMin,
                        "精读与概念建模：" + node.title()));
                acts.add(new ScheduleActivity("d" + d + "-" + node.id() + "-feynman", "feynman", node.id(), quizMin,
                        "三题自测 / 费曼考官过关：" + node.title()));
                spent += readMin + quizMin;
                if (spent >= minutesPerDay) break;
            }
            if (acts.isEmpty() && !order.isEmpty()) {
                NodeDef rev = byId.get(order.get((d - 1) % order.size()));
                acts.add(new ScheduleActivity("d" + d + "-" + rev.id() + "-review", "review", rev.id(),
                        Math.min(20, minutesPerDay), "FSRS 间隔复习与盲区清零：" + rev.title()));
                spent = Math.min(20, minutesPerDay);
            }
            schedule.add(new ScheduleDay(d, dayTitle, spent, acts));
        }
        return schedule;
    }

    public List<JournalEntry> buildDeterministicJournal(List<ScheduleDay> schedule, List<NodeDef> nodes) {
        Map<String, NodeDef> byId = new HashMap<>();
        if (nodes != null) nodes.forEach(n -> byId.put(n.id(), n));
        List<JournalEntry> list = new ArrayList<>();
        for (ScheduleDay day : schedule) {
            NodeDef primary = day.activities().isEmpty() ? null : byId.get(day.activities().get(0).nodeId());
            String focus = primary != null ? primary.title() : day.title();
            String why = primary != null
                    ? "打通「" + primary.title() + "」的前置机制，为后续依赖节点提供稳固抽象。"
                    : "强化已学节点的长期记忆稳定性。";
            String pitfall = primary != null && primary.keyTerms() != null && !primary.keyTerms().isEmpty()
                    ? "切忌只背诵术语「" + String.join(" / ", primary.keyTerms()) + "」，务必尝试举出一个反例边界。"
                    : "复习时合上笔记主动回忆，避免把眼熟误判为掌握。";
            list.add(new JournalEntry(day.day(), focus, why, pitfall));
        }
        return list;
    }

    private String matchBestChunkId(String text, List<SourceChunk> chunks) {
        String lower = text.toLowerCase(Locale.ROOT);
        SourceChunk best = chunks.get(0);
        int bestScore = -1;
        for (SourceChunk c : chunks) {
            int score = 0;
            String hay = (c.heading() + " " + c.content()).toLowerCase(Locale.ROOT);
            for (String token : lower.split("[\\s，。、“”：；（）()\\-/]+")) {
                if (token.length() >= 2 && hay.contains(token)) {
                    score++;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best.chunkId();
    }

    private List<GroupDef> coerceGroups(List<GroupDef> raw) {
        if (raw != null && !raw.isEmpty()) {
            List<GroupDef> out = new ArrayList<>();
            for (int i = 0; i < raw.size() && i < 6; i++) {
                GroupDef g = raw.get(i);
                if (g == null) continue;
                String id = trimOr(g.id(), "P" + (i + 1));
                String name = trimOr(g.name(), "阶段 " + (i + 1));
                String color = (g.color() != null && g.color().matches("^#[0-9a-fA-F]{6}$"))
                        ? g.color() : PALETTE.get(i % PALETTE.size());
                out.add(new GroupDef(id, name, color));
            }
            if (!out.isEmpty()) return out;
        }
        return List.of(
                new GroupDef("P1", "核心底座", PALETTE.get(0)),
                new GroupDef("P2", "工程架构", PALETTE.get(1)),
                new GroupDef("P3", "进阶实战", PALETTE.get(2)),
                new GroupDef("P4", "评估与优化", PALETTE.get(3))
        );
    }

    private LessonContent coerceLesson(LessonContent raw, String title, String summary, List<String> terms) {
        if (raw != null && raw.paragraphs() != null && !raw.paragraphs().isEmpty()) {
            return new LessonContent(
                    trimOr(raw.goal(), "掌握「" + title + "」的核心机制与应用边界。"),
                    raw.paragraphs(),
                    trimOr(raw.practice(), "合上页面，用自己的话向初学者讲清「" + title + "」并举一个反例。")
            );
        }
        return new LessonContent(
                "建立对「" + title + "」的结构化心智模型，并能用因果链条解释关键权衡。",
                List.of(
                        summary,
                        "关键术语锚点：" + String.join("、", terms) + "。学习时请分别思考：它解决了什么痛点？在什么场景下会失效？"
                ),
                "尝试不看参考答案，用 3 句话向一名面试官解释「" + title + "」，并主动给出一个失效反例。"
        );
    }

    private List<QuestionDef> coerceQuestions(List<QuestionDef> raw, String id, String title,
                                              String summary, List<String> terms, List<String> errors) {
        if (raw == null || raw.size() < 3) {
            errors.add("nodes[" + id + "].questions: must contain recall, apply, and counter questions");
        }
        return ensureThreeQuestions(raw, title, summary, terms);
    }

    private List<QuestionDef> ensureThreeQuestions(List<QuestionDef> raw, String title, String summary, List<String> terms) {
        Map<String, QuestionDef> byKind = new LinkedHashMap<>();
        if (raw != null) {
            for (QuestionDef q : raw) {
                if (q != null && q.kind() != null && List.of("recall", "apply", "counter").contains(q.kind())) {
                    byKind.putIfAbsent(q.kind(), new QuestionDef(
                            q.kind(),
                            trimOr(q.prompt(), "解释「" + title + "」的核心原理。"),
                            (q.answerKeywords() != null && !q.answerKeywords().isEmpty()) ? q.answerKeywords() : terms,
                            trimOr(q.reference(), summary)
                    ));
                }
            }
        }
        byKind.putIfAbsent("recall", new QuestionDef("recall",
                "请用自己的话解释「" + title + "」的核心机制以及它解决了什么问题？", terms, summary));
        byKind.putIfAbsent("apply", new QuestionDef("apply",
                "在真实工程项目中，你会如何落地「" + title + "」？需要配套哪些保障措施？", terms,
                "结合 " + String.join("、", terms) + " 设计可观测、可降级的最小闭环方案。"));
        byKind.putIfAbsent("counter", new QuestionDef("counter",
                "什么场景下强行套用「" + title + "」反而会带来负面效果？它的适用边界是什么？", terms,
                "超出目标约束或成本/复杂度收益倒挂时不应滥用，需用监控与边界条件限制。"));

        return List.of(byKind.get("recall"), byKind.get("apply"), byKind.get("counter"));
    }

    private List<MaterialDef> coerceMaterials(List<MaterialDef> raw, Set<String> allowedUrls, String title, List<String> terms) {
        List<MaterialDef> out = new ArrayList<>();
        if (raw != null) {
            for (MaterialDef m : raw) {
                if (m == null) continue;
                String url = (m.url() != null && allowedUrls.contains(m.url().trim())) ? m.url().trim() : null;
                String kind = url != null ? trimOr(m.kind(), "reading") : "internal";
                out.add(new MaterialDef(kind, trimOr(m.title(), title + " 要点卡片"), trimOr(m.hint(), ""), url));
            }
        }
        if (out.isEmpty()) {
            out.add(new MaterialDef("internal", "核心精读与费曼自检",
                    "先读概念卡，再围绕「" + String.join(" / ", terms) + "」进入费曼道场实战。", null));
        }
        return out;
    }

    private List<String> cleanTerms(List<String> terms, String title) {
        if (terms != null) {
            List<String> cleaned = terms.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .limit(6)
                    .toList();
            if (!cleaned.isEmpty()) return cleaned;
        }
        return List.of(title, "核心机制", "适用边界");
    }

    public String normalizeSlug(String candidate, String fallbackTopic) {
        if (candidate != null) {
            String s = candidate.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-")
                    .replaceAll("^-+|-+$", "");
            if (SAFE_SLUG.matcher(s).matches()) {
                return s;
            }
        }
        String ascii = fallbackTopic == null ? "" : fallbackTopic.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (ascii.length() >= 3) {
            return ascii.substring(0, Math.min(48, ascii.length()));
        }
        return "atlas-" + Integer.toHexString(Math.abs((fallbackTopic == null ? "plan" : fallbackTopic).hashCode()));
    }

    private String normalizeLevel(String level, String fallback) {
        if (level != null && List.of("beginner", "intermediate", "advanced").contains(level.trim().toLowerCase(Locale.ROOT))) {
            return level.trim().toLowerCase(Locale.ROOT);
        }
        return fallback != null ? fallback : "intermediate";
    }

    private static String trimOr(String v, String fallback) {
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
