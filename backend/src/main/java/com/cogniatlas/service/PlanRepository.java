package com.cogniatlas.service;

import com.cogniatlas.domain.KnowledgeModels.*;
import com.cogniatlas.domain.ProgressModels.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

@Repository
public class PlanRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public PlanRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public boolean existsPlan(String slug) {
        Integer count = jdbc.sql("SELECT COUNT(*) FROM learning_plans WHERE slug = :slug")
                .param("slug", slug)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    public void savePlan(PlanDocument doc, String sourceType, boolean isPublic) {
        Timestamp now = Timestamp.from(Instant.now());
        String planJson = toJson(doc);
        String scheduleJson = doc.schedule() != null ? toJson(doc.schedule()) : null;
        String journalJson = doc.journal() != null ? toJson(doc.journal()) : null;
        String chunksJson = doc.sourceChunks() != null ? toJson(doc.sourceChunks()) : null;

        if (existsPlan(doc.slug())) {
            jdbc.sql("""
                    UPDATE learning_plans
                    SET topic = :topic, description = :desc, target_level = :lvl,
                        duration_weeks = :weeks, is_public = :pub,
                        plan_json = :planJson, schedule_json = :sched,
                        journal_json = :journal, source_chunks_json = :chunks,
                        updated_at = :now
                    WHERE slug = :slug
                    """)
                    .param("topic", doc.topic())
                    .param("desc", doc.description())
                    .param("lvl", doc.targetLevel())
                    .param("weeks", doc.durationWeeks())
                    .param("pub", isPublic)
                    .param("planJson", planJson)
                    .param("sched", scheduleJson)
                    .param("journal", journalJson)
                    .param("chunks", chunksJson)
                    .param("now", now)
                    .param("slug", doc.slug())
                    .update();
        } else {
            jdbc.sql("""
                    INSERT INTO learning_plans (
                        slug, topic, description, target_level, duration_weeks,
                        source_type, is_public, clone_count,
                        plan_json, schedule_json, journal_json, source_chunks_json,
                        created_at, updated_at
                    ) VALUES (
                        :slug, :topic, :desc, :lvl, :weeks,
                        :src, :pub, 0,
                        :planJson, :sched, :journal, :chunks,
                        :now, :now
                    )
                    """)
                    .param("slug", doc.slug())
                    .param("topic", doc.topic())
                    .param("desc", doc.description())
                    .param("lvl", doc.targetLevel())
                    .param("weeks", doc.durationWeeks())
                    .param("src", sourceType)
                    .param("pub", isPublic)
                    .param("planJson", planJson)
                    .param("sched", scheduleJson)
                    .param("journal", journalJson)
                    .param("chunks", chunksJson)
                    .param("now", now)
                    .update();
        }
    }

    public Optional<PlanDocument> findPlanDocument(String slug) {
        return jdbc.sql("SELECT plan_json FROM learning_plans WHERE slug = :slug")
                .param("slug", slug)
                .query(String.class)
                .optional()
                .map(json -> fromJson(json, PlanDocument.class));
    }

    public List<PlanRow> findAllPlanRows() {
        return jdbc.sql("""
                SELECT slug, topic, description, target_level, duration_weeks,
                       source_type, is_public, clone_count, plan_json, updated_at
                FROM learning_plans
                ORDER BY CASE WHEN slug = 'java-backend-agent-engineering' THEN 0
                              WHEN source_type = 'seed' THEN 1 ELSE 2 END,
                         updated_at DESC
                """)
                .query((rs, rowNum) -> new PlanRow(
                        rs.getString("slug"),
                        rs.getString("topic"),
                        rs.getString("description"),
                        rs.getString("target_level"),
                        rs.getInt("duration_weeks"),
                        rs.getString("source_type"),
                        rs.getBoolean("is_public"),
                        rs.getInt("clone_count"),
                        fromJson(rs.getString("plan_json"), PlanDocument.class),
                        rs.getTimestamp("updated_at").toInstant()
                ))
                .list();
    }

    public void setPublic(String slug, boolean isPublic) {
        jdbc.sql("UPDATE learning_plans SET is_public = :pub, updated_at = :now WHERE slug = :slug")
                .param("pub", isPublic)
                .param("now", Timestamp.from(Instant.now()))
                .param("slug", slug)
                .update();
    }

    public void incrementCloneCount(String slug) {
        jdbc.sql("UPDATE learning_plans SET clone_count = clone_count + 1 WHERE slug = :slug")
                .param("slug", slug)
                .update();
    }

    public void upsertNodeProgress(NodeProgress p) {
        Timestamp now = Timestamp.from(Instant.now());
        String hist = toJson(p.history() == null ? List.of() : p.history());
        Integer cnt = jdbc.sql("SELECT COUNT(*) FROM node_progress WHERE plan_slug = :s AND node_id = :n")
                .param("s", p.planSlug())
                .param("n", p.nodeId())
                .query(Integer.class)
                .single();
        if (cnt != null && cnt > 0) {
            jdbc.sql("""
                    UPDATE node_progress
                    SET state = :st, stability = :stab, difficulty = :diff,
                        reps = :reps, lapses = :lapses, correct_streak = :streak,
                        last_score = :score, due_at = :due, last_reviewed_at = :lr,
                        history_json = :hist, updated_at = :now
                    WHERE plan_slug = :s AND node_id = :n
                    """)
                    .param("st", p.state())
                    .param("stab", p.stability())
                    .param("diff", p.difficulty())
                    .param("reps", p.reps())
                    .param("lapses", p.lapses())
                    .param("streak", p.correctStreak())
                    .param("score", p.lastScore())
                    .param("due", p.dueAt() != null ? Timestamp.from(p.dueAt()) : null)
                    .param("lr", p.lastReviewedAt() != null ? Timestamp.from(p.lastReviewedAt()) : null)
                    .param("hist", hist)
                    .param("now", now)
                    .param("s", p.planSlug())
                    .param("n", p.nodeId())
                    .update();
        } else {
            jdbc.sql("""
                    INSERT INTO node_progress (
                        plan_slug, node_id, state, stability, difficulty,
                        reps, lapses, correct_streak, last_score,
                        due_at, last_reviewed_at, history_json, updated_at
                    ) VALUES (
                        :s, :n, :st, :stab, :diff,
                        :reps, :lapses, :streak, :score,
                        :due, :lr, :hist, :now
                    )
                    """)
                    .param("s", p.planSlug())
                    .param("n", p.nodeId())
                    .param("st", p.state())
                    .param("stab", p.stability())
                    .param("diff", p.difficulty())
                    .param("reps", p.reps())
                    .param("lapses", p.lapses())
                    .param("streak", p.correctStreak())
                    .param("score", p.lastScore())
                    .param("due", p.dueAt() != null ? Timestamp.from(p.dueAt()) : null)
                    .param("lr", p.lastReviewedAt() != null ? Timestamp.from(p.lastReviewedAt()) : null)
                    .param("hist", hist)
                    .param("now", now)
                    .update();
        }
    }

    public Map<String, NodeProgress> findProgressMap(String planSlug) {
        List<NodeProgress> list = jdbc.sql("""
                SELECT plan_slug, node_id, state, stability, difficulty,
                       reps, lapses, correct_streak, last_score,
                       due_at, last_reviewed_at, history_json
                FROM node_progress
                WHERE plan_slug = :slug
                """)
                .param("slug", planSlug)
                .query((rs, rowNum) -> new NodeProgress(
                        rs.getString("plan_slug"),
                        rs.getString("node_id"),
                        rs.getString("state"),
                        rs.getDouble("stability"),
                        rs.getDouble("difficulty"),
                        rs.getInt("reps"),
                        rs.getInt("lapses"),
                        rs.getInt("correct_streak"),
                        rs.getObject("last_score") == null ? null : rs.getDouble("last_score"),
                        rs.getTimestamp("due_at") == null ? null : rs.getTimestamp("due_at").toInstant(),
                        rs.getTimestamp("last_reviewed_at") == null ? null : rs.getTimestamp("last_reviewed_at").toInstant(),
                        0.0,
                        false,
                        parseHistory(rs.getString("history_json"))
                ))
                .list();

        Map<String, NodeProgress> map = new LinkedHashMap<>();
        for (NodeProgress p : list) {
            map.put(p.nodeId(), p);
        }
        return map;
    }

    public void recordBlindSpot(BlindSpot spot) {
        jdbc.sql("""
                INSERT INTO blind_spots (
                    id, plan_slug, node_id, concept, misconception, remediation, severity, resolved, created_at
                ) VALUES (
                    :id, :slug, :nid, :concept, :mis, :rem, :sev, :res, :now
                )
                """)
                .param("id", spot.id())
                .param("slug", spot.planSlug())
                .param("nid", spot.nodeId())
                .param("concept", spot.concept())
                .param("mis", spot.misconception())
                .param("rem", spot.remediation())
                .param("sev", spot.severity())
                .param("res", spot.resolved())
                .param("now", Timestamp.from(spot.createdAt()))
                .update();
    }

    public List<BlindSpot> findOpenBlindSpots(String planSlug) {
        return jdbc.sql("""
                SELECT id, plan_slug, node_id, concept, misconception, remediation, severity, resolved, created_at
                FROM blind_spots
                WHERE plan_slug = :slug AND resolved = FALSE
                ORDER BY created_at DESC
                LIMIT 30
                """)
                .param("slug", planSlug)
                .query((rs, rowNum) -> new BlindSpot(
                        rs.getString("id"),
                        rs.getString("plan_slug"),
                        rs.getString("node_id"),
                        rs.getString("concept"),
                        rs.getString("misconception"),
                        rs.getString("remediation"),
                        rs.getString("severity"),
                        rs.getBoolean("resolved"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    public void resolveBlindSpot(String id) {
        jdbc.sql("UPDATE blind_spots SET resolved = TRUE WHERE id = :id")
                .param("id", id)
                .update();
    }

    public void recordReviewActivity(String planSlug, String nodeId, String mode, boolean passed, double score) {
        Instant now = Instant.now();
        String date = LocalDate.ofInstant(now, ZoneOffset.UTC).toString();
        jdbc.sql("""
                INSERT INTO review_activity (id, plan_slug, node_id, mode, passed, score, activity_date, created_at)
                VALUES (:id, :slug, :nid, :mode, :passed, :score, :dt, :now)
                """)
                .param("id", "act-" + UUID.randomUUID().toString().substring(0, 12))
                .param("slug", planSlug)
                .param("nid", nodeId)
                .param("mode", mode)
                .param("passed", passed)
                .param("score", score)
                .param("dt", date)
                .param("now", Timestamp.from(now))
                .update();
    }

    public List<HeatmapCell> findHeatmapLast30Days(String planSlug) {
        String since = LocalDate.now(ZoneOffset.UTC).minusDays(29).toString();
        List<HeatmapCell> rows = jdbc.sql("""
                SELECT activity_date, COUNT(*) AS cnt, AVG(score) AS avg_score
                FROM review_activity
                WHERE activity_date >= :since AND (:slug IS NULL OR plan_slug = :slug)
                GROUP BY activity_date
                ORDER BY activity_date ASC
                """)
                .param("since", since)
                .param("slug", planSlug)
                .query((rs, rowNum) -> new HeatmapCell(
                        rs.getString("activity_date"),
                        rs.getInt("cnt"),
                        Math.round(rs.getDouble("avg_score") * 10.0) / 10.0
                ))
                .list();

        Map<String, HeatmapCell> byDate = new HashMap<>();
        rows.forEach(c -> byDate.put(c.date(), c));
        List<HeatmapCell> full = new ArrayList<>(30);
        LocalDate start = LocalDate.now(ZoneOffset.UTC).minusDays(29);
        for (int i = 0; i < 30; i++) {
            String d = start.plusDays(i).toString();
            full.add(byDate.getOrDefault(d, new HeatmapCell(d, 0, 0.0)));
        }
        return full;
    }

    public Optional<SettingRow> findSetting(String key) {
        return jdbc.sql("SELECT setting_key, setting_value, encrypted FROM app_settings WHERE setting_key = :k")
                .param("k", key)
                .query((rs, rowNum) -> new SettingRow(
                        rs.getString("setting_key"),
                        rs.getString("setting_value"),
                        rs.getBoolean("encrypted")
                ))
                .optional();
    }

    public void upsertSetting(String key, String value, boolean encrypted) {
        Timestamp now = Timestamp.from(Instant.now());
        Integer cnt = jdbc.sql("SELECT COUNT(*) FROM app_settings WHERE setting_key = :k")
                .param("k", key)
                .query(Integer.class)
                .single();
        if (cnt != null && cnt > 0) {
            jdbc.sql("UPDATE app_settings SET setting_value = :v, encrypted = :e, updated_at = :now WHERE setting_key = :k")
                    .param("v", value)
                    .param("e", encrypted)
                    .param("now", now)
                    .param("k", key)
                    .update();
        } else {
            jdbc.sql("INSERT INTO app_settings (setting_key, setting_value, encrypted, updated_at) VALUES (:k, :v, :e, :now)")
                    .param("k", key)
                    .param("v", value)
                    .param("e", encrypted)
                    .param("now", now)
                    .update();
        }
    }

    public record PlanRow(
            String slug, String topic, String description, String targetLevel,
            int durationWeeks, String sourceType, boolean isPublic, int cloneCount,
            PlanDocument doc, Instant updatedAt
    ) {}

    public record SettingRow(String key, String value, boolean encrypted) {}

    private List<HistorySnapshot> parseHistory(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private <T> T fromJson(String json, Class<T> clazz) {
        try {
            return objectMapper.readValue(json, clazz);
        } catch (Exception e) {
            throw new IllegalStateException("JSON deserialization failed", e);
        }
    }
}
