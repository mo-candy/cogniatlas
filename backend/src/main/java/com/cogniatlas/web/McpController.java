package com.cogniatlas.web;

import com.cogniatlas.config.RateLimiter;
import com.cogniatlas.domain.KnowledgeModels.*;
import com.cogniatlas.domain.ProgressModels.*;
import com.cogniatlas.engine.HybridRetriever;
import com.cogniatlas.service.LearningService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.*;

/**
 * Streamable HTTP MCP 2025-03-26 Server endpoint (`/api/mcp`):
 * Exposes CogniAtlas's Hybrid RAG (Okapi BM25 + Bigram Cosine + RRF) and FSRS-4.5 Knowledge Graph
 * as standard MCP tools so external workbenches (e.g. RoundTable Studio) can query live study state.
 */
@RestController
@RequestMapping("/api/mcp")
@Tag(name = "6. MCP 2025-03-26 跨应用工具总线", description = "向 RoundTable Studio / IDE 暴露 Hybrid RAG 检索与 FSRS 认知星图工具")
public class McpController {

    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    private final LearningService learningService;
    private final HybridRetriever hybridRetriever;
    private final RateLimiter rateLimiter;
    private final ObjectMapper objectMapper;

    public McpController(
            LearningService learningService,
            HybridRetriever hybridRetriever,
            RateLimiter rateLimiter,
            ObjectMapper objectMapper) {
        this.learningService = learningService;
        this.hybridRetriever = hybridRetriever;
        this.rateLimiter = rateLimiter;
        this.objectMapper = objectMapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Streamable HTTP MCP JSON-RPC 2.0 入口（initialize / tools/list / tools/call）")
    public ResponseEntity<Map<String, Object>> handleRpc(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {

        // Anti-CSRF Origin guard for local/self-hosted MCP bus
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank() && !isLoopbackOrigin(origin)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "jsonrpc", "2.0",
                    "error", Map.of("code", -32003, "message", "Forbidden cross-origin MCP request: " + origin)
            ));
        }

        String clientKey = "mcp:" + (request.getRemoteAddr() == null ? "local" : request.getRemoteAddr());
        if (!rateLimiter.tryConsume(clientKey)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                    "jsonrpc", "2.0",
                    "error", Map.of("code", -32029, "message", "Rate limit exceeded for MCP endpoint")
            ));
        }

        Object id = body.get("id");
        String method = body.get("method") == null ? "" : String.valueOf(body.get("method"));
        @SuppressWarnings("unchecked")
        Map<String, Object> params = body.get("params") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();

        if ("notifications/initialized".equals(method) || "notifications/cancelled".equals(method)) {
            return ResponseEntity.accepted().build();
        }

        HttpHeaders headers = new HttpHeaders();
        String sessionId = request.getHeader("Mcp-Session-Id");
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = "ca-mcp-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        }
        headers.set("Mcp-Session-Id", sessionId);

        if ("initialize".equals(method)) {
            Map<String, Object> result = Map.of(
                    "protocolVersion", PROTOCOL_VERSION,
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", "cogniatlas-mcp", "version", "2.2.0")
            );
            return ResponseEntity.ok().headers(headers).body(rpcResult(id, result));
        }

        if ("ping".equals(method)) {
            return ResponseEntity.ok().headers(headers).body(rpcResult(id, Map.of("ok", true)));
        }

        if ("tools/list".equals(method)) {
            return ResponseEntity.ok().headers(headers).body(rpcResult(id, Map.of("tools", toolDefinitions())));
        }

        if ("tools/call".equals(method)) {
            String toolName = params.get("name") == null ? "" : String.valueOf(params.get("name"));
            @SuppressWarnings("unchecked")
            Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> a
                    ? (Map<String, Object>) a
                    : Map.of();
            try {
                Map<String, Object> payload = dispatchTool(toolName, args);
                String text = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload);
                Map<String, Object> toolResult = new LinkedHashMap<>();
                toolResult.put("content", List.of(Map.of("type", "text", "text", text)));
                toolResult.put("structuredContent", payload);
                toolResult.put("isError", Boolean.FALSE.equals(payload.get("ok")));
                return ResponseEntity.ok().headers(headers).body(rpcResult(id, toolResult));
            } catch (Exception ex) {
                Map<String, Object> errPayload = Map.of("ok", false, "error", ex.getMessage() == null ? "Tool failed" : ex.getMessage());
                Map<String, Object> toolResult = Map.of(
                        "content", List.of(Map.of("type", "text", "text", errPayload.get("error"))),
                        "structuredContent", errPayload,
                        "isError", true
                );
                return ResponseEntity.ok().headers(headers).body(rpcResult(id, toolResult));
            }
        }

        return ResponseEntity.ok().headers(headers).body(Map.of(
                "jsonrpc", "2.0",
                "id", id == null ? "" : id,
                "error", Map.of("code", -32601, "message", "Method not found: " + method)
        ));
    }

    private List<Map<String, Object>> toolDefinitions() {
        return List.of(
                Map.of(
                        "name", "cogniatlas_list_plans",
                        "description", "列出 CogniAtlas 中所有知识星图（含 slug、主题、节点总数、已掌握数与到期复习数）",
                        "inputSchema", Map.of("type", "object", "properties", Map.of())
                ),
                Map.of(
                        "name", "cogniatlas_hybrid_search",
                        "description", "调用 CogniAtlas Hybrid RAG（Okapi BM25 + 字符 Bigram 余弦 + RRF k=60）检索知识原文依据",
                        "inputSchema", Map.of(
                                "type", "object",
                                "required", List.of("query"),
                                "properties", Map.of(
                                        "query", Map.of("type", "string", "description", "检索关键词或概念问题"),
                                        "planSlug", Map.of("type", "string", "description", "可选：限定检索的知识星图 slug，不填则跨全部星图检索"),
                                        "topK", Map.of("type", "integer", "description", "返回条数（1~10，默认 4）")
                                )
                        )
                ),
                Map.of(
                        "name", "cogniatlas_get_due_nodes",
                        "description", "基于 FSRS-4.5 遗忘曲线查询指定星图的待学习、记忆衰减与已掌握节点状态",
                        "inputSchema", Map.of(
                                "type", "object",
                                "required", List.of("planSlug"),
                                "properties", Map.of(
                                        "planSlug", Map.of("type", "string", "description", "学习星图 slug，例如 java-backend-agent-engineering")
                                )
                        )
                ),
                Map.of(
                        "name", "cogniatlas_get_node_detail",
                        "description", "获取指定星图节点的精讲内容、关键术语、费曼三问与原文引文 ID",
                        "inputSchema", Map.of(
                                "type", "object",
                                "required", List.of("planSlug", "nodeId"),
                                "properties", Map.of(
                                        "planSlug", Map.of("type", "string", "description", "学习星图 slug"),
                                        "nodeId", Map.of("type", "string", "description", "节点 ID，例如 n01")
                                )
                        )
                )
        );
    }

    private Map<String, Object> dispatchTool(String name, Map<String, Object> args) {
        return switch (name) {
            case "cogniatlas_list_plans" -> {
                List<PlanSummary> plans = learningService.listPlans();
                yield Map.of("ok", true, "count", plans.size(), "plans", plans);
            }
            case "cogniatlas_hybrid_search" -> {
                String query = args.get("query") == null ? "" : String.valueOf(args.get("query")).trim();
                if (query.isBlank()) {
                    yield Map.of("ok", false, "error", "query 不能为空");
                }
                String slug = args.get("planSlug") == null ? "" : String.valueOf(args.get("planSlug")).trim();
                int topK = 4;
                if (args.get("topK") instanceof Number n) {
                    topK = Math.max(1, Math.min(10, n.intValue()));
                }

                List<SourceChunk> corpus = new ArrayList<>();
                if (!slug.isBlank()) {
                    PlanDocument doc = learningService.getPlanDocument(slug);
                    corpus.addAll(extractSearchableChunks(doc));
                } else {
                    for (PlanSummary p : learningService.listPlans()) {
                        corpus.addAll(extractSearchableChunks(learningService.getPlanDocument(p.slug())));
                    }
                }

                List<HybridRetriever.ScoredChunk> hits = hybridRetriever.retrieve(query, corpus, topK);
                List<Map<String, Object>> formatted = hits.stream().map(h -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("chunkId", h.chunk().chunkId());
                    row.put("heading", h.chunk().heading());
                    row.put("rrfScore", h.rrfScore());
                    row.put("bm25Score", h.bm25Score());
                    row.put("vectorScore", h.vectorScore());
                    row.put("content", h.chunk().content());
                    return row;
                }).toList();
                yield Map.of("ok", true, "query", query, "totalSearched", corpus.size(), "hits", formatted);
            }
            case "cogniatlas_get_due_nodes" -> {
                String slug = args.get("planSlug") == null ? "" : String.valueOf(args.get("planSlug")).trim();
                if (slug.isBlank()) {
                    yield Map.of("ok", false, "error", "planSlug 不能为空");
                }
                AtlasGraphResponse graph = learningService.getAtlasGraph(slug);
                List<Map<String, Object>> priorityNodes = graph.nodes().stream()
                        .filter(n -> n.decaying() || "available".equals(n.state()))
                        .map(n -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("id", n.id());
                            m.put("title", n.title());
                            m.put("group", n.groupName());
                            m.put("state", n.state());
                            m.put("decaying", n.decaying());
                            m.put("retrievability", n.retrievability());
                            m.put("difficulty", n.difficulty());
                            return m;
                        })
                        .toList();
                yield Map.of(
                        "ok", true,
                        "planSlug", graph.slug(),
                        "topic", graph.topic(),
                        "stats", graph.stats(),
                        "priorityNodes", priorityNodes
                );
            }
            case "cogniatlas_get_node_detail" -> {
                String slug = args.get("planSlug") == null ? "" : String.valueOf(args.get("planSlug")).trim();
                String nodeId = args.get("nodeId") == null ? "" : String.valueOf(args.get("nodeId")).trim();
                PlanDocument doc = learningService.getPlanDocument(slug);
                NodeDef node = doc.nodes().stream()
                        .filter(n -> n.id().equals(nodeId))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("未找到节点：" + nodeId));
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("ok", true);
                detail.put("planSlug", slug);
                detail.put("nodeId", node.id());
                detail.put("title", node.title());
                detail.put("summary", node.summary());
                detail.put("keyTerms", node.keyTerms() == null ? List.of() : node.keyTerms());
                detail.put("lesson", node.lesson());
                detail.put("questions", node.questions() == null ? List.of() : node.questions());
                detail.put("citationIds", node.citationIds() == null ? List.of() : node.citationIds());
                yield detail;
            }
            default -> Map.of("ok", false, "error", "Unknown CogniAtlas MCP tool: " + name);
        };
    }

    /**
     * Combines explicit document sourceChunks with node lesson summaries so curated seed plans
     * are also immediately searchable via HybridRetriever.
     */
    private List<SourceChunk> extractSearchableChunks(PlanDocument doc) {
        List<SourceChunk> chunks = new ArrayList<>();
        if (doc.sourceChunks() != null) {
            chunks.addAll(doc.sourceChunks());
        }
        if (doc.nodes() != null) {
            for (NodeDef n : doc.nodes()) {
                StringBuilder sb = new StringBuilder();
                if (n.summary() != null) sb.append(n.summary()).append("\n");
                if (n.lesson() != null && n.lesson().paragraphs() != null) {
                    for (String para : n.lesson().paragraphs()) {
                        sb.append(para).append("\n");
                    }
                }
                String text = sb.toString().trim();
                if (!text.isEmpty()) {
                    chunks.add(new SourceChunk(
                            doc.slug() + ":" + n.id(),
                            doc.topic() + " / " + n.title(),
                            text,
                            text.length()
                    ));
                }
            }
        }
        return chunks;
    }

    private Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("jsonrpc", "2.0");
        res.put("id", id);
        res.put("result", result);
        return res;
    }

    private boolean isLoopbackOrigin(String origin) {
        try {
            String host = URI.create(origin.trim()).getHost();
            return host != null && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (Exception ex) {
            return false;
        }
    }
}
