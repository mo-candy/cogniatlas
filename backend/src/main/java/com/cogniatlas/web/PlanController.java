package com.cogniatlas.web;

import com.cogniatlas.domain.KnowledgeModels.*;
import com.cogniatlas.domain.ProgressModels.AtlasGraphResponse;
import com.cogniatlas.service.LearningService;
import com.cogniatlas.service.PlanRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/plans")
@Tag(name = "1. 知识星图与导出", description = "学习计划管理、DAG 分层布局、广场克隆及 Obsidian / Anki 导出")
public class PlanController {

    private final LearningService learningService;
    private final PlanRepository planRepository;

    public PlanController(LearningService learningService, PlanRepository planRepository) {
        this.learningService = learningService;
        this.planRepository = planRepository;
    }

    @GetMapping
    @Operation(summary = "列出全部学习星图（含进度统计）")
    public List<PlanSummary> listPlans() {
        return learningService.listPlans();
    }

    @GetMapping("/{slug}")
    @Operation(summary = "获取完整学习计划文档（含讲义、三题、排期与原文切片）")
    public PlanDocument getPlanDocument(@PathVariable String slug) {
        return learningService.getPlanDocument(slug);
    }

    @GetMapping("/{slug}/atlas")
    @Operation(summary = "获取 Kahn 分层布局后的交互式认知星图数据")
    public AtlasGraphResponse getAtlasGraph(@PathVariable String slug) {
        return learningService.getAtlasGraph(slug);
    }

    @PostMapping("/{slug}/publish")
    @Operation(summary = "切换星图在广场的公开状态")
    public Map<String, Object> togglePublic(@PathVariable String slug, @RequestBody Map<String, Boolean> body) {
        boolean isPublic = Boolean.TRUE.equals(body.get("isPublic"));
        planRepository.setPublic(slug, isPublic);
        return Map.of("slug", slug, "isPublic", isPublic);
    }

    @PostMapping("/{slug}/clone")
    @Operation(summary = "一键克隆公开星图为个人独立副本")
    public PlanSummary clonePlan(@PathVariable String slug) {
        return learningService.clonePublicPlan(slug);
    }

    @GetMapping(value = "/{slug}/export/obsidian", produces = MediaType.TEXT_MARKDOWN_VALUE)
    @Operation(summary = "导出 Obsidian 双链 Markdown 知识库")
    public ResponseEntity<String> exportObsidian(@PathVariable String slug) {
        String md = learningService.exportObsidianMarkdown(slug);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + slug + "-obsidian.md\"")
                .body(md);
    }

    @GetMapping(value = "/{slug}/export/anki", produces = "text/tab-separated-values;charset=UTF-8")
    @Operation(summary = "导出 Anki 间隔复习 TSV 牌组")
    public ResponseEntity<String> exportAnki(@PathVariable String slug) {
        String tsv = learningService.exportAnkiTsv(slug);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + slug + "-anki.tsv\"")
                .body(tsv);
    }
}
