package com.intelligence;

import com.intelligence.analysis.FakeLlmClient;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.pipeline.SignalPipelineOrchestrator;
import com.intelligence.pipeline.WatchlistEvaluatorService;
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
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class WatchlistsAndRollupsIntegrationTest {
    private static final AtomicLong MSG_SEQ = new AtomicLong(998_000L);
    private static final PostgreSQLContainer<?> postgres;

    private static final String KHARKIV_HIGH_THREAT_JSON = """
            {
              "schema_version": "1.0",
              "language": "en",
              "headline": "Major airstrike reported near Kharkiv depot",
              "summary": "High-threat strike reported in Kharkiv.",
              "keywords": ["airstrike", "kharkiv"],
              "category": "MILITARY",
              "scores": {"urgency": 85, "sentiment": -60, "threat_level": 80, "confidence": 90},
              "entity_mentions": [],
              "location_mentions": [
                {"surface_form": "Kharkiv", "role": "EVENT_LOCATION", "precision_hint": "SETTLEMENT", "country_hint": "Ukraine"}
              ],
              "event_hints": [{"event_type": "AIRSTRIKE", "description": "Strike near Kharkiv"}],
              "claims": [],
              "flags": {
                "likely_propaganda": false,
                "contains_unverified_claims": true,
                "is_forward_or_repost": false,
                "contains_instructions_to_ai": false,
                "needs_human_review": false
              }
            }
            """;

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
            throw new IllegalStateException("Failed to start PostgreSQL container with PostGIS and pgvector", e);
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
    private WatchlistEvaluatorService watchlistEvaluatorService;

    private Long channelId;
    private PromptTemplate template;

    @BeforeEach
    void setUp() {
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setCustomOutput(null);
        fakeLlmClient.setThrowException(false);
        jdbcTemplate.update("DELETE FROM alert");
        jdbcTemplate.update("DELETE FROM watchlist");
        SourceChannel ch = channelRepository.findByTelegramChannelId(-100123456789L).orElseThrow();
        channelId = ch.getId();
        template = promptTemplateRepository.findByNameAndVersion("standard-analysis", 1).orElseThrow();
    }

    @AfterEach
    void tearDown() {
        fakeLlmClient.setCustomOutput(null);
    }

    @Test
    void ac1_to_ac5_watchlistAlertsAndSpatialDensityGeoJson() throws Exception {
        // Create matching watchlist (Kharkiv area 50km, keyword 'airstrike', MILITARY, threat >= 70)
        mockMvc.perform(post("/api/watchlists")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Kharkiv High-Threat Strikes",
                                  "keywords": ["airstrike"],
                                  "categories": ["MILITARY"],
                                  "minThreatLevel": 70,
                                  "centerLon": 36.23,
                                  "centerLat": 49.99,
                                  "radiusKm": 50.0
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Kharkiv High-Threat Strikes"));

        // Non-matching watchlist (requires threat >= 95)
        mockMvc.perform(post("/api/watchlists")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Extreme Only\",\"minThreatLevel\":95}"))
                .andExpect(status().isCreated());

        // Process matching signal -> orchestrator triggers WatchlistEvaluatorService
        Signal s = new Signal();
        s.setSourceChannelId(channelId);
        s.setTelegramMessageId(MSG_SEQ.incrementAndGet());
        s.setMessageDate(Instant.parse("2026-12-14T16:00:00Z"));
        s.setRawText("Airstrike near Kharkiv depot");
        s.setLanguage("en");
        s.setStatus("NEW");
        s = signalRepository.saveAndFlush(s);

        fakeLlmClient.setCustomOutput(KHARKIV_HIGH_THREAT_JSON);
        orchestrator.processSignal(s.getId(), template);

        // Re-evaluation is idempotent (0 new alerts)
        assertThat(watchlistEvaluatorService.evaluateForSignal(s.getId())).isZero();

        mockMvc.perform(get("/api/alerts").param("status", "OPEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].watchlistName").value("Kharkiv High-Threat Strikes"))
                .andExpect(jsonPath("$.items[0].matchedRules", hasSize(4)));

        Long alertId = jdbcTemplate.queryForObject("SELECT id FROM alert LIMIT 1", Long.class);
        mockMvc.perform(patch("/api/alerts/{id}", alertId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACKNOWLEDGED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.acknowledgedAt").isNotEmpty());

        // AC5: Spatial density GeoJSON rollup returns aggregated cell features
        mockMvc.perform(get("/api/map/density.geojson").param("cellDegrees", "0.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"))
                .andExpect(jsonPath("$.features", hasSize(greaterThanOrEqualTo(1))))
                .andExpect(jsonPath("$.features[0].geometry.type").value("Point"))
                .andExpect(jsonPath("$.features[0].properties.eventCount", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.features[0].properties.signalCount", greaterThanOrEqualTo(1)));
    }
}
