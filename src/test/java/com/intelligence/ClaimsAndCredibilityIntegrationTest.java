package com.intelligence;

import com.intelligence.analysis.FakeLlmClient;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.normalization.ClaimNormalizationService;
import com.intelligence.pipeline.SignalPipelineOrchestrator;
import com.intelligence.repository.PromptTemplateRepository;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SourceChannelRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ClaimsAndCredibilityIntegrationTest {
    private static final AtomicLong MSG_SEQ = new AtomicLong(995_000L);
    private static final PostgreSQLContainer<?> postgres;

    static {
        try {
            ImageFromDockerfile image = new ImageFromDockerfile("postgres-postgis-vector", false)
                    .withDockerfileFromBuilder(builder -> builder
                            .from("postgres:16")
                            .run("apt-get update && apt-get install -y --no-install-recommends postgresql-16-postgis-3 postgresql-16-pgvector && rm -rf /var/lib/apt/lists/*")
                            .build());
            String imageName = image.get();
            postgres = new PostgreSQLContainer<>(
                    DockerImageName.parse(imageName).asCompatibleSubstituteFor("postgres")
            )
                    .withDatabaseName("intelligence")
                    .withUsername("postgres")
                    .withPassword("postgres");
            postgres.start();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to start PostgreSQL container", e);
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SourceChannelRepository channelRepository;
    @Autowired
    private SignalRepository signalRepository;
    @Autowired
    private PromptTemplateRepository promptTemplateRepository;
    @Autowired
    private FakeLlmClient fakeLlmClient;
    @Autowired
    private SignalPipelineOrchestrator orchestrator;
    @Autowired
    private ClaimNormalizationService claimNormalizationService;

    private Long channel1Id;
    private Long channel2Id;
    private PromptTemplate template;

    @BeforeEach
    void setUp() {
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setCustomOutput(null);
        fakeLlmClient.setThrowException(false);
        jdbcTemplate.update("DELETE FROM claim_evidence");
        jdbcTemplate.update("DELETE FROM claim");
        SourceChannel ch1 = channelRepository.findByTelegramChannelId(-100123456789L).orElseThrow();
        SourceChannel ch2 = channelRepository.findByTelegramChannelId(-100987654321L).orElseThrow();
        channel1Id = ch1.getId();
        channel2Id = ch2.getId();
        template = promptTemplateRepository.findByNameAndVersion("standard-analysis", 1).orElseThrow();
    }

    @AfterEach
    void tearDown() {
        fakeLlmClient.setCustomOutput(null);
    }

    @Test
    void ac1_to_ac5_corroborationContestationReplayAndAnalystCredibilityOverride() throws Exception {
        Instant t0 = Instant.parse("2026-12-14T15:00:00Z");

        // Channel 1 asserts claim
        Signal s1 = saveSignal(channel1Id, "Channel 1 asserts hub destroyed", t0);
        fakeLlmClient.setCustomOutput(claimOutput("A logistics hub in Kharkiv was destroyed.", "ASSERTS", "Russian MoD"));
        SignalPipelineOrchestrator.PipelineResult res1 = orchestrator.processSignal(s1.getId(), template);

        Long claimId = jdbcTemplate.queryForObject("SELECT id FROM claim LIMIT 1", Long.class);
        mockMvc.perform(get("/api/claims/{id}", claimId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.status").value("UNVERIFIED"))
                .andExpect(jsonPath("$.claim.credibilityGrade").value("6"))
                .andExpect(jsonPath("$.evidence", hasSize(1)))
                .andExpect(jsonPath("$.evidence[0].channelReliabilityGrade").value("B"))
                .andExpect(jsonPath("$.evidence[0].sourceStance").value("ASSERTS"));

        // Channel 2 asserts same claim (different punctuation/case) -> CORROBORATED
        Signal s2 = saveSignal(channel2Id, "Channel 2 also asserts hub destroyed", t0.plusSeconds(300));
        fakeLlmClient.setCustomOutput(claimOutput("a logistics hub in kharkiv was destroyed", "REPORTS_OTHERS", "Local sources"));
        orchestrator.processSignal(s2.getId(), template);

        mockMvc.perform(get("/api/claims").param("status", "CORROBORATED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(claimId))
                .andExpect(jsonPath("$.items[0].distinctChannels").value(2))
                .andExpect(jsonPath("$.items[0].supportCount").value(2));

        // Re-normalizing run 1 is idempotent (no duplicate claims or evidence)
        int replayed = claimNormalizationService.normalizeClaims(res1.analysisRun().getId());
        assertThat(replayed).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM claim", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM claim_evidence", Integer.class)).isEqualTo(2);

        // Channel 2 later publishes a denial -> CONTESTED
        Signal s3 = saveSignal(channel2Id, "Official denies strike", t0.plusSeconds(600));
        fakeLlmClient.setCustomOutput(claimOutput("A logistics hub in Kharkiv was destroyed!", "DENIES", "Ukrainian officials"));
        orchestrator.processSignal(s3.getId(), template);

        mockMvc.perform(get("/api/claims/{id}", claimId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.status").value("CONTESTED"))
                .andExpect(jsonPath("$.claim.supportCount").value(2))
                .andExpect(jsonPath("$.claim.contestCount").value(1))
                .andExpect(jsonPath("$.evidence", hasSize(3)));

        // Analyst overrides Admiralty credibility grade to '2' (Probably true)
        mockMvc.perform(patch("/api/claims/{id}", claimId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credibilityGrade\":\"2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.credibilityGrade").value("2"))
                .andExpect(jsonPath("$.claim.status").value("CONTESTED"));
    }

    private Signal saveSignal(Long chId, String rawText, Instant messageDate) {
        Signal s = new Signal();
        s.setSourceChannelId(chId);
        s.setTelegramMessageId(MSG_SEQ.incrementAndGet());
        s.setMessageDate(messageDate);
        s.setRawText(rawText);
        s.setLanguage("en");
        s.setStatus("NEW");
        return signalRepository.saveAndFlush(s);
    }

    private static String claimOutput(String claimText, String stance, String attributedTo) {
        return """
                {
                  "schema_version": "1.0",
                  "language": "en",
                  "headline": "Claim test headline",
                  "summary": "Claim test summary",
                  "keywords": ["kharkiv"],
                  "category": "MILITARY",
                  "scores": {"urgency": 60, "sentiment": -20, "threat_level": 50, "confidence": 80},
                  "entity_mentions": [],
                  "location_mentions": [],
                  "event_hints": [],
                  "claims": [
                    {
                      "text": "%s",
                      "source_stance": "%s",
                      "attributed_to": "%s"
                    }
                  ],
                  "flags": {
                    "likely_propaganda": false,
                    "contains_unverified_claims": true,
                    "is_forward_or_repost": false,
                    "contains_instructions_to_ai": false,
                    "needs_human_review": false
                  }
                }
                """.formatted(claimText, stance, attributedTo);
    }
}
