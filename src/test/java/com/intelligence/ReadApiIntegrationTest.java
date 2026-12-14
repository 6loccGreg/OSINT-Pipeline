package com.intelligence;

import com.intelligence.analysis.FakeLlmClient;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.embedding.FakeEmbeddingClient;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ReadApiIntegrationTest {
    private static final AtomicLong MESSAGE_ID_SEQ = new AtomicLong(980_000L);
    private static final PostgreSQLContainer<?> postgres;

    private static final String KHARKIV_STRIKE_JSON = """
            {
              "schema_version": "1.0",
              "language": "ru",
              "headline": "Russian MoD claims strike on Kharkiv logistics hub",
              "summary": "Russian Ministry of Defense reported a strike in Kharkiv.",
              "keywords": ["airstrike", "kharkiv"],
              "category": "MILITARY",
              "scores": {
                "urgency": 80,
                "sentiment": -50,
                "threat_level": 75,
                "confidence": 88
              },
              "entity_mentions": [
                {
                  "surface_form": "Минобороны РФ",
                  "type": "GOVERNMENT_BODY",
                  "role": "ACTOR",
                  "sentiment": -20
                }
              ],
              "location_mentions": [
                {
                  "surface_form": "Kharkiv",
                  "role": "EVENT_LOCATION",
                  "precision_hint": "SETTLEMENT",
                  "country_hint": "Ukraine"
                }
              ],
              "event_hints": [
                {
                  "event_type": "AIRSTRIKE",
                  "description": "Strike on Kharkiv logistics hub"
                }
              ],
              "claims": [],
              "flags": {
                "likely_propaganda": true,
                "contains_unverified_claims": true,
                "is_forward_or_repost": false,
                "contains_instructions_to_ai": false,
                "needs_human_review": false
              }
            }
            """;

    private static final String NO_LOCATION_JSON = """
            {
              "schema_version": "1.0",
              "language": "en",
              "headline": "Sanctions package announced against defense suppliers",
              "summary": "Coalition announced new sanctions targeting logistics firms.",
              "keywords": ["sanctions"],
              "category": "SANCTIONS_ECONOMIC",
              "scores": {
                "urgency": 40,
                "sentiment": -10,
                "threat_level": 25,
                "confidence": 90
              },
              "entity_mentions": [],
              "location_mentions": [],
              "event_hints": [
                {
                  "event_type": "SANCTIONS",
                  "description": "New sanctions package"
                }
              ],
              "claims": [],
              "flags": {
                "likely_propaganda": false,
                "contains_unverified_claims": false,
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
    private FakeEmbeddingClient fakeEmbeddingClient;
    @Autowired
    private SignalPipelineOrchestrator orchestrator;

    private Long channelId;
    private PromptTemplate template;

    @BeforeEach
    void setUp() {
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setCustomOutput(null);
        fakeLlmClient.setThrowException(false);
        fakeEmbeddingClient.clearOverrides();

        jdbcTemplate.update("DELETE FROM event_entity");
        jdbcTemplate.update("DELETE FROM event_signal");
        jdbcTemplate.update("DELETE FROM event");
        jdbcTemplate.update("DELETE FROM signal_embedding");
        jdbcTemplate.update("DELETE FROM signal_entity");
        jdbcTemplate.update("DELETE FROM signal_location");
        jdbcTemplate.update("DELETE FROM unresolved_mention");
        jdbcTemplate.update("UPDATE signal SET status = 'REVIEWED', current_run_id = NULL WHERE status IN ('NEW', 'ANALYSIS_FAILED', 'ANALYZED')");

        SourceChannel channel = channelRepository.findByTelegramChannelId(-100123456789L).orElseThrow();
        channelId = channel.getId();
        template = promptTemplateRepository.findByNameAndVersion("standard-analysis", 1).orElseThrow();
    }

    @AfterEach
    void tearDown() {
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setCustomOutput(null);
        fakeLlmClient.setThrowException(false);
        fakeEmbeddingClient.clearOverrides();
    }

    @Test
    void ac1_ac2_ac3_eventsListDetailAndGeoJsonEndpoints() throws Exception {
        Instant t1 = Instant.parse("2026-12-14T10:00:00Z");
        Signal kharkivSignal = saveNewSignal("Strike reported in Kharkiv", t1);
        fakeLlmClient.setCustomOutput(KHARKIV_STRIKE_JSON);
        orchestrator.processSignal(kharkivSignal.getId(), template);

        Instant t2 = Instant.parse("2026-12-14T11:00:00Z");
        Signal sanctionsSignal = saveNewSignal("Coalition adopts sanctions package", t2);
        fakeLlmClient.setCustomOutput(NO_LOCATION_JSON);
        orchestrator.processSignal(sanctionsSignal.getId(), template);

        Long kharkivEventId = jdbcTemplate.queryForObject(
                "SELECT event_id FROM event_signal WHERE signal_id = ?", Long.class, kharkivSignal.getId());

        // AC1: list all events + filter by eventType and PostGIS bbox around Kharkiv (36.23, 49.99)
        mockMvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items", hasSize(2)));

        mockMvc.perform(get("/api/events")
                        .param("eventType", "AIRSTRIKE")
                        .param("bbox", "35.5,49.5,37.0,50.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kharkivEventId))
                .andExpect(jsonPath("$.items[0].primaryPlace.name").value("Kharkiv"))
                .andExpect(jsonPath("$.items[0].primaryPlace.countryCode").value("UA"));

        mockMvc.perform(get("/api/events").param("bbox", "not-a-bbox"))
                .andExpect(status().isBadRequest());

        // AC2: event detail + 404
        mockMvc.perform(get("/api/events/{id}", kharkivEventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(kharkivEventId))
                .andExpect(jsonPath("$.signalCount").value(1))
                .andExpect(jsonPath("$.signals", hasSize(1)))
                .andExpect(jsonPath("$.signals[0].signalId").value(kharkivSignal.getId()))
                .andExpect(jsonPath("$.signals[0].similarityScore").value(1.0))
                .andExpect(jsonPath("$.entities", hasSize(1)))
                .andExpect(jsonPath("$.entities[0].canonicalName").value("Russian Ministry of Defense"))
                .andExpect(jsonPath("$.entities[0].mentionCount").value(1));

        mockMvc.perform(get("/api/events/{id}", 999_999L))
                .andExpect(status().isNotFound());

        // AC3: GeoJSON FeatureCollection includes only geolocated Kharkiv event (omits no-location sanctions event)
        mockMvc.perform(get("/api/map/events.geojson"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"))
                .andExpect(jsonPath("$.features", hasSize(1)))
                .andExpect(jsonPath("$.features[0].type").value("Feature"))
                .andExpect(jsonPath("$.features[0].id").value(kharkivEventId))
                .andExpect(jsonPath("$.features[0].geometry.type").value("Point"))
                .andExpect(jsonPath("$.features[0].geometry.coordinates", hasSize(2)))
                .andExpect(jsonPath("$.features[0].properties.placeName").value("Kharkiv"));
    }

    @Test
    void ac4_signalsListAndDetailRespectCurrentAnalysisFiltersAndSoftDelete() throws Exception {
        Instant t1 = Instant.parse("2026-12-14T12:00:00Z");
        Signal activeSignal = saveNewSignal("Kharkiv logistics strike report", t1);
        fakeLlmClient.setCustomOutput(KHARKIV_STRIKE_JSON);
        orchestrator.processSignal(activeSignal.getId(), template);

        Signal deletedSignal = saveNewSignal("Deleted Kharkiv report", t1.plusSeconds(30));
        orchestrator.processSignal(deletedSignal.getId(), template);
        jdbcTemplate.update("UPDATE signal SET deleted_at = now() WHERE id = ?", deletedSignal.getId());

        mockMvc.perform(get("/api/signals")
                        .param("category", "MILITARY")
                        .param("minThreat", "70")
                        .param("q", "Kharkiv"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(activeSignal.getId()))
                .andExpect(jsonPath("$.items[0].threatLevelScore").value(75));

        mockMvc.perform(get("/api/signals/{id}", activeSignal.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signal.id").value(activeSignal.getId()))
                .andExpect(jsonPath("$.entities", hasSize(1)))
                .andExpect(jsonPath("$.locations", hasSize(1)))
                .andExpect(jsonPath("$.locations[0].placeName").value("Kharkiv"))
                .andExpect(jsonPath("$.eventIds", hasSize(1)));

        mockMvc.perform(get("/api/signals/{id}", deletedSignal.getId()))
                .andExpect(status().isNotFound());
    }

    @Test
    void ac5_entitiesEndpointTraversesMergeChainsRecursively() throws Exception {
        // Create merge chain: entityB -> entityA -> entityC (canonical)
        Long entityC = jdbcTemplate.queryForObject("""
                INSERT INTO entity (type, canonical_name, country_code)
                VALUES ('ORGANIZATION', 'Canonical Org C', 'UA') RETURNING id
                """, Long.class);
        Long entityA = jdbcTemplate.queryForObject("""
                INSERT INTO entity (type, canonical_name, country_code, merged_into_id)
                VALUES ('ORGANIZATION', 'Merged Org A', 'UA', ?) RETURNING id
                """, Long.class, entityC);
        Long entityB = jdbcTemplate.queryForObject("""
                INSERT INTO entity (type, canonical_name, country_code, merged_into_id)
                VALUES ('ORGANIZATION', 'Merged Org B', 'UA', ?) RETURNING id
                """, Long.class, entityA);

        jdbcTemplate.update("INSERT INTO entity_alias (entity_id, alias, language) VALUES (?, 'Alias-C', 'en')", entityC);
        jdbcTemplate.update("INSERT INTO entity_alias (entity_id, alias, language) VALUES (?, 'Alias-A', 'en')", entityA);
        jdbcTemplate.update("INSERT INTO entity_alias (entity_id, alias, language) VALUES (?, 'Alias-B', 'en')", entityB);

        // Process a signal and link signal_entity + event_entity to leaf entityB
        Signal signal = saveNewSignal("Report mentioning Alias-B", Instant.parse("2026-12-14T13:00:00Z"));
        fakeLlmClient.setCustomOutput(NO_LOCATION_JSON);
        SignalPipelineOrchestrator.PipelineResult res = orchestrator.processSignal(signal.getId(), template);
        Long eventId = jdbcTemplate.queryForObject(
                "SELECT event_id FROM event_signal WHERE signal_id = ?", Long.class, signal.getId());

        jdbcTemplate.update("""
                INSERT INTO signal_entity (signal_id, analysis_run_id, entity_id, surface_form, role, resolution_confidence, resolution_method)
                VALUES (?, ?, ?, 'Alias-B', 'ACTOR', 100, 'ALIAS_EXACT')
                """, signal.getId(), res.analysisRun().getId(), entityB);
        jdbcTemplate.update("INSERT INTO event_entity (event_id, entity_id, mention_count) VALUES (?, ?, 1)", eventId, entityB);

        // Searching /api/entities by leaf alias 'Alias-B' returns canonical entityC with mentionCount=1
        mockMvc.perform(get("/api/entities").param("q", "Alias-B"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(entityC))
                .andExpect(jsonPath("$.items[0].canonicalName").value("Canonical Org C"))
                .andExpect(jsonPath("$.items[0].mentionCount").value(1));

        // Querying /api/entities/{entityB} resolves to canonical entityC and aggregates aliases, signals, and events
        mockMvc.perform(get("/api/entities/{id}", entityB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(entityC))
                .andExpect(jsonPath("$.canonicalName").value("Canonical Org C"))
                .andExpect(jsonPath("$.mergedEntityIds", containsInAnyOrder(entityA.intValue(), entityB.intValue())))
                .andExpect(jsonPath("$.aliases", containsInAnyOrder("Alias-A", "Alias-B", "Alias-C")))
                .andExpect(jsonPath("$.signals", hasSize(1)))
                .andExpect(jsonPath("$.signals[0].id").value(signal.getId()))
                .andExpect(jsonPath("$.events", hasSize(1)))
                .andExpect(jsonPath("$.events[0].id").value(eventId));

        // Filtering /api/events by canonical entityC also matches the event linked via leaf entityB
        mockMvc.perform(get("/api/events").param("entityId", entityC.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[*].id", hasItem(eventId.intValue())));
    }

    private Signal saveNewSignal(String rawText, Instant messageDate) {
        Signal signal = new Signal();
        signal.setSourceChannelId(channelId);
        signal.setTelegramMessageId(MESSAGE_ID_SEQ.incrementAndGet());
        signal.setMessageDate(messageDate);
        signal.setRawText(rawText);
        signal.setLanguage("en");
        signal.setStatus("NEW");
        return signalRepository.saveAndFlush(signal);
    }
}
