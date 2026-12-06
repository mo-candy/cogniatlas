package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.SourceChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HybridRetrieverTest {

    private final HybridRetriever retriever = new HybridRetriever();

    private final List<SourceChunk> chunks = List.of(
            new SourceChunk("C01", "Java 内存模型 JMM",
                    "JMM 定义了线程工作内存与主内存的交互规范，happens-before 规则决定可见性边界。", 48),
            new SourceChunk("C02", "Redis 分布式限流",
                    "多实例部署下必须使用 Redis Lua 脚本把读取、补充令牌和扣减合并为原子操作，避免竞态超发。", 52),
            new SourceChunk("C03", "SSE 流式推送与代理缓冲",
                    "Nginx 默认开启 proxy_buffering 会导致 SSE 卡顿攒包，必须显式设置 X-Accel-Buffering: no。", 58)
    );

    @Test
    void ranksExactSemanticAndLexicalMatchFirstViaRrf() {
        List<HybridRetriever.ScoredChunk> hits = retriever.retrieve("多实例 Redis Lua 原子令牌桶防超发", chunks, 2);
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).chunk().chunkId()).isEqualTo("C02");
        assertThat(hits.get(0).rrfScore()).isGreaterThan(hits.get(1).rrfScore());
    }

    @Test
    void supportsDirectChunkIdLookupShortcut() {
        List<HybridRetriever.ScoredChunk> hits = retriever.retrieve("c03", chunks, 2);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunk().chunkId()).isEqualTo("C03");
        assertThat(hits.get(0).chunk().heading()).contains("SSE");
    }
}
