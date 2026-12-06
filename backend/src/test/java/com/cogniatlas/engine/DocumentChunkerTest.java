package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.SourceChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentChunkerTest {

    private final DocumentChunker chunker = new DocumentChunker();

    @Test
    void splitsMarkdownByHeadingsWithSequentialChunkIds() {
        String md = """
                # 线程池隔离
                通过独立 ThreadPoolTaskExecutor 防止慢 IO 阻塞主线程池。
                ## 拒绝策略
                优先考虑快速失败或转入持久化队列。
                # 令牌桶限流
                使用 CAS 或 Redis Lua 原子脚本扣减令牌。
                """;
        List<SourceChunk> chunks = chunker.chunk(md, "Java 并发");
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).chunkId()).isEqualTo("C01");
        assertThat(chunks.get(1).chunkId()).isEqualTo("C02");
        assertThat(chunks.get(2).heading()).isEqualTo("令牌桶限流");
    }

    @Test
    void blocksSsrfInternalUrlsAndAllowsPublicHttps() {
        List<String> input = List.of(
                "https://docs.spring.io/spring-boot/",
                "http://127.0.0.1:8080/admin",
                "http://localhost:6379/",
                "http://169.254.169.254/latest/meta-data/",
                "http://10.0.0.5/internal",
                "http://192.168.1.1/",
                "https://user:pass@example.com/secret",
                "file:///etc/passwd"
        );
        List<String> safe = chunker.sanitizeExternalUrls(input);
        assertThat(safe).containsExactly("https://docs.spring.io/spring-boot/");
    }
}
