package com.cogniatlas.engine;

import com.cogniatlas.domain.ProgressModels.NodeProgress;
import com.cogniatlas.domain.ProgressModels.RetentionPoint;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FsrsSchedulerTest {

    private final FsrsScheduler scheduler = new FsrsScheduler();

    @Test
    void growsStabilityOnSuccessAndContractsOnLapse() {
        Instant day0 = Instant.parse("2026-12-01T00:00:00Z");
        NodeProgress init = scheduler.initialProgress("demo", "n01", true);

        NodeProgress p1 = scheduler.applyReview(init, true, 86.0, "quiz_l1", day0);
        assertThat(p1.state()).isEqualTo("passed");
        assertThat(p1.stability()).isGreaterThan(2.0);
        assertThat(p1.correctStreak()).isEqualTo(1);

        Instant day3 = day0.plusSeconds(3 * 86400L);
        NodeProgress p2 = scheduler.applyReview(p1, true, 92.0, "feynman_l3", day3);
        assertThat(p2.stability()).isGreaterThan(p1.stability());
        assertThat(p2.correctStreak()).isEqualTo(2);

        Instant day10 = day0.plusSeconds(10 * 86400L);
        NodeProgress lapsed = scheduler.applyReview(p2, false, 35.0, "quiz_l1", day10);
        assertThat(lapsed.state()).isEqualTo("in_progress");
        assertThat(lapsed.stability()).isLessThan(p2.stability());
        assertThat(lapsed.lapses()).isEqualTo(1);
        assertThat(lapsed.correctStreak()).isEqualTo(0);

        NodeProgress undone = scheduler.undoLast(lapsed, day10);
        assertThat(undone).isNotNull();
        assertThat(undone.state()).isEqualTo("passed");
        assertThat(undone.lapses()).isEqualTo(0);
    }

    @Test
    void predictsMonotonicRetrievabilityDecay() {
        Instant day0 = Instant.parse("2026-12-01T00:00:00Z");
        NodeProgress init = scheduler.initialProgress("demo", "n01", true);
        NodeProgress reviewed = scheduler.applyReview(init, true, 82.0, "quiz_l1", day0);

        List<RetentionPoint> curve = scheduler.buildRetentionForecast(List.of(reviewed), 14, day0);
        assertThat(curve).hasSize(15);
        assertThat(curve.get(0).predictedRetention()).isEqualTo(1.0);
        assertThat(curve.get(14).predictedRetention()).isLessThan(curve.get(0).predictedRetention());
    }
}
