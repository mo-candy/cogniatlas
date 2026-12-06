package com.cogniatlas.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public final class KnowledgeModels {

    private KnowledgeModels() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlanDocument(
            String topic,
            String slug,
            @JsonProperty("duration_weeks") int durationWeeks,
            @JsonProperty("target_level") String targetLevel,
            @JsonProperty("created_at") String createdAt,
            String description,
            List<GroupDef> groups,
            List<NodeDef> nodes,
            List<ScheduleDay> schedule,
            List<JournalEntry> journal,
            @JsonProperty("source_chunks") List<SourceChunk> sourceChunks
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GroupDef(
            String id,
            String name,
            String color
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NodeDef(
            String id,
            String group,
            String title,
            List<String> parents,
            int difficulty,
            String summary,
            @JsonProperty("key_terms") List<String> keyTerms,
            LessonContent lesson,
            List<QuestionDef> questions,
            List<MaterialDef> materials,
            @JsonProperty("citation_ids") List<String> citationIds
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LessonContent(
            String goal,
            List<String> paragraphs,
            String practice
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record QuestionDef(
            String kind, // recall | apply | counter
            String prompt,
            @JsonProperty("answer_keywords") List<String> answerKeywords,
            String reference
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MaterialDef(
            String kind, // internal | reading | video | code
            String title,
            String hint,
            String url
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScheduleDay(
            int day,
            String title,
            @JsonProperty("total_minutes") int totalMinutes,
            List<ScheduleActivity> activities
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScheduleActivity(
            String id,
            String type, // read | practice | recall | quiz | review | feynman
            @JsonProperty("node_id") String nodeId,
            int minutes,
            String label
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record JournalEntry(
            int day,
            String focus,
            String why,
            String pitfall
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SourceChunk(
            @JsonProperty("chunk_id") String chunkId,
            String heading,
            String content,
            @JsonProperty("char_count") int charCount
    ) {}

    public record PlanSummary(
            String slug,
            String topic,
            String description,
            String targetLevel,
            int durationWeeks,
            String sourceType,
            boolean isPublic,
            int cloneCount,
            int nodeCount,
            int passedCount,
            int dueCount,
            String updatedAt
    ) {}
}
