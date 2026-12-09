package com.intelligence.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "gemini")
public class GeminiLlmClient implements LlmClient {
    private static final Logger logger = LoggerFactory.getLogger(GeminiLlmClient.class);
    private static final String API_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent";
    private static final BigDecimal TOKENS_PER_MILLION = new BigDecimal("1000000");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final BigDecimal promptCostPerMillion;
    private final BigDecimal completionCostPerMillion;

    public GeminiLlmClient(RestClient.Builder restClientBuilder,
                           ObjectMapper objectMapper,
                           @Value("${GEMINI_API_KEY:}") String apiKey,
                           @Value("${app.llm.gemini.model:gemini-3.5-flash-lite}") String model,
                           @Value("${app.llm.gemini.prompt-cost-per-1m:0.30}") BigDecimal promptCostPerMillion,
                           @Value("${app.llm.gemini.completion-cost-per-1m:2.50}") BigDecimal completionCostPerMillion) {
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
        this.promptCostPerMillion = promptCostPerMillion;
        this.completionCostPerMillion = completionCostPerMillion;
        if (model.isBlank() || promptCostPerMillion.signum() < 0
                || completionCostPerMillion.signum() < 0) {
            throw new IllegalArgumentException("Gemini model and pricing must be valid and non-negative");
        }
    }

    @Override
    public String getModelName() {
        return model;
    }

    @Override
    public String getModelVersion() {
        return "v1beta";
    }

    @Override
    public ClientResponse analyze(String prompt) throws ClientException {
        long startNanos = System.nanoTime();
        if (apiKey == null || apiKey.isBlank()) {
            throw new ClientException("GEMINI_API_KEY is required when app.llm.provider=gemini",
                    null, null, null, elapsedMillis(startNanos));
        }

        JsonNode response;
        try {
            response = restClient.post()
                    .uri(API_URL, model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(prompt))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            JsonNode errorResponse = readErrorResponse(e);
            Integer inputTokens = tokenCount(errorResponse, "promptTokenCount");
            Integer outputTokens = tokenCount(errorResponse, "candidatesTokenCount");
            String providerMessage = errorResponse == null
                    ? null : errorResponse.path("error").path("message").asText(null);
            String errorDetail = providerMessage == null || providerMessage.isBlank()
                    ? "" : ": " + providerMessage;
            throw new ClientException("Gemini API returned HTTP " + e.getStatusCode().value()
                    + " " + e.getStatusText() + errorDetail, inputTokens, outputTokens,
                    calculateCost(inputTokens, outputTokens), elapsedMillis(startNanos), e);
        } catch (RestClientException e) {
            throw new ClientException("Gemini API request failed: "
                    + Objects.toString(e.getMessage(), e.getClass().getSimpleName()),
                    null, null, null, elapsedMillis(startNanos), e);
        }

        Integer inputTokens = tokenCount(response, "promptTokenCount");
        Integer outputTokens = tokenCount(response, "candidatesTokenCount");
        BigDecimal cost = calculateCost(inputTokens, outputTokens);
        int latencyMs = elapsedMillis(startNanos);
        String rawOutput = responseText(response);
        if (rawOutput == null) {
            throw new ClientException("Gemini response did not contain generated text",
                    inputTokens, outputTokens, cost, latencyMs);
        }

        return new ClientResponse(rawOutput, inputTokens, outputTokens, cost, latencyMs);
    }

    private ObjectNode requestBody(String prompt) {
        ObjectNode request = objectMapper.createObjectNode();
        request.putArray("contents")
                .addObject()
                .put("role", "user")
                .putArray("parts")
                .addObject()
                .put("text", prompt);
        request.putObject("generationConfig").put("responseMimeType", "application/json");
        return request;
    }

    private Integer tokenCount(JsonNode response, String field) {
        JsonNode count = response == null ? null : response.path("usageMetadata").path(field);
        return count != null && count.canConvertToInt() && count.asInt() >= 0
                ? count.asInt() : null;
    }

    private JsonNode readErrorResponse(RestClientResponseException exception) {
        try {
            return objectMapper.readTree(exception.getResponseBodyAsString());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            logger.debug("Gemini error response had no parseable usage metadata; status={}",
                    exception.getStatusCode().value());
            return null;
        }
    }

    private BigDecimal calculateCost(Integer inputTokens, Integer outputTokens) {
        if (inputTokens == null || outputTokens == null) {
            return null;
        }
        BigDecimal promptCost = promptCostPerMillion.multiply(BigDecimal.valueOf(inputTokens));
        BigDecimal completionCost = completionCostPerMillion.multiply(BigDecimal.valueOf(outputTokens));
        return promptCost.add(completionCost)
                .divide(TOKENS_PER_MILLION, 6, RoundingMode.HALF_UP);
    }

    private String responseText(JsonNode response) {
        if (response == null) {
            return null;
        }
        JsonNode parts = response.path("candidates").path(0).path("content").path("parts");
        if (!parts.isArray()) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : parts) {
            JsonNode partText = part.get("text");
            if (partText != null && partText.isTextual()) {
                text.append(partText.textValue());
            }
        }
        return text.isEmpty() ? null : text.toString();
    }

    private int elapsedMillis(long startNanos) {
        return (int) Math.min(Integer.MAX_VALUE,
                Math.max(0, (System.nanoTime() - startNanos) / 1_000_000));
    }
}
