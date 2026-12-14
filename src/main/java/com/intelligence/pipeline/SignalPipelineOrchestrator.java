package com.intelligence.pipeline;

import com.intelligence.analysis.AnalysisService;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.events.EventClusteringService;
import com.intelligence.normalization.ClaimNormalizationService;
import com.intelligence.normalization.NormalizationService;
import com.intelligence.repository.LlmAnalysisRunRepository;
import com.intelligence.repository.SignalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class SignalPipelineOrchestrator {
    private static final Logger logger = LoggerFactory.getLogger(SignalPipelineOrchestrator.class);

    private final AnalysisService analysisService;
    private final NormalizationService normalizationService;
    private final ClaimNormalizationService claimNormalizationService;
    private final EventClusteringService eventClusteringService;
    private final WatchlistEvaluatorService watchlistEvaluatorService;
    private final LlmAnalysisRunRepository analysisRunRepository;
    private final SignalRepository signalRepository;

    public SignalPipelineOrchestrator(AnalysisService analysisService,
                                      NormalizationService normalizationService,
                                      ClaimNormalizationService claimNormalizationService,
                                      EventClusteringService eventClusteringService,
                                      WatchlistEvaluatorService watchlistEvaluatorService,
                                      LlmAnalysisRunRepository analysisRunRepository,
                                      SignalRepository signalRepository) {
        this.analysisService = analysisService;
        this.normalizationService = normalizationService;
        this.claimNormalizationService = claimNormalizationService;
        this.eventClusteringService = eventClusteringService;
        this.watchlistEvaluatorService = watchlistEvaluatorService;
        this.analysisRunRepository = analysisRunRepository;
        this.signalRepository = signalRepository;
    }

    public Optional<PipelineResult> processNext(PromptTemplate template) {
        return analysisService.analyzeNext(template).map(this::completeDownstream);
    }

    public PipelineResult processSignal(Long signalId, PromptTemplate template) {
        Signal signal = signalRepository.findById(signalId)
                .orElseThrow(() -> new IllegalArgumentException("Signal does not exist: " + signalId));
        LlmAnalysisRun run = analysisService.analyzeSignal(signal, template);
        return completeDownstream(run);
    }

    public PipelineResult processDownstreamForRun(Long analysisRunId) {
        LlmAnalysisRun run = analysisRunRepository.findById(analysisRunId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run does not exist: " + analysisRunId));
        if (!"SUCCEEDED".equals(run.getStatus())) {
            throw new IllegalArgumentException("Only SUCCEEDED analysis runs can run downstream stages: " + analysisRunId);
        }
        return executeDownstream(run);
    }

    private PipelineResult completeDownstream(LlmAnalysisRun run) {
        if (!"SUCCEEDED".equals(run.getStatus())) {
            logger.info("Skipping downstream stages for non-succeeded run id={} status={} signalId={}",
                    run.getId(), run.getStatus(), run.getSignalId());
            return new PipelineResult(run, null, null);
        }
        return executeDownstream(run);
    }

    private PipelineResult executeDownstream(LlmAnalysisRun run) {
        NormalizationService.NormalizationResult normalization = normalizationService.normalize(run.getId());
        claimNormalizationService.normalizeClaims(run.getId());
        EventClusteringService.ClusteringResult clustering =
                eventClusteringService.clusterSignals(List.of(run.getSignalId()));
        watchlistEvaluatorService.evaluateForSignal(run.getSignalId());
        return new PipelineResult(run, normalization, clustering);
    }

    public record PipelineResult(LlmAnalysisRun analysisRun,
                                 NormalizationService.NormalizationResult normalization,
                                 EventClusteringService.ClusteringResult clustering) {
        public boolean downstreamExecuted() {
            return normalization != null && clustering != null;
        }
    }
}
