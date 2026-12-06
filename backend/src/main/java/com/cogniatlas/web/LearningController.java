package com.cogniatlas.web;

import com.cogniatlas.agent.FeynmanTutorAgent;
import com.cogniatlas.config.RateLimiter;
import com.cogniatlas.domain.FeynmanModels.*;
import com.cogniatlas.domain.ProgressModels.DashboardSummary;
import com.cogniatlas.domain.ProgressModels.NodeProgress;
import com.cogniatlas.service.LearningService;
import com.cogniatlas.service.PlanRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/learning")
@Tag(name = "3. 分层考官、费曼道场与 FSRS", description = "L1/L2 混合判分、L3 ReAct Function Calling 费曼考官、FSRS 衰减预测与盲区雷达")
public class LearningController {

    private final LearningService learningService;
    private final FeynmanTutorAgent feynmanAgent;
    private final PlanRepository planRepository;
    private final RateLimiter rateLimiter;

    public LearningController(
            LearningService learningService,
            FeynmanTutorAgent feynmanAgent,
            PlanRepository planRepository,
            RateLimiter rateLimiter) {
        this.learningService = learningService;
        this.feynmanAgent = feynmanAgent;
        this.planRepository = planRepository;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/{slug}/dashboard")
    @Operation(summary = "获取今日学习仪表面板（到期抢救队列、14天 FSRS 留存曲线、30天热力与盲区）")
    public DashboardSummary getDashboard(@PathVariable String slug) {
        return learningService.getDashboard(slug);
    }

    @PostMapping("/quiz")
    @Operation(summary = "提交三题自测（支持 L1 本地 / L2 LLM-as-a-Judge 三维 Rubric + Prompt 注入隔离）")
    public QuizEvaluationResponse submitQuiz(@RequestBody SubmitQuizRequest req, HttpServletRequest httpReq) {
        if (req.useAiJudge() && !rateLimiter.tryConsume(httpReq.getRemoteAddr())) {
            throw new GlobalExceptionHandler.RateLimitExceededException("AI 评判请求触发限流，请稍后再试或关闭 AI 裁判使用 L1 极速判分。");
        }
        return feynmanAgent.evaluateQuiz(req);
    }

    @PostMapping("/feynman/start")
    @Operation(summary = "开启多轮费曼道场（架构师面试官 / 好奇小白双人格）")
    public FeynmanSessionView startFeynman(@RequestBody StartFeynmanRequest req) {
        return feynmanAgent.startFeynmanSession(req);
    }

    @PostMapping("/feynman/{sessionId}/reply")
    @Operation(summary = "发送费曼回答并触发 ReAct Function Calling 工具循环")
    public FeynmanSessionView replyFeynman(
            @PathVariable String sessionId,
            @RequestBody FeynmanReplyRequest req,
            HttpServletRequest httpReq) {
        if (!rateLimiter.tryConsume(httpReq.getRemoteAddr())) {
            throw new GlobalExceptionHandler.RateLimitExceededException("费曼对话频率受限，请稍候片刻再发。");
        }
        return feynmanAgent.replyFeynmanSession(sessionId, req.message());
    }

    @PostMapping("/{slug}/nodes/{nodeId}/undo")
    @Operation(summary = "撤销节点最近一次 FSRS 考核状态")
    public NodeProgress undoNode(@PathVariable String slug, @PathVariable String nodeId) {
        return learningService.undoLastReview(slug, nodeId);
    }

    @PostMapping("/{slug}/nodes/{nodeId}/relearn")
    @Operation(summary = "将节点标记为重学并立即推入复习队列")
    public NodeProgress relearnNode(@PathVariable String slug, @PathVariable String nodeId) {
        return learningService.relearnNode(slug, nodeId);
    }

    @PostMapping("/blindspots/{id}/resolve")
    @Operation(summary = "标记某项认知盲区已清零")
    public Map<String, Object> resolveBlindSpot(@PathVariable String id) {
        planRepository.resolveBlindSpot(id);
        return Map.of("id", id, "resolved", true);
    }
}
