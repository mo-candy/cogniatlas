package com.cogniatlas.domain;

import java.time.Instant;
import java.util.List;

public final class FeynmanModels {

    private FeynmanModels() {}

    public record SubmitQuizRequest(
            String planSlug,
            String nodeId,
            List<AnswerItem> answers,
            boolean useAiJudge
    ) {}

    public record AnswerItem(
            String kind,
            String answer
    ) {}

    public record RubricScore(
            double accuracy,      // 0..100
            double causality,     // 0..100
            double boundary,      // 0..100
            double overall        // 0..100
    ) {}

    public record QuestionGrade(
            String kind,
            boolean passed,
            double score,
            String tier, // L1_LOCAL | L2_LLM_JUDGE | L1_FALLBACK
            RubricScore rubric,
            List<String> matchedKeywords,
            List<String> missedKeywords,
            String feedback,
            String blindSpotConcept,
            String blindSpotMisconception,
            String blindSpotRemediation,
            String reference
    ) {}

    public record QuizEvaluationResponse(
            boolean passed,
            double overallScore,
            int fsrsRating, // 1=Again, 2=Hard, 3=Good, 4=Easy
            String gradingTier,
            List<QuestionGrade> questionGrades,
            List<ProgressModels.BlindSpot> newBlindSpots,
            ProgressModels.NodeProgress updatedProgress,
            List<String> newlyUnlockedNodeIds
    ) {}

    public record StartFeynmanRequest(
            String planSlug,
            String nodeId,
            String persona // interviewer | curious_novice
    ) {}

    public record FeynmanReplyRequest(
            String message
    ) {}

    public record ToolCallTrace(
            String toolName,
            String argumentsSummary,
            String resultSummary,
            long latencyMs
    ) {}

    public record FeynmanTurn(
            int turnIndex,
            String role, // tutor | learner
            String content,
            String probeFocus,
            Instant at,
            List<ToolCallTrace> toolCalls
    ) {
        public FeynmanTurn(int turnIndex, String role, String content, String probeFocus, Instant at) {
            this(turnIndex, role, content, probeFocus, at, List.of());
        }
    }

    public record FeynmanSessionView(
            String sessionId,
            String planSlug,
            String nodeId,
            String nodeTitle,
            String persona,
            String status, // ACTIVE | PASSED | FAILED
            int turnCount,
            int maxTurns,
            List<FeynmanTurn> turns,
            RubricScore finalRubric,
            String verdictSummary,
            List<ProgressModels.BlindSpot> discoveredBlindSpots,
            ProgressModels.NodeProgress updatedProgress,
            List<String> newlyUnlockedNodeIds,
            boolean usedFallback
    ) {}
}
