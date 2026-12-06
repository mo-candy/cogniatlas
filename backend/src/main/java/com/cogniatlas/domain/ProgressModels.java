package com.cogniatlas.domain;

import java.time.Instant;
import java.util.List;

public final class ProgressModels {

    private ProgressModels() {}

    public record NodeProgress(
            String planSlug,
            String nodeId,
            String state, // locked | available | in_progress | passed | overlearned
            double stability,      // FSRS stability in days
            double difficulty,     // FSRS difficulty [1.0, 10.0]
            int reps,
            int lapses,
            int correctStreak,
            Double lastScore,
            Instant dueAt,
            Instant lastReviewedAt,
            double retrievability, // current predicted memory retention [0.0, 1.0]
            boolean decaying,      // true when passed/in_progress and due or retrievability < 0.78
            List<HistorySnapshot> history
    ) {}

    public record HistorySnapshot(
            Instant at,
            boolean passed,
            double score,
            String mode,
            String previousState,
            double previousStability,
            double previousDifficulty,
            int previousReps,
            int previousLapses,
            int previousStreak,
            Instant previousDueAt
    ) {}

    public record AtlasNodeLayout(
            String id,
            String group,
            String groupName,
            String groupColor,
            String title,
            List<String> parents,
            List<String> children,
            int layer,
            double x,
            double y,
            int difficulty,
            String state,
            double retrievability,
            boolean decaying,
            double stability,
            int reps,
            int lapses,
            Instant dueAt,
            List<String> citationIds
    ) {}

    public record AtlasEdge(
            String from,
            String to,
            boolean active,
            boolean unlocked
    ) {}

    public record AtlasGraphResponse(
            String slug,
            String topic,
            String description,
            List<AtlasNodeLayout> nodes,
            List<AtlasEdge> edges,
            List<KnowledgeModels.GroupDef> groups,
            List<KnowledgeModels.ScheduleDay> schedule,
            List<KnowledgeModels.JournalEntry> journal,
            List<KnowledgeModels.SourceChunk> sourceChunks,
            AtlasStats stats
    ) {}

    public record AtlasStats(
            int totalNodes,
            int passedNodes,
            int availableNodes,
            int lockedNodes,
            int decayingNodes,
            double masteryPercent,
            double avgRetrievability
    ) {}

    public record BlindSpot(
            String id,
            String planSlug,
            String nodeId,
            String concept,
            String misconception,
            String remediation,
            String severity,
            boolean resolved,
            Instant createdAt
    ) {}

    public record RetentionPoint(
            int dayOffset,
            String dateLabel,
            double predictedRetention,
            int dueNodes
    ) {}

    public record HeatmapCell(
            String date,
            int count,
            double avgScore
    ) {}

    public record DashboardSummary(
            String slug,
            AtlasStats stats,
            List<NodeProgress> dueQueue,
            List<BlindSpot> openBlindSpots,
            List<RetentionPoint> retentionForecast,
            List<HeatmapCell> heatmap
    ) {}
}
