package com.intelligence;

import com.intelligence.domain.Event;
import com.intelligence.domain.EventEntity;
import com.intelligence.domain.EventSignal;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.PromptTemplate;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SignalEmbedding;
import com.intelligence.domain.SourceChannel;
import com.intelligence.embedding.EmbeddingClient;
import com.intelligence.embedding.EmbeddingService;
import com.intelligence.embedding.FakeEmbeddingClient;
import com.intelligence.events.EventClusteringService;
import com.intelligence.repository.EventEntityRepository;
import com.intelligence.repository.EventRepository;
import com.intelligence.repository.EventSignalRepository;
import com.intelligence.repository.LlmAnalysisRunRepository;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class EventsAndEmbeddingsIntegrationTest {
    private static final AtomicLong MESSAGE_ID_SEQ = new AtomicLong(900_000L);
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
    private LlmAnalysisRunRepository analysisRunRepository;
    @Autowired
    private SignalEmbeddingRepository signalEmbeddingRepository;
    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private EventSignalRepository eventSignalRepository;
    @Autowired
    private EventEntityRepository eventEntityRepository;
    @Autowired
    private EmbeddingService embeddingService;
    @Autowired
    private FakeEmbeddingClient fakeEmbeddingClient;
    @Autowired
    private EventClusteringService clusteringService;

    private Long channelId;
    private Long promptTemplateId;

    @BeforeEach
    void setUp() {
        fakeEmbeddingClient.clearOverrides();
        jdbcTemplate.update("DELETE FROM event_entity");
        jdbcTemplate.update("DELETE FROM event_signal");
        jdbcTemplate.update("DELETE FROM event");
        jdbcTemplate.update("DELETE FROM signal_embedding");

        SourceChannel channel = channelRepository.findByTelegramChannelId(-100123456789L)
                .orElseThrow();
        channelId = channel.getId();
        PromptTemplate template = promptTemplateRepository.findByNameAndVersion("standard-analysis", 1)
                .orElseThrow();
        promptTemplateId = template.getId();
    }

    @AfterEach
    void tearDown() {
        fakeEmbeddingClient.clearOverrides();
    }

    @Test
    void ac1_v5MigrationCreatesVector768AndContractedTables() {
        String formattedType = jdbcTemplate.queryForObject("""
                SELECT format_type(a.atttypid, a.atttypmod)
                FROM pg_attribute a
                JOIN pg_class c ON c.oid = a.attrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = current_schema()
                  AND c.relname = 'signal_embedding'
                  AND a.attname = 'embedding'
                """, String.class);

        assertThat(formattedType).isEqualTo("vector(768)");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('idx_signal_embedding_cosine')::text", String.class))
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('event')::text", String.class)).isNotNull();
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('event_signal')::text", String.class)).isNotNull();
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('event_entity')::text", String.class)).isNotNull();
    }

    @Test
    void ac2_ac3_ac4_embeddingRefreshAndSkipDeletedOrEmptySignals() {
        Instant base = Instant.parse("2026-12-10T10:00:00Z");
        Signal normal = saveSignal("Strike reported near Kharkiv depot", base, null);
        Signal deleted = saveSignal("Deleted post should not be embedded", base.plusSeconds(60), base.plusSeconds(120));
        Signal empty = saveSignal("   \n\t  ", base.plusSeconds(120), null);

        assertThat(embeddingService.embedSignal(deleted)).isEqualTo(EmbeddingService.EmbeddingResult.SKIPPED_DELETED);
        assertThat(embeddingService.embedSignal(empty)).isEqualTo(EmbeddingService.EmbeddingResult.SKIPPED_EMPTY);
        assertThat(signalEmbeddingRepository.findBySignalIdAndModelName(deleted.getId(), fakeEmbeddingClient.getModelName()))
                .isEmpty();
        assertThat(signalEmbeddingRepository.findBySignalIdAndModelName(empty.getId(), fakeEmbeddingClient.getModelName()))
                .isEmpty();

        assertThat(embeddingService.embedSignal(normal)).isEqualTo(EmbeddingService.EmbeddingResult.CREATED);
        SignalEmbedding initial = signalEmbeddingRepository
                .findBySignalIdAndModelName(normal.getId(), fakeEmbeddingClient.getModelName())
                .orElseThrow();
        assertThat(initial.getDimensions()).isEqualTo(768);

        assertThat(embeddingService.embedSignal(normal)).isEqualTo(EmbeddingService.EmbeddingResult.UNCHANGED);

        // Promoting a new analysis run changes normalized source text -> triggers refresh
        LlmAnalysisRun run = saveSucceededRun(normal.getId(), "Kharkiv depot strike", "Updated summary text", "AIRSTRIKE", true);
        normal.setCurrentRunId(run.getId());
        signalRepository.saveAndFlush(normal);

        assertThat(embeddingService.embedSignal(normal)).isEqualTo(EmbeddingService.EmbeddingResult.REFRESHED);
        SignalEmbedding refreshed = signalEmbeddingRepository
                .findBySignalIdAndModelName(normal.getId(), fakeEmbeddingClient.getModelName())
                .orElseThrow();
        assertThat(refreshed.getContentHash()).isNotEqualTo(initial.getContentHash());
        assertThat(refreshed.getDimensions()).isEqualTo(768);

        // Deleted and empty signals are also skipped by clustering
        EventClusteringService.ClusteringResult result = clusteringService.clusterSignals(
                List.of(normal.getId(), deleted.getId(), empty.getId()));
        assertThat(result.signalsProcessed()).isEqualTo(1);
        assertThat(eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(deleted.getId())).isEmpty();
        assertThat(eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(empty.getId())).isEmpty();
    }

    @Test
    void ac5_cosineThresholdAnd48HourWindowAreHardConditions() {
        Instant t0 = Instant.parse("2026-12-10T00:00:00Z");
        Signal anchor = saveSignal("ac5 anchor signal", t0, null);
        Signal matching = saveSignal("ac5 matching signal", t0.plus(24, ChronoUnit.HOURS), null);
        Signal lowCosine = saveSignal("ac5 low cosine signal", t0.plus(10, ChronoUnit.HOURS), null);
        Signal outsideWindow = saveSignal("ac5 outside window signal", t0.plus(49, ChronoUnit.HOURS), null);

        float[] baseVec = unitBasis(0);
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(anchor.getRawText()), baseVec);
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(matching.getRawText()), vectorWithCosine(0, 1, 0.85));
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(lowCosine.getRawText()), vectorWithCosine(0, 2, 0.81));
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(outsideWindow.getRawText()), vectorWithCosine(0, 3, 0.95));

        clusteringService.clusterSignals(List.of(anchor.getId(), matching.getId(), lowCosine.getId(), outsideWindow.getId()));

        EventSignal anchorLink = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(anchor.getId()).orElseThrow();
        EventSignal matchingLink = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(matching.getId()).orElseThrow();
        EventSignal lowCosineLink = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(lowCosine.getId()).orElseThrow();
        EventSignal outsideLink = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(outsideWindow.getId()).orElseThrow();

        assertThat(matchingLink.getEventId()).isEqualTo(anchorLink.getEventId());
        assertThat(matchingLink.getSimilarityScore()).isBetween(new BigDecimal("0.84900"), new BigDecimal("0.85100"));
        assertThat(lowCosineLink.getEventId()).isNotEqualTo(anchorLink.getEventId());
        assertThat(outsideLink.getEventId()).isNotEqualTo(anchorLink.getEventId());
    }

    @Test
    void ac6_ac7_ac8_rankingBoostsRawCosineDerivedCountsAndIdempotentReclustering() {
        Instant t0 = Instant.parse("2026-12-11T00:00:00Z");
        Long kharkivPlaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM place WHERE name = 'Kharkiv'", Long.class);
        Long kyivPlaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM place WHERE name = 'Kyiv'", Long.class);
        Long nearbyKharkivPlaceId = insertPlace("Kharkiv Suburb", 36.3000, 50.0200); // ~7 km from Kharkiv
        Long entity1 = jdbcTemplate.queryForObject("SELECT id FROM entity ORDER BY id LIMIT 1", Long.class);
        Long entity2 = jdbcTemplate.queryForObject("SELECT id FROM entity ORDER BY id OFFSET 1 LIMIT 1", Long.class);

        // Two orthogonal seed events: Event A (Kyiv, entity2) and Event B (Kharkiv, entity1)
        Signal seedA = saveSignal("ac6 seed A", t0, null);
        LlmAnalysisRun runA = saveSucceededRun(seedA.getId(), "Event A Headline", "Summary A", "SHELLING", true);
        seedA.setCurrentRunId(runA.getId());
        signalRepository.saveAndFlush(seedA);
        linkSignalEntity(seedA.getId(), runA.getId(), entity2, "Zaluzhny");
        linkSignalLocation(seedA.getId(), runA.getId(), kyivPlaceId, "Kyiv");

        Signal seedB = saveSignal("ac6 seed B", t0.plus(1, ChronoUnit.HOURS), null);
        LlmAnalysisRun oldRunB = saveSucceededRun(seedB.getId(), "Old B", "Old", "OTHER", false);
        linkSignalEntity(seedB.getId(), oldRunB.getId(), entity2, "Old non-current mention");
        LlmAnalysisRun runB = saveSucceededRun(seedB.getId(), "Event B Headline", "Summary B", "AIRSTRIKE", true);
        seedB.setCurrentRunId(runB.getId());
        signalRepository.saveAndFlush(seedB);
        linkSignalEntity(seedB.getId(), runB.getId(), entity1, "Russian MoD");
        linkSignalLocation(seedB.getId(), runB.getId(), kharkivPlaceId, "Kharkiv");

        // Incoming signal C has slightly higher raw cosine to A (0.86) than B (0.83),
        // but shares entity1 (+0.05) AND is within 25km of Kharkiv (+0.05) -> B boosted 0.93 > A 0.86!
        Signal incomingC = saveSignal("ac6 incoming C", t0.plus(5, ChronoUnit.HOURS), null);
        LlmAnalysisRun runC = saveSucceededRun(incomingC.getId(), "Incoming C", "Summary C", "AIRSTRIKE", true);
        incomingC.setCurrentRunId(runC.getId());
        signalRepository.saveAndFlush(incomingC);
        linkSignalEntity(incomingC.getId(), runC.getId(), entity1, "Минобороны РФ");
        linkSignalLocation(incomingC.getId(), runC.getId(), nearbyKharkivPlaceId, "Kharkiv Suburb");

        // Build 3-basis vectors so cos(A, B) = 0, cos(C, A) = 0.86, cos(C, B) = 0.83 -> wait:
        // For orthogonal A=e0, B=e1, a unit vector C = (a, b, c) needs a^2 + b^2 <= 1.
        // Instead let A = (1,0,0), B = (cos theta, sin theta, 0) with cos theta = 0.5 (not linked to A),
        // and solve C = (0.86, y, z) so C.A = 0.86 and C.B = 0.5*0.86 + (sqrt(3)/2)*y = 0.83 -> y = 0.46188!
        // Check: 0.86^2 + 0.46188^2 = 0.7396 + 0.2133 = 0.9529 <= 1!
        float[] vecA = unitBasis(0);
        float[] vecB = new float[EmbeddingClient.DIMENSIONS];
        vecB[0] = 0.5f;
        vecB[1] = (float) (Math.sqrt(3.0) / 2.0);
        float[] vecC = new float[EmbeddingClient.DIMENSIONS];
        double cx = 0.86;
        double cy = (0.83 - 0.5 * cx) / (Math.sqrt(3.0) / 2.0);
        double cz = Math.sqrt(1.0 - cx * cx - cy * cy);
        vecC[0] = (float) cx;
        vecC[1] = (float) cy;
        vecC[2] = (float) cz;

        fakeEmbeddingClient.registerOverride(embeddingService.normalizedSourceText(seedA), vecA);
        fakeEmbeddingClient.registerOverride(embeddingService.normalizedSourceText(seedB), vecB);
        fakeEmbeddingClient.registerOverride(embeddingService.normalizedSourceText(incomingC), vecC);

        List<Long> batch = List.of(seedA.getId(), seedB.getId(), incomingC.getId());
        clusteringService.clusterSignals(batch);

        EventSignal linkA = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(seedA.getId()).orElseThrow();
        EventSignal linkB = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(seedB.getId()).orElseThrow();
        EventSignal linkC = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(incomingC.getId()).orElseThrow();

        // AC6: Boosted ranking chose Event B over Event A, and persisted UNBOOSTED raw cosine (~0.83)
        assertThat(linkA.getEventId()).isNotEqualTo(linkB.getEventId());
        assertThat(linkC.getEventId()).isEqualTo(linkB.getEventId());
        assertThat(linkC.getSimilarityScore()).isBetween(new BigDecimal("0.82900"), new BigDecimal("0.83100"));

        // AC7: Event B bounds, primary place, signal count, and current-run entity mention counts
        Event eventB = eventRepository.findById(linkB.getEventId()).orElseThrow();
        assertThat(eventB.getStartAt()).isEqualTo(seedB.getMessageDate());
        assertThat(eventB.getEndAt()).isEqualTo(incomingC.getMessageDate());
        assertThat(eventB.getSignalCount()).isEqualTo(2);
        assertThat(eventB.getPrimaryPlaceId()).isEqualTo(kharkivPlaceId);

        List<EventEntity> eventBEntities = eventEntityRepository.findByEventIdOrderByEntityIdAsc(eventB.getId());
        assertThat(eventBEntities).hasSize(1); // non-current oldRunB entity2 excluded!
        assertThat(eventBEntities.get(0).getEntityId()).isEqualTo(entity1);
        assertThat(eventBEntities.get(0).getMentionCount()).isEqualTo(2);

        // AC8: Re-clustering unchanged snapshot is idempotent (no duplicate events/memberships, identical counts)
        long eventCountBefore = eventRepository.count();
        long eventSignalCountBefore = eventSignalRepository.count();
        Map<Long, Integer> entityCountsBefore = eventEntityRepository.findByEventIdOrderByEntityIdAsc(eventB.getId())
                .stream().collect(Collectors.toMap(EventEntity::getEntityId, EventEntity::getMentionCount));

        EventClusteringService.ClusteringResult rerun = clusteringService.clusterSignals(batch);

        assertThat(rerun.eventsCreated()).isZero();
        assertThat(rerun.signalsLinked()).isZero();
        assertThat(eventRepository.count()).isEqualTo(eventCountBefore);
        assertThat(eventSignalRepository.count()).isEqualTo(eventSignalCountBefore);
        Event eventBAfter = eventRepository.findById(eventB.getId()).orElseThrow();
        assertThat(eventBAfter.getSignalCount()).isEqualTo(2);
        Map<Long, Integer> entityCountsAfter = eventEntityRepository.findByEventIdOrderByEntityIdAsc(eventB.getId())
                .stream().collect(Collectors.toMap(EventEntity::getEntityId, EventEntity::getMentionCount));
        assertThat(entityCountsAfter).isEqualTo(entityCountsBefore);
    }

    @Test
    void ac6_deterministicTieBreakingChoosesLowestEventId() {
        Instant t0 = Instant.parse("2026-12-12T00:00:00Z");
        Signal s1 = saveSignal("tie seed 1", t0, null);
        Signal s2 = saveSignal("tie seed 2", t0.plus(1, ChronoUnit.HOURS), null);
        Signal s3 = saveSignal("tie candidate 3", t0.plus(2, ChronoUnit.HOURS), null);

        // s1 = (1,0,0), s2 = (0.5, sqrt(3)/2, 0), s3 = symmetric bisector with cos = sqrt(3)/2 (~0.8660) to both!
        float[] v1 = unitBasis(0);
        float[] v2 = new float[EmbeddingClient.DIMENSIONS];
        v2[0] = 0.5f;
        v2[1] = (float) (Math.sqrt(3.0) / 2.0);
        float[] v3 = new float[EmbeddingClient.DIMENSIONS];
        v3[0] = (float) (Math.sqrt(3.0) / 2.0);
        v3[1] = 0.5f;

        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(s1.getRawText()), v1);
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(s2.getRawText()), v2);
        fakeEmbeddingClient.registerOverride(EmbeddingService.normalize(s3.getRawText()), v3);

        clusteringService.clusterSignals(List.of(s1.getId(), s2.getId(), s3.getId()));

        Long event1Id = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(s1.getId()).orElseThrow().getEventId();
        Long event2Id = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(s2.getId()).orElseThrow().getEventId();
        Long event3Id = eventSignalRepository.findFirstBySignalIdOrderByEventIdAsc(s3.getId()).orElseThrow().getEventId();

        assertThat(event1Id).isLessThan(event2Id);
        assertThat(event3Id).isEqualTo(event1Id);
    }

    private Signal saveSignal(String rawText, Instant messageDate, Instant deletedAt) {
        Signal signal = new Signal();
        signal.setSourceChannelId(channelId);
        signal.setTelegramMessageId(MESSAGE_ID_SEQ.incrementAndGet());
        signal.setMessageDate(messageDate);
        signal.setRawText(rawText);
        signal.setLanguage("en");
        signal.setDeletedAt(deletedAt);
        return signalRepository.saveAndFlush(signal);
    }

    private LlmAnalysisRun saveSucceededRun(Long signalId, String headline, String summary,
                                            String eventType, boolean isCurrent) {
        if (isCurrent) {
            jdbcTemplate.update(
                    "UPDATE llm_analysis_run SET is_current = false WHERE signal_id = ? AND is_current",
                    signalId);
        }
        LlmAnalysisRun run = new LlmAnalysisRun();
        run.setSignalId(signalId);
        run.setPromptTemplateId(promptTemplateId);
        run.setPromptHash(EmbeddingService.sha256("prompt-" + signalId + "-" + headline));
        run.setModel("fake-llm");
        run.setSchemaVersion("1.0");
        run.setStatus("SUCCEEDED");
        run.setOutput("{\"event_hints\":[{\"event_type\":\"" + eventType + "\",\"description\":\"test\"}]}");
        run.setHeadline(headline);
        run.setSummary(summary);
        run.setKeywords(new String[]{"test"});
        run.setCategory("MILITARY");
        run.setUrgencyScore((short) 70);
        run.setThreatLevelScore((short) 65);
        run.setConfidenceScore((short) 85);
        run.setSentimentScore((short) -20);
        run.setIsCurrent(isCurrent);
        return analysisRunRepository.saveAndFlush(run);
    }

    private void linkSignalEntity(Long signalId, Long runId, Long entityId, String surfaceForm) {
        jdbcTemplate.update("""
                INSERT INTO signal_entity
                  (signal_id, analysis_run_id, entity_id, surface_form, role, resolution_confidence, resolution_method)
                VALUES (?, ?, ?, ?, 'ACTOR', 100, 'ALIAS_EXACT')
                """, signalId, runId, entityId, surfaceForm);
    }

    private void linkSignalLocation(Long signalId, Long runId, Long placeId, String surfaceForm) {
        jdbcTemplate.update("""
                INSERT INTO signal_location
                  (signal_id, analysis_run_id, place_id, surface_form, role, precision, geolocation_method, confidence)
                VALUES (?, ?, ?, ?, 'EVENT_LOCATION', 'SETTLEMENT', 'GAZETTEER', 90)
                """, signalId, runId, placeId, surfaceForm);
    }

    private Long insertPlace(String name, double lon, double lat) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO place (name, place_type, country_code, geom)
                VALUES (?, 'SETTLEMENT', 'UA', ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography)
                RETURNING id
                """, Long.class, name, lon, lat);
    }

    private static float[] unitBasis(int index) {
        float[] v = new float[EmbeddingClient.DIMENSIONS];
        v[index] = 1.0f;
        return v;
    }

    private static float[] vectorWithCosine(int primaryAxis, int orthogonalAxis, double cosine) {
        float[] v = new float[EmbeddingClient.DIMENSIONS];
        v[primaryAxis] = (float) cosine;
        v[orthogonalAxis] = (float) Math.sqrt(1.0 - cosine * cosine);
        return v;
    }
}
