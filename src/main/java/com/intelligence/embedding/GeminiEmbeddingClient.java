package com.intelligence.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.Objects;

@Component
@ConditionalOnProperty(name = "app.embedding.provider", havingValue = "gemini")
public class GeminiEmbeddingClient implements EmbeddingClient {
    private static final String API_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;

    public GeminiEmbeddingClient(RestClient.Builder restClientBuilder,
                                 ObjectMapper objectMapper,
                                 @Value("${GEMINI_API_KEY:}") String apiKey,
                                 @Value("${app.embedding.gemini.model:gemini-embedding-2}") String model) {
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("Gemini embedding model must be non-blank");
        }
    }

    @Override
    public String getModelName() {
        return model;
    }

    @Override
    public float[] embed(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            throw new ClientException("Cannot embed empty normalized text");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new ClientException("GEMINI_API_KEY is required when app.embedding.provider=gemini");
        }

        JsonNode response;
        try {
            response = restClient.post()
                    .uri(API_URL, model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(normalizedText))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw new ClientException("Gemini embedding API returned HTTP " + e.getStatusCode().value()
                    + " " + e.getStatusText(), e);
        } catch (RestClientException e) {
            throw new ClientException("Gemini embedding API request failed: "
                    + Objects.toString(e.getMessage(), e.getClass().getSimpleName()), e);
        }

        JsonNode values = response == null ? null : response.path("embedding").path("values");
        if (values == null || !values.isArray() || values.size() != DIMENSIONS) {
            int actualSize = values != null && values.isArray() ? values.size() : -1;
            throw new ClientException("Gemini embedding response must contain exactly " + DIMENSIONS
                    + " float values, got " + actualSize);
        }

        float[] vector = new float[DIMENSIONS];
        for (int i = 0; i < DIMENSIONS; i++) {
            JsonNode element = values.get(i);
            if (element == null || !element.isNumber()) {
                throw new ClientException("Gemini embedding value at index " + i + " is not numeric");
            }
            vector[i] = (float) element.doubleValue();
        }
        return vector;
    }

    private ObjectNode requestBody(String normalizedText) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("model", "models/" + model);
        request.putObject("content")
                .putArray("parts")
                .addObject()
                .put("text", normalizedText);
        request.put("outputDimensionality", DIMENSIONS);
        return request;
    }
}
