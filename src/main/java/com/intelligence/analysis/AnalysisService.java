package com.intelligence.analysis;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.repository.LlmAnalysisRunRepository;
import com.intelligence.repository.PromptTemplateRepository;
import com.intelligence.repository.SignalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AnalysisService {
    private static final Logger logger = LoggerFactory.getLogger(AnalysisService.class);
    private static final List<Long> NO_EXCLUDED_IDS = List.of(-1L);

    private final PromptTemplateRepository promptTemplateRepository;
    private final LlmAnalysisRunRepository llmAnalysisRunRepository;
    private final SignalRepository signalRepository;
    private final LlmClient llmClient;
    private final LlmOutputValidator llmOutputValidator;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final Set<Long> inFlightSignalIds = ConcurrentHashMap.newKeySet();

    @Value("${analysis.max-attempts:3}")
    private int maxAttempts = 3;

    public AnalysisService(PromptTemplateRepository promptTemplateRepository,
                           LlmAnalysisRunRepository llmAnalysisRunRepository,
                           SignalRepository signalRepository,
                           LlmClient llmClient,
                           LlmOutputValidator llmOutputValidator,
                           ObjectMapper objectMapper,
                           PlatformTransactionManager transactionManager) {
        this.promptTemplateRepository = promptTemplateRepository;
        this.llmAnalysisRunRepository = llmAnalysisRunRepository;
        this.signalRepository = signalRepository;
        this.llmClient = llmClient;
        this.llmOutputValidator = llmOutputValidator;
        this.objectMapper = objectMapper;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    public LlmAnalysisRun analyzeSignal(Signal signal, PromptTemplate template) {
        ClaimedSignal claimed = txTemplate.execute(status -> {
            validateTemplate(template);
            Signal lockedSignal = signalRepository.findByIdForUpdate(signal.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Signal does not exist: " + signal.getId()));
            if (lockedSignal.getDeletedAt() != null) {
                throw new IllegalArgumentException("Deleted signals cannot be analyzed");
            }
            inFlightSignalIds.add(lockedSignal.getId());
            return new ClaimedSignal(lockedSignal.getId(), renderPrompt(template.getBody(), lockedSignal));
        });
        return executeAndPersist(claimed, template);
    }

    public Optional<LlmAnalysisRun> analyzeNext(PromptTemplate template) {
        ClaimedSignal claimed = txTemplate.execute(status -> {
            validateTemplate(template);
            if (maxAttempts < 1) {
                throw new IllegalStateException("analysis.max-attempts must be at least 1");
            }
            List<Long> excluded = inFlightSignalIds.isEmpty()
                    ? NO_EXCLUDED_IDS
                    : new ArrayList<>(inFlightSignalIds);
            Optional<Signal> next = signalRepository.claimNextForAnalysisExcluding(maxAttempts, excluded);
            if (next.isEmpty()) {
                return null;
            }
            Signal sig = next.get();
            inFlightSignalIds.add(sig.getId());
            return new ClaimedSignal(sig.getId(), renderPrompt(template.getBody(), sig));
        });
        if (claimed == null) {
            return Optional.empty();
        }
        return Optional.of(executeAndPersist(claimed, template));
    }

    private LlmAnalysisRun executeAndPersist(ClaimedSignal claimed, PromptTemplate template) {
        try {
            // Execute synchronous LLM HTTP call outside any database transaction / row lock
            LlmCallOutcome outcome = invokeLlm(claimed.prompt());
            return txTemplate.execute(status -> persistOutcome(claimed, template, outcome));
        } finally {
            inFlightSignalIds.remove(claimed.signalId());
        }
    }

    private LlmCallOutcome invokeLlm(String prompt) {
        try {
            LlmClient.ClientResponse response = llmClient.analyze(prompt);
            return new LlmCallOutcome(response, null, null);
        } catch (LlmClient.ClientException e) {
            return new LlmCallOutcome(null, e, errorMessage(e));
        } catch (Exception e) {
            return new LlmCallOutcome(null, null, errorMessage(e));
        }
    }

    private LlmAnalysisRun persistOutcome(ClaimedSignal claimed, PromptTemplate template, LlmCallOutcome outcome) {
        Signal signal = signalRepository.findByIdForUpdate(claimed.signalId())
                .orElseThrow(() -> new IllegalStateException("Signal disappeared during analysis: " + claimed.signalId()));

        LlmAnalysisRun run = new LlmAnalysisRun();
        run.setSignalId(signal.getId());
        run.setPromptTemplateId(template.getId());
        run.setPromptHash(sha256(claimed.prompt()));
        run.setModel(llmClient.getModelName());
        run.setModelVersion(llmClient.getModelVersion());
        run.setSchemaVersion(template.getOutputSchemaVersion());

        if (outcome.response() == null) {
            if (outcome.clientException() != null) {
                LlmClient.ClientException e = outcome.clientException();
                setUsage(run, e.inputTokens(), e.outputTokens(), e.costUsd(), e.latencyMs());
            }
            return persistFailure(signal, run, outcome.errorMessage());
        }

        LlmClient.ClientResponse response = outcome.response();
        setUsage(run, response.inputTokens(), response.outputTokens(),
                response.costUsd(), response.latencyMs());
        try {
            llmOutputValidator.validate(response.rawOutput());
        } catch (LlmOutputValidator.ValidationException e) {
            logEmbeddedInstructionsIfPresent(signal.getId(), response.rawOutput());
            return persistInvalidOutput(signal, run, response.rawOutput(), e.getMessage());
        }

        JsonNode output = readValidatedOutput(response.rawOutput());
        applyOutputFields(run, output);
        run.setStatus("SUCCEEDED");

        JsonNode flags = output.path("flags");
        if (flags.path("contains_instructions_to_ai").asBoolean()) {
            logger.warn("LLM output identified instructions embedded in untrusted post data; signalId={}",
                    signal.getId());
            if (!flags.path("needs_human_review").asBoolean()) {
                ((ObjectNode) flags).put("needs_human_review", true);
                run.setOutput(writeOutput(output));
            } else {
                run.setOutput(response.rawOutput());
            }
        } else {
            run.setOutput(response.rawOutput());
        }

        promote(signal, run);
        return run;
    }

    private void logEmbeddedInstructionsIfPresent(Long signalId, String rawOutput) {
        try {
            JsonNode output = objectMapper.readTree(rawOutput);
            if (output != null && output.path("flags").path("contains_instructions_to_ai").asBoolean()) {
                logger.warn("LLM output identified instructions embedded in untrusted post data; signalId={}",
                        signalId);
            }
        } catch (JsonProcessingException e) {
            logger.debug("Unable to inspect invalid LLM output for embedded instructions; signalId={}",
                    signalId);
        }
    }

    private void validateTemplate(PromptTemplate template) {
        if (template == null || template.getId() == null
                || !promptTemplateRepository.existsById(template.getId())) {
            throw new IllegalArgumentException("A persisted prompt template is required");
        }
    }

    private String renderPrompt(String templateBody, Signal signal) {
        String postBlock = "<post>\n" + Objects.toString(signal.getRawText(), "") + "\n</post>";
        String renderedBody;
        if (templateBody.contains("{{post}}")) {
            renderedBody = templateBody.replace("{{post}}", postBlock);
        } else if (templateBody.contains("{text}")) {
            renderedBody = templateBody.replace("{text}", postBlock);
        } else {
            renderedBody = templateBody + "\n" + postBlock;
        }

        String language = Objects.toString(signal.getLanguage(), "unknown");
        Instant messageDate = signal.getMessageDate();
        return "Post language: " + language + "\n"
                + "Post date: " + Objects.toString(messageDate, "unknown") + "\n\n"
                + renderedBody;
    }

    private String sha256(String prompt) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(prompt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private JsonNode readValidatedOutput(String rawOutput) {
        try {
            return objectMapper.readTree(rawOutput);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Validated output could not be parsed", e);
        }
    }

    private void applyOutputFields(LlmAnalysisRun run, JsonNode output) {
        run.setHeadline(output.path("headline").textValue());
        run.setSummary(output.path("summary").textValue());
        JsonNode keywords = output.path("keywords");
        String[] keywordValues = new String[keywords.size()];
        for (int i = 0; i < keywords.size(); i++) {
            keywordValues[i] = keywords.get(i).textValue();
        }
        run.setKeywords(keywordValues);
        run.setCategory(output.path("category").textValue());
        JsonNode scores = output.path("scores");
        run.setUrgencyScore((short) scores.path("urgency").intValue());
        run.setSentimentScore((short) scores.path("sentiment").intValue());
        run.setThreatLevelScore((short) scores.path("threat_level").intValue());
        run.setConfidenceScore((short) scores.path("confidence").intValue());
    }

    private String writeOutput(JsonNode output) {
        try {
            return objectMapper.writeValueAsString(output);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialize validated output", e);
        }
    }

    private LlmAnalysisRun persistInvalidOutput(Signal signal, LlmAnalysisRun run,
                                                String rawOutput, String error) {
        ObjectNode invalidOutput = objectMapper.createObjectNode();
        invalidOutput.put("raw", rawOutput);
        run.setOutput(writeOutput(invalidOutput));
        run.setStatus("INVALID_OUTPUT");
        run.setError(error);
        LlmAnalysisRun savedRun = llmAnalysisRunRepository.saveAndFlush(run);
        markAnalysisFailed(signal);
        return savedRun;
    }

    private LlmAnalysisRun persistFailure(Signal signal, LlmAnalysisRun run, String error) {
        run.setOutput("{}");
        run.setStatus("FAILED");
        run.setError(error);
        LlmAnalysisRun savedRun = llmAnalysisRunRepository.saveAndFlush(run);
        markAnalysisFailed(signal);
        return savedRun;
    }

    private void markAnalysisFailed(Signal signal) {
        signal.setStatus("ANALYSIS_FAILED");
        signalRepository.saveAndFlush(signal);
    }

    private void promote(Signal signal, LlmAnalysisRun run) {
        llmAnalysisRunRepository.clearCurrentForSignal(signal.getId());
        llmAnalysisRunRepository.flush();

        run.setIsCurrent(true);
        LlmAnalysisRun savedRun = llmAnalysisRunRepository.saveAndFlush(run);
        signal.setCurrentRunId(savedRun.getId());
        signal.setStatus("ANALYZED");
        signalRepository.saveAndFlush(signal);
    }

    private void setUsage(LlmAnalysisRun run, Integer inputTokens, Integer outputTokens,
                          java.math.BigDecimal costUsd, Integer latencyMs) {
        run.setInputTokens(inputTokens);
        run.setOutputTokens(outputTokens);
        run.setCostUsd(costUsd);
        run.setLatencyMs(latencyMs);
    }

    private String errorMessage(Exception exception) {
        return Objects.toString(exception.getMessage(), exception.getClass().getName());
    }

    private record ClaimedSignal(Long signalId, String prompt) {
    }

    private record LlmCallOutcome(LlmClient.ClientResponse response,
                                  LlmClient.ClientException clientException,
                                  String errorMessage) {
    }
}
