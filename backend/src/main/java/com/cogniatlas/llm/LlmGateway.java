package com.cogniatlas.llm;

import com.cogniatlas.agent.AgentRunRepository;
import com.cogniatlas.config.CryptoService;
import com.cogniatlas.service.PlanRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Unified production-grade LLM Gateway (OpenAI / DeepSeek / Qwen / Ollama compatible):
 * - Runtime encrypted settings resolution (DB overrides env)
 * - Exponential backoff retry ONLY on transient failures (429, 5xx, IO/timeout)
 * - Consecutive-failure Circuit Breaker (CLOSED -> OPEN -> HALF_OPEN)
 * - Per-call latency & token usage audit logging
 */
@Component
public class LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    public static final String KEY_BASE_URL = "llm.base_url";
    public static final String KEY_MODEL = "llm.model";
    public static final String KEY_API_KEY = "llm.api_key";

    private static final int CIRCUIT_FAILURE_THRESHOLD = 5;
    private static final long CIRCUIT_OPEN_COOLDOWN_MS = 45_000L;

    private final PlanRepository planRepository;
    private final AgentRunRepository auditRepository;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final String defaultBaseUrl;
    private final String defaultModel;
    private final String defaultApiKey;
    private final int timeoutMs;
    private final int maxRetries;

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicReference<Instant> circuitOpenUntil = new AtomicReference<>(null);

    public LlmGateway(
            PlanRepository planRepository,
            AgentRunRepository auditRepository,
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            @Value("${cogniatlas.llm.base-url:https://api.deepseek.com/v1}") String defaultBaseUrl,
            @Value("${cogniatlas.llm.model:deepseek-chat}") String defaultModel,
            @Value("${cogniatlas.llm.api-key:}") String defaultApiKey,
            @Value("${cogniatlas.llm.timeout-ms:45000}") int timeoutMs,
            @Value("${cogniatlas.llm.max-retries:2}") int maxRetries) {
        this.planRepository = planRepository;
        this.auditRepository = auditRepository;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
        this.defaultApiKey = defaultApiKey;
        this.timeoutMs = timeoutMs;
        this.maxRetries = maxRetries;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(12))
                .build();
    }

    public record RuntimeLlmSettings(String baseUrl, String model, String apiKey, boolean configured) {}

    public record ChatMessage(String role, String content) {}

    public record LlmResponse(
            boolean success,
            String content,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            String model,
            String errorCode,
            String errorMessage
    ) {}

    public RuntimeLlmSettings resolveSettings() {
        String baseUrl = planRepository.findSetting(KEY_BASE_URL)
                .map(PlanRepository.SettingRow::value)
                .filter(s -> !s.isBlank())
                .orElse(defaultBaseUrl);

        String model = planRepository.findSetting(KEY_MODEL)
                .map(PlanRepository.SettingRow::value)
                .filter(s -> !s.isBlank())
                .orElse(defaultModel);

        String apiKey = planRepository.findSetting(KEY_API_KEY)
                .map(row -> row.encrypted() ? cryptoService.decrypt(row.value()) : row.value())
                .filter(s -> !s.isBlank())
                .orElse(defaultApiKey);

        String normalized = normalizeBaseUrl(baseUrl);
        boolean configured = (apiKey != null && !apiKey.isBlank()) || isLoopbackBaseUrl(normalized);
        return new RuntimeLlmSettings(normalized, model.trim(), apiKey == null ? "" : apiKey.trim(), configured);
    }

    public static boolean isLoopbackBaseUrl(String url) {
        if (url == null || url.isBlank()) return false;
        try {
            String host = URI.create(url.trim()).getHost();
            if (host == null) return false;
            String lower = host.toLowerCase(Locale.ROOT);
            return "127.0.0.1".equals(lower) || "localhost".equals(lower) || "::1".equals(lower) || "[::1]".equals(lower);
        } catch (Exception ex) {
            return false;
        }
    }

    public void saveSettings(String baseUrl, String model, String apiKeyOrBlank) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            planRepository.upsertSetting(KEY_BASE_URL, normalizeBaseUrl(baseUrl), false);
        }
        if (model != null && !model.isBlank()) {
            planRepository.upsertSetting(KEY_MODEL, model.trim(), false);
        }
        if (apiKeyOrBlank != null && !apiKeyOrBlank.isBlank()) {
            planRepository.upsertSetting(KEY_API_KEY, cryptoService.encrypt(apiKeyOrBlank.trim()), true);
            // Reset circuit on fresh key update
            resetCircuit();
        }
    }

    public String getCircuitState() {
        Instant until = circuitOpenUntil.get();
        if (until == null) return "CLOSED";
        if (Instant.now().isBefore(until)) return "OPEN";
        return "HALF_OPEN";
    }

    public int getConsecutiveFailures() {
        return consecutiveFailures.get();
    }

    public void resetCircuit() {
        consecutiveFailures.set(0);
        circuitOpenUntil.set(null);
    }

    public LlmResponse chat(String runId, String operation, List<ChatMessage> messages,
                            boolean jsonMode, double temperature) {
        RuntimeLlmSettings cfg = resolveSettings();
        if (!cfg.configured()) {
            return new LlmResponse(false, null, 0, 0, 0, cfg.model(), "NOT_CONFIGURED",
                    "未配置大模型 API Key，将自动使用本地确定性引擎。");
        }

        if ("OPEN".equals(getCircuitState())) {
            auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                    0, 0, 0, false, true, "CIRCUIT_OPEN");
            return new LlmResponse(false, null, 0, 0, 0, cfg.model(), "CIRCUIT_OPEN",
                    "上游 LLM 熔断器处于开启冷却期，已自动切换本地降级引擎。");
        }

        String endpoint = cfg.baseUrl() + "/chat/completions";
        long startAll = System.currentTimeMillis();
        String lastErrorCode = "UNKNOWN";
        String lastErrorMsg = "LLM call failed";

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            long attemptStart = System.currentTimeMillis();
            try {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("model", cfg.model());
                body.put("messages", messages.stream()
                        .map(m -> Map.of("role", m.role(), "content", m.content()))
                        .toList());
                body.put("temperature", temperature);
                if (jsonMode) {
                    body.put("response_format", Map.of("type", "json_object"));
                }

                String jsonBody = objectMapper.writeValueAsString(body);
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                        .uri(URI.create(endpoint))
                        .timeout(Duration.ofMillis(timeoutMs))
                        .header("Content-Type", "application/json");
                if (cfg.apiKey() != null && !cfg.apiKey().isBlank()) {
                    reqBuilder.header("Authorization", "Bearer " + cfg.apiKey());
                }
                HttpRequest request = reqBuilder
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();

                HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                long latency = System.currentTimeMillis() - attemptStart;
                int status = resp.statusCode();

                if (status >= 200 && status < 300) {
                    JsonNode root = objectMapper.readTree(resp.body());
                    String content = root.path("choices").path(0).path("message").path("content").asText("");
                    int pt = root.path("usage").path("prompt_tokens").asInt(0);
                    int ct = root.path("usage").path("completion_tokens").asInt(0);

                    resetCircuit();
                    auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                            pt, ct, latency, true, false, null);
                    return new LlmResponse(true, content, pt, ct, latency, cfg.model(), null, null);
                }

                lastErrorCode = "HTTP_" + status;
                lastErrorMsg = "HTTP " + status + ": " + truncate(resp.body(), 240);

                // Non-retryable client auth / bad request errors: fail fast immediately
                if (status == 400 || status == 401 || status == 403 || status == 404) {
                    auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                            0, 0, latency, false, true, lastErrorCode);
                    return new LlmResponse(false, null, 0, 0, latency, cfg.model(), lastErrorCode, lastErrorMsg);
                }

                // Retryable (429 / 5xx)
                log.warn("Transient LLM error {} on {} (attempt {}/{})", status, operation, attempt + 1, maxRetries + 1);
            } catch (Exception ex) {
                lastErrorCode = ex.getClass().getSimpleName();
                lastErrorMsg = ex.getMessage() != null ? ex.getMessage() : lastErrorCode;
                log.warn("LLM exception on {} (attempt {}/{}): {}", operation, attempt + 1, maxRetries + 1, lastErrorMsg);
            }

            if (attempt < maxRetries) {
                try {
                    long backoffMs = (long) (600 * Math.pow(2, attempt) + Math.random() * 250);
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= CIRCUIT_FAILURE_THRESHOLD) {
            circuitOpenUntil.set(Instant.now().plusMillis(CIRCUIT_OPEN_COOLDOWN_MS));
        }

        long totalLat = System.currentTimeMillis() - startAll;
        auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                0, 0, totalLat, false, true, lastErrorCode);
        return new LlmResponse(false, null, 0, 0, totalLat, cfg.model(), lastErrorCode, lastErrorMsg);
    }

    public record ToolCallItem(String id, String name, String argumentsJson) {}

    public record ToolChatResponse(
            boolean success,
            String content,
            List<ToolCallItem> toolCalls,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            String model,
            String errorCode,
            String errorMessage
    ) {}

    /**
     * OpenAI / DeepSeek Function Calling endpoint supporting multi-step ReAct tool loops.
     */
    public ToolChatResponse chatWithTools(String runId, String operation,
                                          List<Map<String, Object>> messages,
                                          List<Map<String, Object>> tools,
                                          double temperature) {
        RuntimeLlmSettings cfg = resolveSettings();
        if (!cfg.configured()) {
            return new ToolChatResponse(false, "", List.of(), 0, 0, 0, cfg.model(), "NOT_CONFIGURED", "未配置 API Key");
        }
        if ("OPEN".equals(getCircuitState())) {
            auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                    0, 0, 0, false, true, "CIRCUIT_OPEN");
            return new ToolChatResponse(false, "", List.of(), 0, 0, 0, cfg.model(), "CIRCUIT_OPEN", "熔断器开启");
        }

        String endpoint = cfg.baseUrl() + "/chat/completions";
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", cfg.model());
            body.put("messages", messages);
            body.put("temperature", temperature);
            if (tools != null && !tools.isEmpty()) {
                body.put("tools", tools);
                body.put("tool_choice", "auto");
            }

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json");
            if (cfg.apiKey() != null && !cfg.apiKey().isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + cfg.apiKey());
            }
            HttpRequest request = reqBuilder
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            long latency = System.currentTimeMillis() - start;
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode msgNode = root.path("choices").path(0).path("message");
                String content = msgNode.path("content").isNull() ? "" : msgNode.path("content").asText("");
                List<ToolCallItem> calls = new ArrayList<>();
                JsonNode tcArr = msgNode.path("tool_calls");
                if (tcArr.isArray()) {
                    for (JsonNode tc : tcArr) {
                        calls.add(new ToolCallItem(
                                tc.path("id").asText("call_" + calls.size()),
                                tc.path("function").path("name").asText(""),
                                tc.path("function").path("arguments").asText("{}")
                        ));
                    }
                }
                int pt = root.path("usage").path("prompt_tokens").asInt(0);
                int ct = root.path("usage").path("completion_tokens").asInt(0);
                resetCircuit();
                auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                        pt, ct, latency, true, false, null);
                return new ToolChatResponse(true, content, calls, pt, ct, latency, cfg.model(), null, null);
            }

            String errCode = "HTTP_" + resp.statusCode();
            auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                    0, 0, latency, false, true, errCode);
            return new ToolChatResponse(false, "", List.of(), 0, 0, latency, cfg.model(), errCode, truncate(resp.body(), 200));
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - start;
            String code = ex.getClass().getSimpleName();
            if (consecutiveFailures.incrementAndGet() >= CIRCUIT_FAILURE_THRESHOLD) {
                circuitOpenUntil.set(Instant.now().plusMillis(CIRCUIT_OPEN_COOLDOWN_MS));
            }
            auditRepository.recordLlmAudit(runId, operation, cfg.baseUrl(), cfg.model(),
                    0, 0, latency, false, true, code);
            return new ToolChatResponse(false, "", List.of(), 0, 0, latency, cfg.model(), code, ex.getMessage());
        }
    }

    /**
     * Extracts clean JSON object even if a provider wraps output in markdown code fences.
     */
    public String extractJsonObject(String raw) {
        if (raw == null) return "{}";
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
            trimmed = trimmed.trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1);
        }
        return trimmed;
    }

    private String normalizeBaseUrl(String raw) {
        String s = raw == null ? "https://api.deepseek.com/v1" : raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (!s.endsWith("/v1") && s.contains("deepseek.com")) {
            s = s + "/v1";
        }
        return s;
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
