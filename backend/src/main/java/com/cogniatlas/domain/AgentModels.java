package com.cogniatlas.domain;

import java.time.Instant;
import java.util.List;

public final class AgentModels {

    private AgentModels() {}

    public record PlanGenerateRequest(
            String goal,
            String currentLevel,     // beginner | intermediate | advanced
            String targetLevel,      // beginner | intermediate | advanced
            int daysPerWeek,
            int minutesPerDay,
            int durationWeeks,
            List<String> links,
            String sourceDocument,   // Optional Markdown / notes / syllabus for Document-to-DAG!
            String sourceTitle
    ) {}

    public record AgentStepView(
            String id,
            int stepOrder,
            String stage,
            String status,
            String summary,
            String detailsJson,
            int promptTokens,
            int compTokens,
            long latencyMs,
            Instant createdAt
    ) {}

    public record AgentRunView(
            String runId,
            String idempotencyKey,
            String runType,
            String status,
            String errorMessage,
            int repairAttempts,
            boolean usedFallback,
            int totalPromptTokens,
            int totalCompTokens,
            long totalLatencyMs,
            String confirmedSlug,
            KnowledgeModels.PlanDocument draft,
            List<AgentStepView> steps,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record SseEventPayload(
            String eventType, // step | status | complete | error
            String runId,
            String status,
            AgentStepView step,
            String message,
            Instant timestamp
    ) {}

    public record LlmAuditRecord(
            String id,
            String runId,
            String operation,
            String providerUrl,
            String model,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            boolean success,
            boolean fallbackTriggered,
            String errorCode,
            Instant createdAt
    ) {}

    public record ObservabilitySnapshot(
            String circuitState,
            int consecutiveFailures,
            long totalCalls,
            double successRate,
            double fallbackRate,
            long avgLatencyMs,
            long totalPromptTokens,
            long totalCompletionTokens,
            int remainingRateBudget,
            List<LlmAuditRecord> recentLogs
    ) {}
}
