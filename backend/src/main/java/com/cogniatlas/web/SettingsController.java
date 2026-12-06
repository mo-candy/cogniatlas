package com.cogniatlas.web;

import com.cogniatlas.agent.AgentRunRepository;
import com.cogniatlas.config.CryptoService;
import com.cogniatlas.config.RateLimiter;
import com.cogniatlas.domain.AgentModels.ObservabilitySnapshot;
import com.cogniatlas.llm.LlmGateway;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/settings")
@Tag(name = "4. LLM 网关配置与可观测性", description = "AES-256-GCM 密钥安全存储、连通探活、三态熔断器与 Token/延迟审计")
public class SettingsController {

    private final LlmGateway llmGateway;
    private final CryptoService cryptoService;
    private final AgentRunRepository auditRepository;
    private final RateLimiter rateLimiter;

    public SettingsController(
            LlmGateway llmGateway,
            CryptoService cryptoService,
            AgentRunRepository auditRepository,
            RateLimiter rateLimiter) {
        this.llmGateway = llmGateway;
        this.cryptoService = cryptoService;
        this.auditRepository = auditRepository;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping
    @Operation(summary = "读取当前脱敏后的模型网关配置")
    public Map<String, Object> getSettings() {
        LlmGateway.RuntimeLlmSettings cfg = llmGateway.resolveSettings();
        return Map.of(
                "baseUrl", cfg.baseUrl(),
                "model", cfg.model(),
                "configured", cfg.configured(),
                "maskedApiKey", cryptoService.maskKey(cfg.apiKey()),
                "circuitState", llmGateway.getCircuitState()
        );
    }

    @PutMapping
    @Operation(summary = "更新并 AES-256-GCM 加密保存模型配置")
    public Map<String, Object> updateSettings(@RequestBody Map<String, String> body) {
        llmGateway.saveSettings(body.get("baseUrl"), body.get("model"), body.get("apiKey"));
        return getSettings();
    }

    @PostMapping("/test")
    @Operation(summary = "实时探活测试模型连通性与首包延迟")
    public Map<String, Object> testConnection() {
        LlmGateway.LlmResponse resp = llmGateway.chat(
                null, "test_conn",
                List.of(
                        new LlmGateway.ChatMessage("system", "Reply strictly with JSON: {\"ok\":true,\"greeting\":\"connected\"}"),
                        new LlmGateway.ChatMessage("user", "ping")
                ),
                true, 0.0
        );
        return Map.of(
                "success", resp.success(),
                "model", resp.model(),
                "latencyMs", resp.latencyMs(),
                "promptTokens", resp.promptTokens(),
                "completionTokens", resp.completionTokens(),
                "errorCode", resp.errorCode() == null ? "" : resp.errorCode(),
                "errorMessage", resp.errorMessage() == null ? "" : resp.errorMessage()
        );
    }

    @PostMapping("/circuit/reset")
    @Operation(summary = "手动复位 LLM 网关熔断器")
    public Map<String, Object> resetCircuit() {
        llmGateway.resetCircuit();
        return Map.of("circuitState", llmGateway.getCircuitState());
    }

    @GetMapping("/observability")
    @Operation(summary = "获取网关监控聚合指标与最近 25 条 LLM 调用审计日志")
    public ObservabilitySnapshot getObservability(HttpServletRequest req) {
        AgentRunRepository.AuditAggregates agg = auditRepository.computeAuditAggregates();
        double successRate = agg.totalCalls() == 0 ? 100.0
                : Math.round((agg.okCalls() * 1000.0) / agg.totalCalls()) / 10.0;
        double fallbackRate = agg.totalCalls() == 0 ? 0.0
                : Math.round((agg.fallbackCalls() * 1000.0) / agg.totalCalls()) / 10.0;

        return new ObservabilitySnapshot(
                llmGateway.getCircuitState(),
                llmGateway.getConsecutiveFailures(),
                agg.totalCalls(),
                successRate,
                fallbackRate,
                agg.avgLatencyMs(),
                agg.totalPromptTokens(),
                agg.totalCompletionTokens(),
                rateLimiter.estimatedRemaining(req.getRemoteAddr()),
                auditRepository.findRecentAuditLogs(25)
        );
    }
}
