package com.cogniatlas.web;

import com.cogniatlas.service.EvalRunnerService;
import com.cogniatlas.service.EvalRunnerService.EvalReportView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/eval")
@Tag(name = "5. 自动化 Eval 可靠性评测", description = "15 场景故障注入压力基准与真实大模型 Live Eval 评测")
public class EvalController {

    private final EvalRunnerService evalRunner;

    public EvalController(EvalRunnerService evalRunner) {
        this.evalRunner = evalRunner;
    }

    @GetMapping("/reports")
    @Operation(summary = "查询历史 Eval 评测报告列表")
    public List<EvalReportView> listReports(@RequestParam(defaultValue = "10") int limit) {
        return evalRunner.listRecentReports(Math.min(30, Math.max(1, limit)));
    }

    @PostMapping("/run")
    @Operation(summary = "触发 15 场景故障注入 Eval 或真实大模型 Live Eval")
    public EvalReportView runBenchmark(@RequestBody(required = false) Map<String, Object> body) {
        boolean live = body != null && Boolean.TRUE.equals(body.get("liveLlm"));
        int maxCases = 15;
        if (body != null && body.get("maxCases") instanceof Number n) {
            maxCases = n.intValue();
        }
        return evalRunner.runBenchmark(live, maxCases);
    }
}
