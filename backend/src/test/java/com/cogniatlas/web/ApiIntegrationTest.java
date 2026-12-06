package com.cogniatlas.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @Order(1)
    void loadsCuratedSeedsAndExposesAtlasGraph() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/plans"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString());
        assertThat(arr.size()).isGreaterThanOrEqualTo(6);

        mockMvc.perform(get("/api/plans/java-backend-agent-engineering/atlas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes.length()").value(9))
                .andExpect(jsonPath("$.stats.totalNodes").value(9))
                .andExpect(jsonPath("$.stats.availableNodes").value(1));
    }

    @Test
    @Order(2)
    void quizSubmissionUpdatesFsrsAndUnlocksChildren() throws Exception {
        String body = """
                {
                  "planSlug": "java-backend-agent-engineering",
                  "nodeId": "n01",
                  "useAiJudge": false,
                  "answers": [
                    {"kind":"recall","answer":"因为大模型调用属于慢IO，如果不做舱壁隔离会造成线程饥饿，必须使用有界队列防止OOM。"},
                    {"kind":"apply","answer":"CallerRunsPolicy会把背压传导回Servlet主线程导致雪崩，因此高延迟场景应选择AbortPolicy快速失败和降级。"},
                    {"kind":"counter","answer":"虚拟线程虽然轻量，但下游限流、数据库连接池和内存缓冲区仍是有界的，所以背压依然不可或缺。"}
                  ]
                }
                """;

        mockMvc.perform(post("/api/learning/quiz")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.updatedProgress.state").value("passed"))
                .andExpect(jsonPath("$.newlyUnlockedNodeIds.length()").value(2));
    }

    @Test
    @Order(3)
    void multiTurnFeynmanDojoConvergesAndGrades() throws Exception {
        MvcResult startRes = mockMvc.perform(post("/api/learning/feynman/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planSlug\":\"java-backend-agent-engineering\",\"nodeId\":\"n02\",\"persona\":\"interviewer\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();
        String sessionId = objectMapper.readTree(startRes.getResponse().getContentAsString()).get("sessionId").asText();

        String[] answers = {
                "令牌桶通过AtomicReference配合CAS自旋实现无锁原子扣减，避免synchronized锁竞争，Caffeine负责淘汰冷用户。",
                "多节点必须用Redis加Lua脚本把读取、补令牌和扣减合并为原子操作，防止竞态条件导致超发。",
                "固定窗口计数器在时间边界可能放过两倍突击流量导致临界突发打爆上游，因此必须改用令牌桶或滑动窗口。"
        };
        String lastStatus = "ACTIVE";
        for (String ans : answers) {
            MvcResult r = mockMvc.perform(post("/api/learning/feynman/" + sessionId + "/reply")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"message\":\"" + ans + "\"}"))
                    .andExpect(status().isOk())
                    .andReturn();
            lastStatus = objectMapper.readTree(r.getResponse().getContentAsString()).get("status").asText();
        }
        assertThat(lastStatus).isEqualTo("PASSED");
    }

    @Test
    @Order(4)
    void agentAsyncRunRespectsIdempotencyAndConfirmsDraft() throws Exception {
        String reqJson = """
                {
                  "goal": "掌握 Spring Boot 事务与隔离级别",
                  "currentLevel": "beginner",
                  "targetLevel": "intermediate",
                  "daysPerWeek": 4,
                  "minutesPerDay": 30,
                  "durationWeeks": 2,
                  "sourceDocument": "# 事务传播行为\\nREQUIRED 与 REQUIRES_NEW 的边界\\n# 隔离级别\\nMVCC 解决不可重复读与幻读",
                  "sourceTitle": "Spring 事务笔记"
                }
                """;

        MvcResult r1 = mockMvc.perform(post("/api/agent/runs")
                        .header("Idempotency-Key", "idem-test-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isOk())
                .andReturn();
        String runId1 = objectMapper.readTree(r1.getResponse().getContentAsString()).get("runId").asText();

        // Repeat with same Idempotency-Key must return exact same runId
        MvcResult r2 = mockMvc.perform(post("/api/agent/runs")
                        .header("Idempotency-Key", "idem-test-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isOk())
                .andReturn();
        String runId2 = objectMapper.readTree(r2.getResponse().getContentAsString()).get("runId").asText();
        assertThat(runId2).isEqualTo(runId1);

        // Poll briefly until async thread finishes AWAITING_CONFIRM
        String status = "";
        for (int i = 0; i < 30; i++) {
            MvcResult poll = mockMvc.perform(get("/api/agent/runs/" + runId1))
                    .andExpect(status().isOk())
                    .andReturn();
            status = objectMapper.readTree(poll.getResponse().getContentAsString()).get("status").asText();
            if ("AWAITING_CONFIRM".equals(status)) break;
            Thread.sleep(100);
        }
        assertThat(status).isEqualTo("AWAITING_CONFIRM");

        // Confirm draft saves new plan
        mockMvc.perform(post("/api/agent/runs/" + runId1 + "/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publishToSquare\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").isNotEmpty());
    }

    @Test
    void runsEvalBenchmarkAndExportsObsidianAndAnki() throws Exception {
        mockMvc.perform(post("/api/eval/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"liveLlm\":false,\"maxCases\":15}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseCount").value(15))
                .andExpect(jsonPath("$.finalSuccessRate").value(100.0))
                .andExpect(jsonPath("$.acyclicRate").value(100.0))
                .andExpect(jsonPath("$.citationHitRate").value(100.0));

        mockMvc.perform(get("/api/plans/java-backend-agent-engineering/export/obsidian"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Obsidian 双链")));

        mockMvc.perform(get("/api/plans/java-backend-agent-engineering/export/anki"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("#separator:tab")));
    }
}
