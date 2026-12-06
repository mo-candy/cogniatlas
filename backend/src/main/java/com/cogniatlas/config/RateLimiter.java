package com.cogniatlas.config;

/**
 * Strategy interface for Token Bucket rate limiting.
 * - Local / default profile: Lock-free CAS CaffeineRateLimiter
 * - Production Docker profile: Atomic RedisLuaRateLimiter (token_bucket.lua)
 */
public interface RateLimiter {
    boolean tryConsume(String key);

    int estimatedRemaining(String key);

    String backendType();
}
