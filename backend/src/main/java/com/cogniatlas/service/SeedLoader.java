package com.cogniatlas.service;

import com.cogniatlas.domain.KnowledgeModels.*;
import com.cogniatlas.engine.PlanValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Idempotently imports curated built-in curriculum seeds before Tomcat starts accepting traffic
 * so new users and interviewers always observe all 6 curated atlases immediately on startup.
 */
@Component
public class SeedLoader {

    private static final Logger log = LoggerFactory.getLogger(SeedLoader.class);

    private final PlanRepository planRepository;
    private final LearningService learningService;
    private final PlanValidator planValidator;
    private final ObjectMapper objectMapper;

    public SeedLoader(
            PlanRepository planRepository,
            LearningService learningService,
            PlanValidator planValidator,
            ObjectMapper objectMapper) {
        this.planRepository = planRepository;
        this.learningService = learningService;
        this.planValidator = planValidator;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void loadSeeds() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath:seeds/*.json");
            int loaded = 0;
            for (Resource res : resources) {
                PlanDocument raw = objectMapper.readValue(res.getInputStream(), PlanDocument.class);
                if (raw.slug() == null || planRepository.existsPlan(raw.slug())) {
                    continue;
                }
                List<ScheduleDay> schedule = (raw.schedule() != null && !raw.schedule().isEmpty())
                        ? raw.schedule()
                        : planValidator.buildDeterministicSchedule(raw.nodes(), Math.max(6, raw.durationWeeks() * 4), 35);
                List<JournalEntry> journal = (raw.journal() != null && !raw.journal().isEmpty())
                        ? raw.journal()
                        : planValidator.buildDeterministicJournal(schedule, raw.nodes());

                PlanDocument enriched = new PlanDocument(
                        raw.topic(), raw.slug(), raw.durationWeeks(), raw.targetLevel(),
                        raw.createdAt(), raw.description(), raw.groups(), raw.nodes(),
                        schedule, journal, raw.sourceChunks() == null ? List.of() : raw.sourceChunks()
                );
                planRepository.savePlan(enriched, "seed", true);
                learningService.initializeProgressForPlan(enriched);
                loaded++;
            }
            log.info("CogniAtlas SeedLoader ready ({} new curated atlases initialized).", loaded);
        } catch (Exception e) {
            log.error("Failed to load built-in seeds", e);
        }
    }
}
