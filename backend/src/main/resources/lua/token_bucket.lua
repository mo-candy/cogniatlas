-- Atomic Distributed Token Bucket Rate Limiter (Redis Lua)
-- Guarantees zero race-condition over-allocation across multiple Spring Boot instances.
-- KEYS[1] = bucket key (e.g. "cogniatlas:rl:<clientIp>")
-- ARGV[1] = capacity (max burst tokens)
-- ARGV[2] = refill_rate (tokens per second)
-- ARGV[3] = now_ms (current epoch milliseconds)
-- ARGV[4] = requested_tokens (default 1)
-- ARGV[5] = ttl_seconds (idle eviction TTL)
-- Returns: { allowed (1 or 0), remaining_tokens_floor }

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local refill_rate = tonumber(ARGV[2])
local now_ms = tonumber(ARGV[3])
local requested = tonumber(ARGV[4])
local ttl_sec = tonumber(ARGV[5])

local data = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(data[1])
local last_ts = tonumber(data[2])

if tokens == nil or last_ts == nil then
  tokens = capacity
  last_ts = now_ms
else
  local elapsed_sec = math.max(0, (now_ms - last_ts) / 1000.0)
  tokens = math.min(capacity, tokens + elapsed_sec * refill_rate)
  last_ts = now_ms
end

local allowed = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
end

redis.call('HMSET', key, 'tokens', tokens, 'ts', last_ts)
redis.call('EXPIRE', key, ttl_sec)

return { allowed, math.floor(tokens) }
