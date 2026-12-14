package com.intelligence;

import com.intelligence.analysis.FakeLlmClient;
import com.intelligence.domain.Event;
import com.intelligence.domain.EventEntity;
import com.intelligence.domain.EventSignal;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.embedding.FakeEmbeddingClient;
import com.intelligence.pipeline.SignalPipelineOrchestrator;
import com.intelligence.repository.EventEntityRepository;
import com.intelligence.repository.EventRepository;
import com.intelligence.repository.EventSignalRepository;
import com.intelligence.repository.PromptTemplateRepository;
import com.intelligence.repository.SignalEmbeddingRepository;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SourceChannelRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class PipelineOrchestratorIntegrationTest {
    private static final AtomicLong MESSAGE_ID_SEQ = new AtomicLong(950_000L);
    private static final PostgreSQLContainer<?> postgres;

    private static final String VALID_KHARKIV_OUTPUT = """
            {
              "schema_version": "1.0",
              "language": "ru",
              "headline": "Russian MoD claims strike on Kharkiv logistics hub",
              "summary": "Russian Ministry of Defense reported a strike on a warehouse in Kharkiv.",
              "keywords": ["airstrike", "kharkiv", "logistics"],
              "category": "MILITARY",
              "scores": {
                "urgency": 75,
                "sentiment": -45,
                "threat_level": 70,
                "confidence": 85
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
                  "description": "Claimed strike on Kharkiv logistics hub"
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
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SourceChannelRepository channelRepository;
    @Autowired
    private SignalRepository signalRepository;
    @Autowired
    private PromptTemplateRepository promptTemplateRepository;
    @Autowired
    private SignalEmbeddingRepository signalEmbeddingRepository;
    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private EventSignalRepository eventSignalRepository;
    @Autowired
    private EventEntityRepository eventEntityRepository;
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
        jdbcTemplate.update("UPDATE signal SET status = 'REVIEWED' WHERE status IN ('NEW', 'ANALYSIS_FAILED')");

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
    void ac1_ac2_ac4_endToEndPipelineClustersRelatedSignalsAndSupportsDownstreamReplay() {
        fakeLlmClient.setCustomOutput(VALID_KHARKIV_OUTPUT);
        Instant t0 = Instant.parse("2026-12-14T08:00:00Z");

        Signal s1 = saveNewSignal("Минобороны РФ сообщило о поражении склада в Харьков", t0);
        Optional<SignalPipelineOrchestrator.PipelineResult> first = orchestrator.processNext(template);

        assertThat(first).isPresent();
        SignalPipelineOrchestrator.PipelineResult res1 = first.orElseThrow();
        assertThat(res1.analysisRun().getStatus()).isEqualTo("SUCCEEDED");
        assertThat(res1.analysisRun().getSignalId()).isEqualTo(s1.getId());
        assertThat(res1.downstreamExecuted()).isTrue();
        assertThat(res1.normalization().resolvedEntities()).isEqualTo(1);
        assertThat(res1.normalization().resolvedLocations()).isEqualTo(1);
        assertThat(res1.clustering().eventsCreated()).isEqualTo(1);

        Signal updatedS1 = signalRepository.findById(s1.getId()).orElseThrow();
        assertThat(updatedS1.getStatus()).isEqualTo("ANALYZED");
        assertThat(updatedS1.getCurrentRunId()).isEqualTo(res1.analysisRun().getId());
        assertThat(signalEmbeddingRepository.findBySignalIdAndModelName(s1.getId(), fakeEmbeddingClient.getModelName()))
                .isPresent();

        EventSignal link1 = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(s1.getId()).orElseThrow();
        Event eventAfterFirst = eventRepository.findById(link1.getEventId()).orElseThrow();
        assertThat(eventAfterFirst.getEventType()).isEqualTo("AIRSTRIKE");
        assertThat(eventAfterFirst.getSignalCount()).isEqualTo(1);
        assertThat(eventAfterFirst.getPrimaryPlaceId()).isNotNull();

        // AC2: Second semantically related signal within 48h clusters into the SAME event
        Signal s2 = saveNewSignal("Минобороны РФ сообщило о поражении склада в Харьков сегодня",
                t0.plus(3, ChronoUnit.HOURS));
        Optional<SignalPipelineOrchestrator.PipelineResult> second = orchestrator.processNext(template);

        assertThat(second).isPresent();
        SignalPipelineOrchestrator.PipelineResult res2 = second.orElseThrow();
        assertThat(res2.downstreamExecuted()).isTrue();
        assertThat(res2.clustering().eventsCreated()).isZero();
        assertThat(res2.clustering().signalsLinked()).isEqualTo(1);

        EventSignal link2 = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(s2.getId()).orElseThrow();
        assertThat(link2.getEventId()).isEqualTo(eventAfterFirst.getId());

        Event eventAfterSecond = eventRepository.findById(eventAfterFirst.getId()).orElseThrow();
        assertThat(eventAfterSecond.getSignalCount()).isEqualTo(2);
        List<EventEntity> entities = eventEntityRepository.findByEventIdOrderByEntityIdAsc(eventAfterSecond.getId());
        assertThat(entities).hasSize(1);
        assertThat(entities.get(0).getMentionCount()).isEqualTo(2);

        // AC4: Downstream replay runs without calling LLM client (even if LLM client is set to throw!)
        fakeLlmClient.setThrowException(true);
        SignalPipelineOrchestrator.PipelineResult replay = orchestrator.processDownstreamForRun(res1.analysisRun().getId());

        assertThat(replay.downstreamExecuted()).isTrue();
        assertThat(replay.normalization().resolvedEntities()).isEqualTo(1);
        assertThat(replay.normalization().resolvedLocations()).isEqualTo(1);
        assertThat(eventRepository.count()).isEqualTo(1);
        assertThat(eventSignalRepository.count()).isEqualTo(2);
        assertThat(eventEntityRepository.findByEventIdOrderByEntityIdAsc(eventAfterSecond.getId()).get(0).getMentionCount())
                .isEqualTo(2);
    }

    @Test
    void ac3_failedOrInvalidLlmRunsSkipAllDownstreamStages() {
        Instant t0 = Instant.parse("2026-12-14T09:00:00Z");
        Signal invalidSignal = saveNewSignal("Post triggering invalid LLM JSON", t0);
        fakeLlmClient.setMode("INVALID");

        Optional<SignalPipelineOrchestrator.PipelineResult> invalidResult = orchestrator.processNext(template);

        assertThat(invalidResult).isPresent();
        assertThat(invalidResult.orElseThrow().analysisRun().getStatus()).isEqualTo("INVALID_OUTPUT");
        assertThat(invalidResult.orElseThrow().downstreamExecuted()).isFalse();
        assertThat(signalEmbeddingRepository.findBySignalIdAndModelName(
                invalidSignal.getId(), fakeEmbeddingClient.getModelName())).isEmpty();
        assertThat(eventRepository.count()).isZero();
        assertThat(eventSignalRepository.count()).isZero();

        Signal errorSignal = saveNewSignal("Post triggering LLM client exception", t0.plusSeconds(60));
        fakeLlmClient.setMode("SUCCESS");
        fakeLlmClient.setThrowException(true);

        Optional<SignalPipelineOrchestrator.PipelineResult> errorResult = orchestrator.processNext(template);

        assertThat(errorResult).isPresent();
        assertThat(errorResult.orElseThrow().analysisRun().getStatus()).isEqualTo("FAILED");
        assertThat(errorResult.orElseThrow().downstreamExecuted()).isFalse();
        assertThat(signalEmbeddingRepository.findBySignalIdAndModelName(
                errorSignal.getId(), fakeEmbeddingClient.getModelName())).isEmpty();
        assertThat(eventRepository.count()).isZero();
    }

    private Signal saveNewSignal(String rawText, Instant messageDate) {
        Signal signal = new Signal();
        signal.setSourceChannelId(channelId);
        signal.setTelegramMessageId(MESSAGE_ID_SEQ.incrementAndGet());
        signal.setMessageDate(messageDate);
        signal.setRawText(rawText);
        signal.setLanguage("ru");
        signal.setStatus("NEW");
        return signalRepository.saveAndFlush(signal);
    }
}
