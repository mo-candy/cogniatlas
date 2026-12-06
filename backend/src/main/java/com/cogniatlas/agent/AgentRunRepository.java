package com.cogniatlas.agent;

import com.cogniatlas.domain.AgentModels.*;
import com.cogniatlas.domain.KnowledgeModels.PlanDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AgentRunRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public AgentRunRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public Optional<String> findRunIdByIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT run_id FROM agent_runs WHERE idempotency_key = :key")
                .param("key", idempotencyKey.trim())
                .query(String.class)
                .optional();
    }

    public void createRun(String runId, String idempotencyKey, String runType, String inputJson) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.sql("""
                INSERT INTO agent_runs (
                    run_id, idempotency_key, run_type, status, input_json,
                    repair_attempts, used_fallback, total_prompt_tokens, total_comp_tokens,
                    total_latency_ms, created_at, updated_at
                ) VALUES (
                    :runId, :idemKey, :runType, 'QUEUED', :inputJson,
                    0, FALSE, 0, 0, 0, :now, :now
                )
                """)
                .param("runId", runId)
                .param("idemKey", (idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey.trim())
                .param("runType", runType)
                .param("inputJson", inputJson)
                .param("now", now)
                .update();
    }

    public void updateRunStatus(String runId, String status, String errorMessage,
                                int repairAttempts, boolean usedFallback,
                                int promptTokens, int compTokens, long totalLatencyMs,
                                String draftJson) {
        jdbc.sql("""
                UPDATE agent_runs
                SET status = :status,
                    error_message = :err,
                    repair_attempts = :repairs,
                    used_fallback = :fallback,
                    total_prompt_tokens = :pt,
                    total_comp_tokens = :ct,
                    total_latency_ms = :lat,
                    draft_json = COALESCE(:draft, draft_json),
                    updated_at = :now
                WHERE run_id = :runId
                """)
                .param("status", status)
                .param("err", errorMessage)
                .param("repairs", repairAttempts)
                .param("fallback", usedFallback)
                .param("pt", promptTokens)
                .param("ct", compTokens)
                .param("lat", totalLatencyMs)
                .param("draft", draftJson)
                .param("now", Timestamp.from(Instant.now()))
                .param("runId", runId)
                .update();
    }

    public void markConfirmed(String runId, String confirmedSlug) {
        jdbc.sql("UPDATE agent_runs SET status = 'CONFIRMED', confirmed_slug = :slug, updated_at = :now WHERE run_id = :runId")
                .param("slug", confirmedSlug)
                .param("now", Timestamp.from(Instant.now()))
                .param("runId", runId)
                .update();
    }

    public AgentStepView appendStep(String runId, int stepOrder, String stage, String status,
                                    String summary, String detailsJson,
                                    int promptTokens, int compTokens, long latencyMs) {
        String id = "st-" + UUID.randomUUID().toString().substring(0, 12);
        Instant now = Instant.now();
        jdbc.sql("""
                INSERT INTO agent_steps (
                    id, run_id, step_order, stage, status, summary, details_json,
                    prompt_tokens, comp_tokens, latency_ms, created_at
                ) VALUES (
                    :id, :runId, :stepOrder, :stage, :status, :summary, :details,
                    :pt, :ct, :lat, :now
                )
                """)
                .param("id", id)
                .param("runId", runId)
                .param("stepOrder", stepOrder)
                .param("stage", stage)
                .param("status", status)
                .param("summary", summary)
                .param("details", detailsJson)
                .param("pt", promptTokens)
                .param("ct", compTokens)
                .param("lat", latencyMs)
                .param("now", Timestamp.from(now))
                .update();

        return new AgentStepView(id, stepOrder, stage, status, summary, detailsJson,
                promptTokens, compTokens, latencyMs, now);
    }

    public List<AgentStepView> findSteps(String runId) {
        return jdbc.sql("""
                SELECT id, step_order, stage, status, summary, details_json,
                       prompt_tokens, comp_tokens, latency_ms, created_at
                FROM agent_steps
                WHERE run_id = :runId
                ORDER BY step_order ASC
                """)
                .param("runId", runId)
                .query((rs, rowNum) -> new AgentStepView(
                        rs.getString("id"),
                        rs.getInt("step_order"),
                        rs.getString("stage"),
                        rs.getString("status"),
                        rs.getString("summary"),
                        rs.getString("details_json"),
                        rs.getInt("prompt_tokens"),
                        rs.getInt("comp_tokens"),
                        rs.getLong("latency_ms"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    public Optional<AgentRunView> findRun(String runId) {
        List<AgentStepView> steps = findSteps(runId);
        return jdbc.sql("""
                SELECT run_id, idempotency_key, run_type, status, error_message,
                       repair_attempts, used_fallback, total_prompt_tokens, total_comp_tokens,
                       total_latency_ms, confirmed_slug, draft_json, created_at, updated_at
                FROM agent_runs
                WHERE run_id = :runId
                """)
                .param("runId", runId)
                .query((rs, rowNum) -> new AgentRunView(
                        rs.getString("run_id"),
                        rs.getString("idempotency_key"),
                        rs.getString("run_type"),
                        rs.getString("status"),
                        rs.getString("error_message"),
                        rs.getInt("repair_attempts"),
                        rs.getBoolean("used_fallback"),
                        rs.getInt("total_prompt_tokens"),
                        rs.getInt("total_comp_tokens"),
                        rs.getLong("total_latency_ms"),
                        rs.getString("confirmed_slug"),
                        parseDraft(rs.getString("draft_json")),
                        steps,
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()
                ))
                .optional();
    }

    public List<AgentRunView> findRecentRuns(int limit) {
        return jdbc.sql("""
                SELECT run_id, idempotency_key, run_type, status, error_message,
                       repair_attempts, used_fallback, total_prompt_tokens, total_comp_tokens,
                       total_latency_ms, confirmed_slug, created_at, updated_at
                FROM agent_runs
                ORDER BY created_at DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> {
                    String runId = rs.getString("run_id");
                    return new AgentRunView(
                            runId,
                            rs.getString("idempotency_key"),
                            rs.getString("run_type"),
                            rs.getString("status"),
                            rs.getString("error_message"),
                            rs.getInt("repair_attempts"),
                            rs.getBoolean("used_fallback"),
                            rs.getInt("total_prompt_tokens"),
                            rs.getInt("total_comp_tokens"),
                            rs.getLong("total_latency_ms"),
                            rs.getString("confirmed_slug"),
                            null,
                            findSteps(runId),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant()
                    );
                })
                .list();
    }

    public void recordLlmAudit(String runId, String operation, String providerUrl, String model,
                               int promptTokens, int completionTokens, long latencyMs,
                               boolean success, boolean fallbackTriggered, String errorCode) {
        jdbc.sql("""
                INSERT INTO llm_audit_logs (
                    id, run_id, operation, provider_url, model,
                    prompt_tokens, completion_tokens, latency_ms,
                    success, fallback_triggered, error_code, created_at
                ) VALUES (
                    :id, :runId, :op, :url, :model,
                    :pt, :ct, :lat, :ok, :fb, :err, :now
                )
                """)
                .param("id", "llm-" + UUID.randomUUID().toString().substring(0, 12))
                .param("runId", runId)
                .param("op", operation)
                .param("url", providerUrl)
                .param("model", model)
                .param("pt", promptTokens)
                .param("ct", completionTokens)
                .param("lat", latencyMs)
                .param("ok", success)
                .param("fb", fallbackTriggered)
                .param("err", errorCode)
                .param("now", Timestamp.from(Instant.now()))
                .update();
    }

    public List<LlmAuditRecord> findRecentAuditLogs(int limit) {
        return jdbc.sql("""
                SELECT id, run_id, operation, provider_url, model,
                       prompt_tokens, completion_tokens, latency_ms,
                       success, fallback_triggered, error_code, created_at
                FROM llm_audit_logs
                ORDER BY created_at DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new LlmAuditRecord(
                        rs.getString("id"),
                        rs.getString("run_id"),
                        rs.getString("operation"),
                        rs.getString("provider_url"),
                        rs.getString("model"),
                        rs.getInt("prompt_tokens"),
                        rs.getInt("completion_tokens"),
                        rs.getLong("latency_ms"),
                        rs.getBoolean("success"),
                        rs.getBoolean("fallback_triggered"),
                        rs.getString("error_code"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    public AuditAggregates computeAuditAggregates() {
        return jdbc.sql("""
                SELECT COUNT(*) AS total_calls,
                       COALESCE(SUM(CASE WHEN success THEN 1 ELSE 0 END), 0) AS ok_calls,
                       COALESCE(SUM(CASE WHEN fallback_triggered THEN 1 ELSE 0 END), 0) AS fb_calls,
                       COALESCE(AVG(latency_ms), 0) AS avg_lat,
                       COALESCE(SUM(prompt_tokens), 0) AS total_pt,
                       COALESCE(SUM(completion_tokens), 0) AS total_ct
                FROM llm_audit_logs
                """)
                .query((rs, rowNum) -> new AuditAggregates(
                        rs.getLong("total_calls"),
                        rs.getLong("ok_calls"),
                        rs.getLong("fb_calls"),
                        Math.round(rs.getDouble("avg_lat")),
                        rs.getLong("total_pt"),
                        rs.getLong("total_ct")
                ))
                .single();
    }

    public record AuditAggregates(
            long totalCalls,
            long okCalls,
            long fallbackCalls,
            long avgLatencyMs,
            long totalPromptTokens,
            long totalCompletionTokens
    ) {}

    private PlanDocument parseDraft(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, PlanDocument.class);
        } catch (Exception e) {
            return null;
        }
    }
}
