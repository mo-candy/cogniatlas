package com.cogniatlas.web;

import com.cogniatlas.llm.LlmGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LlmGateway llmGateway;

    @Test
    void supportsStreamableHttpMcpHandshakeToolsListAndHybridSearch() throws Exception {
        // 1. initialize handshake + session header
        MvcResult initRes = mockMvc.perform(post("/api/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(header().exists("Mcp-Session-Id"))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
                .andExpect(jsonPath("$.result.serverInfo.name").value("cogniatlas-mcp"))
                .andReturn();

        String sessionId = initRes.getResponse().getHeader("Mcp-Session-Id");
        assertThat(sessionId).startsWith("ca-mcp-");

        // 2. notifications/initialized -> 202 Accepted
        mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
                .andExpect(status().isAccepted());

        // 3. tools/list -> 4 CogniAtlas tools exposed
        mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools.length()").value(4));

        // 4. cogniatlas_list_plans
        mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"cogniatlas_list_plans\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.structuredContent.ok").value(true));

        // 5. cogniatlas_hybrid_search over BM25 + Bigram + RRF
        MvcResult searchRes = mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 4,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "cogniatlas_hybrid_search",
                                    "arguments": {
                                      "query": "Redis Lua 令牌桶 限流",
                                      "planSlug": "java-backend-agent-engineering",
                                      "topK": 3
                                    }
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.structuredContent.hits.length()").value(3))
                .andReturn();

        JsonNode hits = objectMapper.readTree(searchRes.getResponse().getContentAsString())
                .path("result").path("structuredContent").path("hits");
        assertThat(hits.get(0).path("rrfScore").asDouble()).isGreaterThan(0.0);

        // 6. cogniatlas_get_due_nodes & cogniatlas_get_node_detail
        mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"cogniatlas_get_due_nodes\",\"arguments\":{\"planSlug\":\"java-backend-agent-engineering\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.priorityNodes.length()").isNotEmpty());

        mockMvc.perform(post("/api/mcp")
                        .header("Mcp-Session-Id", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"cogniatlas_get_node_detail\",\"arguments\":{\"planSlug\":\"java-backend-agent-engineering\",\"nodeId\":\"n01\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.nodeId").value("n01"));
    }

    @Test
    void blocksForeignOriginCrossSiteMcpRequests() throws Exception {
        mockMvc.perform(post("/api/mcp")
                        .header("Origin", "https://evil.example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void treatsLocalLoopbackLlamaCppAsConfiguredWithoutApiKey() {
        assertThat(LlmGateway.isLoopbackBaseUrl("http://127.0.0.1:8080/v1")).isTrue();
        assertThat(LlmGateway.isLoopbackBaseUrl("http://localhost:11434/v1")).isTrue();
        assertThat(LlmGateway.isLoopbackBaseUrl("https://api.deepseek.com/v1")).isFalse();

        llmGateway.saveSettings("http://127.0.0.1:8080/v1", "qwen3.6-35b-uncensored", "");
        LlmGateway.RuntimeLlmSettings cfg = llmGateway.resolveSettings();
        assertThat(cfg.configured()).isTrue();
        assertThat(cfg.model()).isEqualTo("qwen3.6-35b-uncensored");
    }
}
