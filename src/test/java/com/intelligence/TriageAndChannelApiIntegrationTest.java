package com.intelligence;

import com.intelligence.analysis.FakeLlmClient;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.pipeline.SignalPipelineOrchestrator;
import com.intelligence.repository.PromptTemplateRepository;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SourceChannelRepository;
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
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TriageAndChannelApiIntegrationTest {
    private static final AtomicLong MSG_SEQ = new AtomicLong(990_000L);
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

    private Long channelId;
    private PromptTemplate template;

    @BeforeEach
    void setUp() {
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setCustomOutput(null);
        fakeLlmClient.setThrowException(false);
        jdbcTemplate.update("DELETE FROM unresolved_mention");
        SourceChannel ch = channelRepository.findByTelegramChannelId(-100123456789L).orElseThrow();
        channelId = ch.getId();
        template = promptTemplateRepository.findByNameAndVersion("standard-analysis", 1).orElseThrow();
    }

    @Test
    void ac1_ac2_resolveAndRejectUnresolvedMentions() throws Exception {
        Signal signal = new Signal();
        signal.setSourceChannelId(channelId);
        signal.setTelegramMessageId(MSG_SEQ.incrementAndGet());
        signal.setMessageDate(Instant.parse("2026-12-14T14:00:00Z"));
        signal.setRawText("Mentioning an ambiguous alias");
        signal.setLanguage("en");
        signal.setStatus("NEW");
        signal = signalRepository.saveAndFlush(signal);
        SignalPipelineOrchestrator.PipelineResult res = orchestrator.processSignal(signal.getId(), template);
        Long runId = res.analysisRun().getId();

        Long entityId = jdbcTemplate.queryForObject("SELECT id FROM entity ORDER BY id LIMIT 1", Long.class);
        Long mentionToResolve = jdbcTemplate.queryForObject("""
                INSERT INTO unresolved_mention (signal_id, analysis_run_id, mention_kind, surface_form, role, candidates)
                VALUES (?, ?, 'ENTITY', 'RuMoD-Alias', 'ACTOR', '[{"id":1,"name":"Russian Ministry of Defense","score":72}]'::jsonb)
                RETURNING id
                """, Long.class, signal.getId(), runId);
        Long mentionToReject = jdbcTemplate.queryForObject("""
                INSERT INTO unresolved_mention (signal_id, analysis_run_id, mention_kind, surface_form, role, candidates)
                VALUES (?, ?, 'ENTITY', 'Noise-Token', 'MENTIONED', '[]'::jsonb)
                RETURNING id
                """, Long.class, signal.getId(), runId);

        mockMvc.perform(get("/api/unresolved-mentions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items", hasSize(2)));

        // Resolve mention -> creates signal_entity (ANALYST, 100) + entity_alias
        mockMvc.perform(post("/api/unresolved-mentions/{id}/resolve", mentionToResolve)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entityId\":" + entityId + ",\"addAlias\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedEntityId").value(entityId));

        Integer linkedCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM signal_entity
                WHERE analysis_run_id = ? AND entity_id = ? AND surface_form = 'RuMoD-Alias'
                  AND resolution_method = 'ANALYST' AND resolution_confidence = 100
                """, Integer.class, runId, entityId);
        assertThat(linkedCount).isEqualTo(1);

        Integer aliasCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM entity_alias WHERE entity_id = ? AND alias = 'RuMoD-Alias'
                """, Integer.class, entityId);
        assertThat(aliasCount).isEqualTo(1);

        // Reject mention
        mockMvc.perform(post("/api/unresolved-mentions/{id}/reject", mentionToReject))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void ac3_mergeEntityAndPreventCycles() throws Exception {
        Long entA = jdbcTemplate.queryForObject("""
                INSERT INTO entity (type, canonical_name) VALUES ('ORGANIZATION', 'Merge Target A') RETURNING id
                """, Long.class);
        Long entB = jdbcTemplate.queryForObject("""
                INSERT INTO entity (type, canonical_name) VALUES ('ORGANIZATION', 'Merge Source B') RETURNING id
                """, Long.class);

        // Self-merge rejected
        mockMvc.perform(post("/api/entities/{id}/merge", entA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetEntityId\":" + entA + "}"))
                .andExpect(status().isBadRequest());

        // B -> A succeeds
        mockMvc.perform(post("/api/entities/{id}/merge", entB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetEntityId\":" + entA + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceEntityId").value(entB))
                .andExpect(jsonPath("$.canonicalEntityId").value(entA));

        // Reverse A -> B would create cycle -> rejected
        mockMvc.perform(post("/api/entities/{id}/merge", entA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetEntityId\":" + entB + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void ac4_channelsCrudAndReliabilityUpdate() throws Exception {
        mockMvc.perform(get("/api/channels"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(2))));

        String createResponse = mockMvc.perform(post("/api/channels")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "telegramChannelId": -100555666777,
                                  "username": "osint_test_ch",
                                  "title": "OSINT Test Channel",
                                  "language": "en",
                                  "countryCode": "CH",
                                  "affiliation": "OSINT_ANALYST",
                                  "reliabilityGrade": "B",
                                  "notes": "Initial note"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("osint_test_ch"))
                .andExpect(jsonPath("$.reliabilityGrade").value("B"))
                .andReturn().getResponse().getContentAsString();

        Long createdId = jdbcTemplate.queryForObject(
                "SELECT id FROM source_channel WHERE telegram_channel_id = -100555666777", Long.class);
        assertThat(createResponse).contains("OSINT Test Channel");

        mockMvc.perform(patch("/api/channels/{id}", createdId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false,\"reliabilityGrade\":\"A\",\"notes\":\"Verified source\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.reliabilityGrade").value("A"))
                .andExpect(jsonPath("$.notes").value("Verified source"));
    }
}
