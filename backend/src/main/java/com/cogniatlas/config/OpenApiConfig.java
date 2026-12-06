package com.cogniatlas.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI cogniAtlasOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("CogniAtlas v2.1 · Meta-Learning AI Agent API")
                        .version("2.1.0")
                        .description("Spring Boot 3.5 + Function Calling Feynman Agent + Hybrid RAG (BM25+RRF) + Redis/Caffeine Token Bucket + DAG/FSRS Engine"));
    }
}
