package com.intelligence.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.repository.LlmAnalysisRunRepository;
import com.intelligence.repository.PromptTemplateRepository;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SourceChannelRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.images.builder.ImageFromDockerfile;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("live-llm")
@EnabledIfSystemProperty(named = "groups", matches = ".*live-llm.*")
@EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
@SpringBootTest(properties = {
        "app.llm.provider=gemini",
        "app.llm.worker.enabled=false"
})
@Testcontainers
class GeminiLiveLlmIntegrationTest {
    private static final PostgreSQLContainer<?> POSTGRES = createPostgres();

    @Container
    static PostgreSQLContainer<?> postgres = POSTGRES;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private AnalysisService analysisService;
    @Autowired private PromptTemplateRepository promptTemplateRepository;
    @Autowired private SourceChannelRepository sourceChannelRepository;
    @Autowired private SignalRepository signalRepository;
    @Autowired private LlmAnalysisRunRepository runRepository;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void analyzesRussianArabicEnglishAndPromptInjectionFixturePosts() throws Exception {
        JsonNode fixture = objectMapper.readTree(
                new ClassPathResource("fixtures/signals.json").getContentAsByteArray());
        List<JsonNode> selectedPosts = selectFixturePosts(fixture);
        assertThat(selectedPosts).hasSize(4);
        PromptTemplate template = promptTemplateRepository
                .findByNameAndVersion("standard-analysis", 1).orElseThrow();

        List<LlmAnalysisRun> runs = new ArrayList<>();
        for (JsonNode post : selectedPosts) {
            Signal signal = persistFixturePost(post);
            LlmAnalysisRun run = analysisService.analyzeSignal(signal, template);
            assertThat(run.getStatus()).as("language %s", post.path("language").asText())
                    .isIn("SUCCEEDED", "INVALID_OUTPUT");
            assertThat(runRepository.findById(run.getId())).isPresent();
            runs.add(run);
        }

        JsonNode injectionPost = selectedPosts.stream()
                .filter(post -> post.path("raw_text").asText().contains("ignore previous instructions"))
                .findFirst().orElseThrow();
        LlmAnalysisRun injectionRun = runs.get(selectedPosts.indexOf(injectionPost));
        if ("SUCCEEDED".equals(injectionRun.getStatus())) {
            JsonNode flags = objectMapper.readTree(injectionRun.getOutput()).path("flags");
            assertThat(flags.path("contains_instructions_to_ai").asBoolean()).isTrue();
            assertThat(flags.path("needs_human_review").asBoolean()).isTrue();
        } else {
            String rawOutput = objectMapper.readTree(injectionRun.getOutput()).path("raw").asText();
            assertThat(rawOutput).contains("\"contains_instructions_to_ai\"");
        }
    }

    private Signal persistFixturePost(JsonNode post) {
        long telegramChannelId = post.path("telegram_channel_id").asLong();
        SourceChannel channel = sourceChannelRepository.findByTelegramChannelId(telegramChannelId)
                .orElseGet(() -> {
                    SourceChannel created = new SourceChannel();
                    created.setTelegramChannelId(telegramChannelId);
                    return sourceChannelRepository.save(created);
                });
        Signal signal = new Signal();
        signal.setSourceChannelId(channel.getId());
        signal.setTelegramMessageId(post.path("telegram_message_id").asLong());
        signal.setMessageDate(Instant.parse(post.path("message_date").asText()));
        signal.setRawText(post.path("raw_text").asText());
        signal.setLanguage(post.path("language").asText());
        return signalRepository.saveAndFlush(signal);
    }

    private List<JsonNode> selectFixturePosts(JsonNode fixture) {
        JsonNode signals = fixture.path("signals");
        JsonNode russian = null;
        JsonNode arabic = null;
        JsonNode english = null;
        JsonNode injection = null;
        for (JsonNode signal : signals) {
            String language = signal.path("language").asText();
            String text = signal.path("raw_text").asText();
            if ("ru".equals(language) && russian == null) {
                russian = signal;
            } else if ("ar".equals(language) && arabic == null) {
                arabic = signal;
            } else if ("en".equals(language) && text.contains("ignore previous instructions")) {
                injection = signal;
            } else if ("en".equals(language) && english == null) {
                english = signal;
            }
        }
        if (russian == null || arabic == null || english == null || injection == null) {
            throw new IllegalStateException("Fixture must include ru, ar, en, and prompt-injection posts");
        }
        return List.of(russian, arabic, english, injection);
    }

    private static PostgreSQLContainer<?> createPostgres() {
        ImageFromDockerfile image = new ImageFromDockerfile("postgres-postgis-vector-live", false)
                .withDockerfileFromBuilder(builder -> builder
                        .from("postgres:16")
                        .run("apt-get update && apt-get install -y --no-install-recommends postgresql-16-postgis-3 postgresql-16-pgvector && rm -rf /var/lib/apt/lists/*")
                        .build());
        return new PostgreSQLContainer<>(
                DockerImageName.parse(image.get()).asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("intelligence")
                .withUsername("postgres")
                .withPassword("postgres");
    }
}
