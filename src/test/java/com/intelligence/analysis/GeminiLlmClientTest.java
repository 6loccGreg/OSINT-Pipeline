package com.intelligence.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiLlmClientTest {
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent";

    private MockRestServiceServer server;
    private GeminiLlmClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GeminiLlmClient(builder, new ObjectMapper(), "test-api-key",
                "gemini-3.5-flash-lite", new BigDecimal("0.30"), new BigDecimal("2.50"));
    }

    @Test
    void sendsJsonOnlyRequestAndRecordsUsageCostAndLatency() throws Exception {
        String prompt = "Analyze this untrusted post";
        String expectedRequest = """
                {
                  "contents": [{
                    "role": "user",
                    "parts": [{"text": "Analyze this untrusted post"}]
                  }],
                  "generationConfig": {"responseMimeType": "application/json"}
                }
                """;
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-api-key"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json(expectedRequest, true))
                .andRespond(withSuccess("""
                        {
                          "candidates": [{
                            "content": {"parts": [{"text": "{\\"schema_version\\":\\"1.0\\"}"}]}
                          }],
                          "usageMetadata": {
                            "promptTokenCount": 1000,
                            "candidatesTokenCount": 200,
                            "totalTokenCount": 1200
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmClient.ClientResponse response = client.analyze(prompt);

        assertThat(response.rawOutput()).isEqualTo("{\"schema_version\":\"1.0\"}");
        assertThat(response.inputTokens()).isEqualTo(1000);
        assertThat(response.outputTokens()).isEqualTo(200);
        assertThat(response.costUsd()).isEqualByComparingTo("0.000800");
        assertThat(response.latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(client.getModelName()).isEqualTo("gemini-3.5-flash-lite");
        server.verify();
    }

    @Test
    void recordsLatencyAndSurfacesHttpErrors() {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {
                                  "error": {"message": "quota exceeded"},
                                  "usageMetadata": {
                                    "promptTokenCount": 500,
                                    "candidatesTokenCount": 100
                                  }
                                }
                                """));

        assertThatThrownBy(() -> client.analyze("prompt"))
                .isInstanceOf(LlmClient.ClientException.class)
                .satisfies(error -> {
                    LlmClient.ClientException clientException = (LlmClient.ClientException) error;
                    assertThat(clientException.getMessage())
                            .contains("HTTP 429")
                            .contains("quota exceeded");
                    assertThat(clientException.inputTokens()).isEqualTo(500);
                    assertThat(clientException.outputTokens()).isEqualTo(100);
                    assertThat(clientException.costUsd()).isEqualByComparingTo("0.000400");
                    assertThat(clientException.latencyMs()).isNotNull();
                });
        server.verify();
    }

    @Test
    void rejectsMissingApiKeyBeforeMakingRequest() {
        GeminiLlmClient missingKeyClient = new GeminiLlmClient(
                RestClient.builder(), new ObjectMapper(), "", "gemini-3.5-flash-lite",
                new BigDecimal("0.30"), new BigDecimal("2.50"));

        assertThatThrownBy(() -> missingKeyClient.analyze("prompt"))
                .isInstanceOf(LlmClient.ClientException.class)
                .hasMessageContaining("GEMINI_API_KEY is required");
    }
}
