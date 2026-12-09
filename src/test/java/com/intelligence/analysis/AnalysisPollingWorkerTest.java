package com.intelligence.analysis;

import com.intelligence.domain.PromptTemplate;
import com.intelligence.repository.PromptTemplateRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisPollingWorkerTest {
    @Test
    void pollsAnalysisServiceWithConfiguredTemplate() {
        AnalysisService analysisService = mock(AnalysisService.class);
        PromptTemplateRepository templateRepository = mock(PromptTemplateRepository.class);
        PromptTemplate template = new PromptTemplate();
        when(templateRepository.findByNameAndVersion("standard-analysis", 1))
                .thenReturn(Optional.of(template));
        AnalysisPollingWorker worker = new AnalysisPollingWorker(
                analysisService, templateRepository, 4_000, "standard-analysis", 1);

        worker.poll();

        verify(analysisService).analyzeNext(template);
    }

    @Test
    void rejectsPollingIntervalsThatCouldExceedFifteenRequestsPerMinute() {
        AnalysisPollingWorker worker = new AnalysisPollingWorker(
                mock(AnalysisService.class), mock(PromptTemplateRepository.class),
                3_999, "standard-analysis", 1);

        assertThatThrownBy(worker::validatePacing)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 4000");
    }
}
