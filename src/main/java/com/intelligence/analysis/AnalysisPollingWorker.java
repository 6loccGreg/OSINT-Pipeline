package com.intelligence.analysis;

import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.repository.PromptTemplateRepository;
import jakarta.annotation.PostConstruct;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.llm.worker.enabled", havingValue = "true")
public class AnalysisPollingWorker {
    private static final Logger logger = LoggerFactory.getLogger(AnalysisPollingWorker.class);
    private static final long MINIMUM_POLL_INTERVAL_MS = 4_000;

    private final AnalysisService analysisService;
    private final PromptTemplateRepository promptTemplateRepository;
    private final long pollIntervalMs;
    private final String promptTemplateName;
    private final int promptTemplateVersion;

    public AnalysisPollingWorker(AnalysisService analysisService,
                                 PromptTemplateRepository promptTemplateRepository,
                                 @Value("${app.llm.worker.poll-interval-ms:4000}") long pollIntervalMs,
                                 @Value("${app.llm.worker.prompt-template-name:standard-analysis}")
                                 String promptTemplateName,
                                 @Value("${app.llm.worker.prompt-template-version:1}")
                                 int promptTemplateVersion) {
        this.analysisService = analysisService;
        this.promptTemplateRepository = promptTemplateRepository;
        this.pollIntervalMs = pollIntervalMs;
        this.promptTemplateName = promptTemplateName;
        this.promptTemplateVersion = promptTemplateVersion;
    }

    @PostConstruct
    void validatePacing() {
        if (pollIntervalMs < MINIMUM_POLL_INTERVAL_MS) {
            throw new IllegalStateException(
                    "app.llm.worker.poll-interval-ms must be at least 4000 to respect 15 RPM");
        }
    }

    @Scheduled(fixedDelayString = "${app.llm.worker.poll-interval-ms:4000}")
    public void poll() {
        PromptTemplate template = promptTemplateRepository
                .findByNameAndVersion(promptTemplateName, promptTemplateVersion)
                .orElseThrow(() -> new IllegalStateException("Prompt template not found: "
                        + promptTemplateName + " v" + promptTemplateVersion));
        Optional<LlmAnalysisRun> run = analysisService.analyzeNext(template);
        run.ifPresentOrElse(
                result -> logger.info("Analysis worker stored run id={} status={} signalId={}",
                        result.getId(), result.getStatus(), result.getSignalId()),
                () -> logger.debug("Analysis worker found no eligible signals"));
    }
}
