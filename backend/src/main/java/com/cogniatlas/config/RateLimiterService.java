package com.cogniatlas.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Single-node Lock-Free CAS Token Bucket rate limiter backed by Caffeine cache.
 */
@Component
@Profile("!prod")
public class RateLimiterService implements RateLimiter {

    private final double refillTokensPerSecond;
    private final double capacity;
    private final Cache<String, AtomicReference<BucketState>> buckets;

    public RateLimiterService(
            @Value("${cogniatlas.rate-limit.requests-per-minute:30}") int requestsPerMinute,
            @Value("${cogniatlas.rate-limit.burst:10}") int burst) {
        this.refillTokensPerSecond = Math.max(1, requestsPerMinute) / 60.0;
        this.capacity = Math.max(1, burst);
        this.buckets = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterAccess(Duration.ofMinutes(30))
                .build();
    }

    @Override
    public boolean tryConsume(String key) {
        String bucketKey = (key == null || key.isBlank()) ? "anonymous" : key;
        long nowNanos = System.nanoTime();
        AtomicReference<BucketState> ref = buckets.get(bucketKey,
                k -> new AtomicReference<>(new BucketState(capacity, nowNanos)));

        while (true) {
            BucketState current = ref.get();
            double elapsedSeconds = Math.max(0.0, (nowNanos - current.lastRefillNanos()) / 1_000_000_000.0);
            double available = Math.min(capacity, current.tokens() + elapsedSeconds * refillTokensPerSecond);
            if (available < 1.0) {
                return false;
            }
            BucketState updated = new BucketState(available - 1.0, nowNanos);
            if (ref.compareAndSet(current, updated)) {
                return true;
            }
        }
    }

    @Override
    public int estimatedRemaining(String key) {
        AtomicReference<BucketState> ref = buckets.getIfPresent(key == null ? "anonymous" : key);
        if (ref == null) {
            return (int) capacity;
        }
        BucketState current = ref.get();
        double elapsedSeconds = Math.max(0.0, (System.nanoTime() - current.lastRefillNanos()) / 1_000_000_000.0);
        return (int) Math.floor(Math.min(capacity, current.tokens() + elapsedSeconds * refillTokensPerSecond));
    }

    @Override
    public String backendType() {
        return "CAFFEINE_CAS_LOCAL";
    }

    private record BucketState(double tokens, long lastRefillNanos) {}
}
