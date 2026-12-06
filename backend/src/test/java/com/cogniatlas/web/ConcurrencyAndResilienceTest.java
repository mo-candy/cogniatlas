package com.cogniatlas.web;

import com.cogniatlas.agent.PlanningOrchestrator;
import com.cogniatlas.config.RateLimiterService;
import com.cogniatlas.domain.AgentModels.AgentRunView;
import com.cogniatlas.domain.AgentModels.PlanGenerateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency & Resilience stress tests proving:
 * 1. 20 concurrent threads submitting the exact same Idempotency-Key create strictly 1 AgentRun (0 duplicate billing).
 * 2. 30 concurrent threads competing for a burst=5 CAS lock-free token bucket allow strictly 5 requests (0 race over-allocation).
 */
@SpringBootTest
@ActiveProfiles("test")
class ConcurrencyAndResilienceTest {

    @Autowired
    private PlanningOrchestrator orchestrator;

    @Test
    void idempotencyKeyGuaranteesSingleRunUnder20ThreadConcurrencyStorm() throws Exception {
        int threads = 20;
        String sharedKey = "stress-idem-20-threads-001";
        PlanGenerateRequest req = new PlanGenerateRequest(
                "并发压力测试：Redis Lua 原子限流", "beginner", "intermediate",
                4, 30, 2, List.of(), null, null
        );

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                AgentRunView run = orchestrator.submitRun(req, sharedKey);
                return run.runId();
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        List<String> returnedRunIds = new ArrayList<>();
        for (Future<String> f : futures) {
            returnedRunIds.add(f.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        Set<String> uniqueRunIds = returnedRunIds.stream().collect(Collectors.toSet());
        assertThat(returnedRunIds).hasSize(threads);
        assertThat(uniqueRunIds).hasSize(1);
    }

    @Test
    void casLockFreeTokenBucketAllowsExactBurstUnder30ConcurrentThreads() throws Exception {
        int threads = 30;
        int burst = 5;
        RateLimiterService limiter = new RateLimiterService(1, burst); // negligible refill during instant burst

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (limiter.tryConsume("stress-client")) {
                    allowed.incrementAndGet();
                } else {
                    rejected.incrementAndGet();
                }
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        for (Future<?> f : futures) {
            f.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(allowed.get()).isEqualTo(burst);
        assertThat(rejected.get()).isEqualTo(threads - burst);
    }
}
