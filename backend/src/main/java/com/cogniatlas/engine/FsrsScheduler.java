package com.cogniatlas.engine;

import com.cogniatlas.domain.ProgressModels.*;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * FSRS-4.5 inspired spaced-repetition memory scheduler.
 * Models Stability (S, days for retrievability to drop to 90%), Difficulty (D in [1, 10]),
 * and power-law Retrievability R(t, S) = (1 + t / (9 * S))^-1.
 */
@Component
public class FsrsScheduler {

    public static final double DESIRED_RETENTION = 0.90;
    public static final double DECAY_ALERT_THRESHOLD = 0.80;

    // FSRS initial stability weights for ratings 1(Again), 2(Hard), 3(Good), 4(Easy)
    private static final double[] INIT_STABILITY = {0.0, 0.4, 1.2, 3.2, 7.5};

    public NodeProgress initialProgress(String planSlug, String nodeId, boolean unlocked) {
        return new NodeProgress(
                planSlug,
                nodeId,
                unlocked ? "available" : "locked",
                0.0,
                5.0,
                0,
                0,
                0,
                null,
                null,
                null,
                unlocked ? 0.0 : 0.0,
                false,
                List.of()
        );
    }

    /**
     * Converts normalized score [0..100] and pass flag to FSRS rating [1..4].
     */
    public int scoreToRating(boolean passed, double score) {
        if (!passed || score < 60.0) {
            return 1; // Again
        }
        if (score < 74.0) {
            return 2; // Hard
        }
        if (score < 89.0) {
            return 3; // Good
        }
        return 4; // Easy
    }

    /**
     * Predicts current memory retrievability R(t, S) = (1 + t / (9 * S))^-1.
     */
    public double predictRetrievability(double stabilityDays, Instant lastReviewedAt, Instant now) {
        if (stabilityDays <= 0.0 || lastReviewedAt == null) {
            return 0.0;
        }
        double elapsedDays = Math.max(0.0, Duration.between(lastReviewedAt, now).toSeconds() / 86400.0);
        return 1.0 / (1.0 + elapsedDays / (9.0 * stabilityDays));
    }

    public boolean isDecaying(String state, double stability, Instant lastReviewedAt, Instant dueAt, Instant now) {
        if ("locked".equals(state) || "available".equals(state) || lastReviewedAt == null) {
            return false;
        }
        if (dueAt != null && !dueAt.isAfter(now)) {
            return true;
        }
        return predictRetrievability(stability, lastReviewedAt, now) < DECAY_ALERT_THRESHOLD;
    }

    public NodeProgress enrichDynamicFields(NodeProgress p, Instant now) {
        double r = predictRetrievability(p.stability(), p.lastReviewedAt(), now);
        boolean decaying = isDecaying(p.state(), p.stability(), p.lastReviewedAt(), p.dueAt(), now);
        return new NodeProgress(
                p.planSlug(), p.nodeId(), p.state(), p.stability(), p.difficulty(),
                p.reps(), p.lapses(), p.correctStreak(), p.lastScore(),
                p.dueAt(), p.lastReviewedAt(), round3(r), decaying, p.history()
        );
    }

    public NodeProgress applyReview(NodeProgress prev, boolean passed, double score, String mode, Instant now) {
        int rating = scoreToRating(passed, score);
        double oldS = prev.stability();
        double oldD = prev.difficulty() <= 0.0 ? 5.0 : prev.difficulty();

        HistorySnapshot snap = new HistorySnapshot(
                now, passed, round1(score), mode,
                prev.state(), oldS, oldD,
                prev.reps(), prev.lapses(), prev.correctStreak(), prev.dueAt()
        );
        List<HistorySnapshot> nextHistory = new ArrayList<>(prev.history() == null ? List.of() : prev.history());
        nextHistory.add(snap);
        if (nextHistory.size() > 25) {
            nextHistory = nextHistory.subList(nextHistory.size() - 25, nextHistory.size());
        }

        double newD;
        double newS;
        int nextReps = prev.reps() + 1;
        int nextLapses = prev.lapses();
        int nextStreak = prev.correctStreak();

        if (prev.reps() == 0 || oldS <= 0.0) {
            newD = clamp(5.5 - (rating - 3) * 0.9, 1.0, 10.0);
            newS = INIT_STABILITY[rating];
        } else {
            double r = predictRetrievability(oldS, prev.lastReviewedAt(), now);
            newD = clamp(oldD - 0.65 * (rating - 3) + 0.1 * (5.0 - oldD), 1.0, 10.0);
            if (rating == 1) {
                // Memory lapse: sharply contract stability
                newS = Math.max(0.5, oldS * 0.35);
            } else {
                double hardPenalty = (rating == 2) ? 0.78 : 1.0;
                double easyBonus = (rating == 4) ? 1.32 : 1.0;
                double growth = 1.0 + Math.exp(0.95) * (11.0 - newD) * Math.pow(oldS, -0.18)
                        * (Math.exp(0.8 * (1.0 - r)) - 1.0) * hardPenalty * easyBonus;
                // Ensure meaningful interval growth even on early same-day successful review
                newS = Math.min(365.0, Math.max(oldS * (rating == 2 ? 1.2 : 1.6), oldS * growth));
            }
        }

        if (rating == 1) {
            nextLapses += 1;
            nextStreak = 0;
        } else {
            nextStreak += 1;
        }

        // Next review interval where predicted retention drops to DESIRED_RETENTION (90%)
        double intervalDays = Math.max(rating == 1 ? 0.5 : 1.0,
                9.0 * newS * (1.0 / DESIRED_RETENTION - 1.0));
        Instant nextDue = now.plusSeconds(Math.round(intervalDays * 86400.0));

        String nextState;
        if (rating == 1) {
            nextState = "in_progress";
        } else if (nextStreak >= 3 && newS >= 21.0) {
            nextState = "overlearned";
        } else if (passed) {
            nextState = "passed";
        } else {
            nextState = "in_progress";
        }

        return new NodeProgress(
                prev.planSlug(),
                prev.nodeId(),
                nextState,
                round2(newS),
                round2(newD),
                nextReps,
                nextLapses,
                nextStreak,
                round1(score),
                nextDue,
                now,
                1.0,
                false,
                List.copyOf(nextHistory)
        );
    }

    public NodeProgress undoLast(NodeProgress current, Instant now) {
        if (current.history() == null || current.history().isEmpty()) {
            return null;
        }
        List<HistorySnapshot> copy = new ArrayList<>(current.history());
        HistorySnapshot last = copy.remove(copy.size() - 1);
        Instant restoredLastReviewed = copy.isEmpty() ? null : copy.get(copy.size() - 1).at();
        NodeProgress restored = new NodeProgress(
                current.planSlug(),
                current.nodeId(),
                last.previousState(),
                last.previousStability(),
                last.previousDifficulty(),
                last.previousReps(),
                last.previousLapses(),
                last.previousStreak(),
                copy.isEmpty() ? null : copy.get(copy.size() - 1).score(),
                last.previousDueAt(),
                restoredLastReviewed,
                0.0,
                false,
                List.copyOf(copy)
        );
        return enrichDynamicFields(restored, now);
    }

    public NodeProgress resetForRelearn(NodeProgress current, Instant now) {
        return new NodeProgress(
                current.planSlug(),
                current.nodeId(),
                "in_progress",
                0.5,
                Math.min(10.0, current.difficulty() + 0.5),
                current.reps(),
                current.lapses() + 1,
                0,
                null,
                now,
                now,
                0.5,
                true,
                current.history()
        );
    }

    /**
     * Projects aggregate memory retention over the next N days to power the decay chart.
     */
    public List<RetentionPoint> buildRetentionForecast(List<NodeProgress> progresses, int days, Instant now) {
        List<NodeProgress> active = progresses.stream()
                .filter(p -> p.stability() > 0.0 && p.lastReviewedAt() != null)
                .toList();

        List<RetentionPoint> points = new ArrayList<>(days + 1);
        LocalDate startDate = LocalDate.ofInstant(now, ZoneOffset.UTC);

        for (int offset = 0; offset <= days; offset++) {
            Instant target = now.plusSeconds(offset * 86400L);
            double avgR = 0.0;
            int dueCount = 0;
            if (!active.isEmpty()) {
                double sum = 0.0;
                for (NodeProgress p : active) {
                    sum += predictRetrievability(p.stability(), p.lastReviewedAt(), target);
                    if (p.dueAt() != null && !p.dueAt().isAfter(target)) {
                        dueCount++;
                    }
                }
                avgR = sum / active.size();
            } else {
                // Show clean illustrative baseline decay curve when user hasn't reviewed any node yet
                avgR = Math.max(0.45, 1.0 / (1.0 + offset / (9.0 * 3.5)));
            }
            points.add(new RetentionPoint(
                    offset,
                    startDate.plusDays(offset).toString().substring(5),
                    round3(avgR),
                    dueCount
            ));
        }
        return points;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
