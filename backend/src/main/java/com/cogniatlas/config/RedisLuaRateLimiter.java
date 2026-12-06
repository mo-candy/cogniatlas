package com.cogniatlas.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Distributed atomic Token Bucket rate limiter backed by Redis + Lua (token_bucket.lua).
 * Active under Spring profile "prod" (Docker Compose / multi-instance cluster).
 * Gracefully degrades to local fail-open allowance if Redis is transiently unreachable.
 */
@Component
@Profile("prod")
public class RedisLuaRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisLuaRateLimiter.class);

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> script;
    private final double refillTokensPerSecond;
    private final double capacity;

    @SuppressWarnings("rawtypes")
    public RedisLuaRateLimiter(
            StringRedisTemplate redisTemplate,
            @Value("${cogniatlas.rate-limit.requests-per-minute:30}") int requestsPerMinute,
            @Value("${cogniatlas.rate-limit.burst:10}") int burst) {
        this.redisTemplate = redisTemplate;
        this.refillTokensPerSecond = Math.max(1, requestsPerMinute) / 60.0;
        this.capacity = Math.max(1, burst);
        this.script = new DefaultRedisScript<>();
        this.script.setLocation(new ClassPathResource("lua/token_bucket.lua"));
        this.script.setResultType(List.class);
    }

    @Override
    public boolean tryConsume(String key) {
        String redisKey = "cogniatlas:rl:" + ((key == null || key.isBlank()) ? "anonymous" : key.trim());
        try {
            List<?> res = redisTemplate.execute(
                    script,
                    List.of(redisKey),
                    String.valueOf(capacity),
                    String.valueOf(refillTokensPerSecond),
                    String.valueOf(System.currentTimeMillis()),
                    "1",
                    "1800"
            );
            if (res != null && !res.isEmpty() && res.get(0) instanceof Number n) {
                return n.longValue() == 1L;
            }
            return true;
        } catch (Exception ex) {
            log.warn("Redis Lua rate limiter unreachable, failing open for key {}: {}", redisKey, ex.getMessage());
            return true;
        }
    }

    @Override
    public int estimatedRemaining(String key) {
        String redisKey = "cogniatlas:rl:" + ((key == null || key.isBlank()) ? "anonymous" : key.trim());
        try {
            Object raw = redisTemplate.opsForHash().get(redisKey, "tokens");
            if (raw != null) {
                return (int) Math.floor(Double.parseDouble(raw.toString()));
            }
        } catch (Exception ignored) {
        }
        return (int) capacity;
    }

    @Override
    public String backendType() {
        return "REDIS_LUA_DISTRIBUTED";
    }
}
