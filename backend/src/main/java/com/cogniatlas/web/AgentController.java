package com.cogniatlas.web;

import com.cogniatlas.agent.AgentRunRepository;
import com.cogniatlas.agent.PlanningOrchestrator;
import com.cogniatlas.agent.SseBroadcaster;
import com.cogniatlas.config.RateLimiter;
import com.cogniatlas.domain.AgentModels.AgentRunView;
import com.cogniatlas.domain.AgentModels.PlanGenerateRequest;
import com.cogniatlas.domain.KnowledgeModels.PlanSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
@Tag(name = "2. 异步 Agent 编排与 SSE", description = "目标拆解 / Document-to-DAG 持久化状态机、Idempotency-Key 幂等与实时流式推送")
public class AgentController {

    private final PlanningOrchestrator orchestrator;
    private final AgentRunRepository runRepository;
    private final SseBroadcaster sseBroadcaster;
    private final RateLimiter rateLimiter;

    public AgentController(
            PlanningOrchestrator orchestrator,
            AgentRunRepository runRepository,
            SseBroadcaster sseBroadcaster,
            RateLimiter rateLimiter) {
        this.orchestrator = orchestrator;
        this.runRepository = runRepository;
        this.sseBroadcaster = sseBroadcaster;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/runs")
    @Operation(summary = "提交异步编排任务（支持 Idempotency-Key 并发幂等防重与令牌桶限流）")
    public AgentRunView startPlanRun(
            @RequestBody PlanGenerateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest httpReq) {
        String clientKey = httpReq.getRemoteAddr();
        if (!rateLimiter.tryConsume(clientKey)) {
            throw new GlobalExceptionHandler.RateLimitExceededException("请求过于频繁，已触发令牌桶限流保护，请稍后再试。");
        }
        return orchestrator.submitRun(request, idempotencyKey);
    }

    @GetMapping("/runs")
    @Operation(summary = "查询最近异步编排历史记录")
    public List<AgentRunView> listRecentRuns(@RequestParam(defaultValue = "12") int limit) {
        return runRepository.findRecentRuns(Math.min(50, Math.max(1, limit)));
    }

    @GetMapping("/runs/{runId}")
    @Operation(summary = "查询单个编排任务的完整步骤轨迹与待审草稿")
    public AgentRunView getRun(@PathVariable String runId) {
        return runRepository.findRun(runId)
                .orElseThrow(() -> new IllegalArgumentException("未找到任务：" + runId));
    }

    @GetMapping(value = "/runs/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅 SSE 实时编排流（支持断线历史步骤重放，关闭反向代理缓冲）")
    public SseEmitter streamRun(@PathVariable String runId, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");
        AgentRunView current = runRepository.findRun(runId).orElse(null);
        return sseBroadcaster.subscribe(runId, current);
    }

    @PostMapping("/runs/{runId}/confirm")
    @Operation(summary = "人工确认闸门：审阅无误后正式落库并初始化 FSRS 进度")
    public PlanSummary confirmRun(
            @PathVariable String runId,
            @RequestBody(required = false) Map<String, Boolean> body) {
        boolean publish = body != null && Boolean.TRUE.equals(body.get("publishToSquare"));
        return orchestrator.confirmDraft(runId, publish);
    }
}
