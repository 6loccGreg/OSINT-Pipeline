package com.intelligence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.domain.EntityRecord;
import com.intelligence.domain.NormalizationTypes.EntityType;
import com.intelligence.normalization.EntityResolver;
import com.intelligence.normalization.NormalizationService;
import com.intelligence.repository.EntityRepository;
import com.intelligence.repository.SignalEntityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class NormalizationIntegrationTest {
    private static final AtomicLong MESSAGE_IDS = new AtomicLong(900_000L);
    static final PostgreSQLContainer<?> postgres;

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

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntityRepository entityRepository;
    @Autowired private EntityResolver entityResolver;
    @Autowired private NormalizationService normalizationService;
    @Autowired private SignalEntityRepository signalEntityRepository;

    private long channelId;

    @BeforeEach
    void seedNormalizationData() throws IOException {
        channelId = ensureChannel();
        seedEntities();
        seedPlaces();
    }

    @Test
    void aliasesResolveAtConfiguredThresholdsAndAmbiguityIsNotGuessed() throws Exception {
        EntityRecord exactCyrillic = entityResolver.resolve("Залужний").entity();
        EntityRecord exactLatin = entityResolver.resolve("Zaluzhnyi").entity();
        EntityRecord exactShortLatin = entityResolver.resolve("Zaluzhny").entity();
        assertThat(exactCyrillic).isNotNull();
        assertThat(exactCyrillic.getId()).isEqualTo(exactLatin.getId()).isEqualTo(exactShortLatin.getId());

        EntityResolver.Resolution fuzzyAuto = entityResolver.resolve("Zaluzhnyy");
        assertThat(fuzzyAuto.isResolved()).isTrue();
        assertThat(fuzzyAuto.method()).isEqualTo("ALIAS_FUZZY");
        assertThat(fuzzyAuto.confidence()).isGreaterThanOrEqualTo(85);

        EntityResolver.Resolution queued = entityResolver.resolve("Zaluzh");
        assertThat(queued.isResolved()).isFalse();
        assertThat(queued.isUnresolved()).isTrue();
        assertThat(queued.candidates()).singleElement()
                .satisfies(candidate -> assertThat(candidate.score()).isBetween(50, 84));
        assertThat(entityResolver.resolve("Unrelated mention").isUnresolved()).isFalse();

        EntityRecord duplicate = new EntityRecord();
        duplicate.setType(EntityType.PERSON);
        duplicate.setCanonicalName("Another Zaluzhny");
        duplicate.setCountryCode("UA");
        duplicate = entityRepository.saveAndFlush(duplicate);
        jdbcTemplate.update("""
                INSERT INTO entity_alias (entity_id, alias, language)
                VALUES (?, 'Zaluzhny', 'en')
                """, duplicate.getId());

        EntityResolver.Resolution ambiguous = entityResolver.resolve("Zaluzhny");
        assertThat(ambiguous.isResolved()).isFalse();
        assertThat(ambiguous.candidates()).hasSize(2);

        ObjectNode output = outputWithEntities(
                entityMention("Zaluzhnyi", "PERSON", "ACTOR"),
                entityMention("Zaluzh", "PERSON", "TARGET"),
                entityMention("Unrelated mention", "PERSON", "MENTIONED"),
                entityMention("Zaluzhny", "PERSON", "SOURCE"));
        long runId = createRun(output);
        normalizationService.normalize(runId);

        assertThat(jdbcTemplate.queryForList(
                "SELECT surface_form FROM signal_entity WHERE analysis_run_id = ?",
                String.class, runId)).containsExactly("Zaluzhnyi");
        List<String> unresolved = jdbcTemplate.queryForList("""
                SELECT surface_form FROM unresolved_mention
                WHERE analysis_run_id = ? AND mention_kind = 'ENTITY'
                ORDER BY surface_form
                """, String.class, runId);
        assertThat(unresolved).containsExactly("Zaluzh", "Zaluzhny");
        String candidateJson = jdbcTemplate.queryForObject("""
                SELECT candidates::text FROM unresolved_mention
                WHERE analysis_run_id = ? AND surface_form = 'Zaluzhny'
                """, String.class, runId);
        assertThat(objectMapper.readTree(candidateJson).size()).isEqualTo(2);
    }

    @Test
    void locationsUseGazetteerPrecisionAndNeverPersistLlmCoordinates() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO place (name, place_type, country_code, geonames_id, geom)
                VALUES ('Polygon Site Fixture', 'CITY', 'UA', 99990001,
                  ST_GeogFromText('SRID=4326;POLYGON((30 50,31 50,31 51,30 51,30 50))'))
                """);

        ObjectNode pointLocation = locationMention("Kharkiv", "SITE", "UA");
        pointLocation.put("latitude", 91.25);
        pointLocation.put("longitude", 181.5);
        ObjectNode polygonLocation = locationMention("Polygon Site Fixture", "SITE", "UA");
        ObjectNode output = outputWithLocations(pointLocation, polygonLocation,
                locationMention("No Gazetteer Match", "SITE", "UA"));
        long runId = createRun(output);

        NormalizationService.NormalizationResult result = normalizationService.normalize(runId);
        assertThat(result.resolvedLocations()).isEqualTo(2);
        assertThat(result.unresolvedLocations()).isEqualTo(1);

        List<LocationRow> locations = jdbcTemplate.query("""
                SELECT sl.surface_form, sl.precision, sl.geolocation_method,
                       sl.geom IS NULL AS geom_is_null, p.name
                FROM signal_location sl
                JOIN place p ON p.id = sl.place_id
                WHERE sl.analysis_run_id = ?
                ORDER BY sl.surface_form
                """, (rs, rowNum) -> new LocationRow(
                rs.getString("surface_form"),
                rs.getString("precision"),
                rs.getString("geolocation_method"),
                rs.getBoolean("geom_is_null"),
                rs.getString("name")), runId);
        assertThat(locations).containsExactly(
                new LocationRow("Kharkiv", "EXACT", "GAZETTEER", true, "Kharkiv"),
                new LocationRow("Polygon Site Fixture", "SETTLEMENT", "GAZETTEER", true, "Polygon Site Fixture"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM unresolved_mention
                WHERE analysis_run_id = ? AND mention_kind = 'LOCATION'
                  AND surface_form = 'No Gazetteer Match'
                """, Long.class, runId)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT ST_X(geom::geometry) FROM place WHERE name = 'Kharkiv'
                """, Double.class)).isEqualTo(36.2304);
    }

    @Test
    void rerunningIsIdempotentAndReprocessingDeletesOnlyItsOwnRows() throws Exception {
        ObjectNode outputX = outputWithEntities(
                entityMention("Zaluzhnyi", "PERSON", "ACTOR"),
                entityMention("Zaluzh", "PERSON", "TARGET"));
        outputX.set("location_mentions", array(
                locationMention("Kharkiv", "SITE", "UA"),
                locationMention("Missing X", "SITE", "UA")));
        ObjectNode outputY = outputWithEntities(
                entityMention("Залужний", "PERSON", "MENTIONED"),
                entityMention("Zaluzh", "PERSON", "TARGET"));
        outputY.set("location_mentions", array(
                locationMention("Kyiv", "SITE", "UA"),
                locationMention("Missing Y", "SITE", "UA")));
        long runX = createRun(outputX);
        long runY = createRun(outputY);
        normalizationService.normalize(runX);
        normalizationService.normalize(runY);

        List<String> firstRunRows = normalizedSnapshot(runX);
        List<String> secondRunRows = normalizedSnapshot(runY);
        List<Long> firstRunEntityIds = rowIds("signal_entity", runX);
        List<Long> secondRunEntityIds = rowIds("signal_entity", runY);
        List<Long> firstRunLocationIds = rowIds("signal_location", runX);
        List<Long> secondRunLocationIds = rowIds("signal_location", runY);
        List<Long> firstRunUnresolvedIds = rowIds("unresolved_mention", runX);
        List<Long> secondRunUnresolvedIds = rowIds("unresolved_mention", runY);
        normalizationService.normalize(runX);
        assertThat(normalizedSnapshot(runX)).isEqualTo(firstRunRows);
        assertThat(normalizedSnapshot(runY)).isEqualTo(secondRunRows);
        assertThat(rowIds("signal_entity", runX)).isNotEqualTo(firstRunEntityIds);
        assertThat(rowIds("signal_entity", runY)).isEqualTo(secondRunEntityIds);
        assertThat(rowIds("signal_location", runX)).isNotEqualTo(firstRunLocationIds);
        assertThat(rowIds("signal_location", runY)).isEqualTo(secondRunLocationIds);
        assertThat(rowIds("unresolved_mention", runX)).isNotEqualTo(firstRunUnresolvedIds);
        assertThat(rowIds("unresolved_mention", runY)).isEqualTo(secondRunUnresolvedIds);
    }

    @Test
    void mergeChainsMakeEarlierEntityRowsQueryableFromFinalEntity() throws Exception {
        long runId = createRun(outputWithEntities());
        EntityRecord entityA = newEntity("Entity A");
        EntityRecord entityB = newEntity("Entity B");
        EntityRecord entityC = newEntity("Entity C");
        jdbcTemplate.update("UPDATE entity SET merged_into_id = ? WHERE id = ?",
                entityA.getId(), entityB.getId());
        jdbcTemplate.update("UPDATE entity SET merged_into_id = ? WHERE id = ?",
                entityC.getId(), entityA.getId());
        jdbcTemplate.update("""
                INSERT INTO signal_entity
                  (signal_id, analysis_run_id, entity_id, surface_form, role,
                   resolution_confidence, resolution_method)
                VALUES (?, ?, ?, 'Entity A', 'MENTIONED', 100, 'ANALYST'),
                       (?, ?, ?, 'Entity B', 'MENTIONED', 100, 'ANALYST')
                """, runSignalId(runId), runId, entityA.getId(), runSignalId(runId), runId, entityB.getId());

        assertThat(signalEntityRepository.findByCanonicalEntityId(entityC.getId()))
                .extracting("entityId")
                .contains(entityA.getId(), entityB.getId());
    }

    private long ensureChannel() {
        long telegramChannelId = -1_000_000_000_007L;
        jdbcTemplate.update("""
                INSERT INTO source_channel (telegram_channel_id, title)
                VALUES (?, 'Normalization Integration Test')
                ON CONFLICT (telegram_channel_id) DO NOTHING
                """, telegramChannelId);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM source_channel WHERE telegram_channel_id = ?",
                Long.class, telegramChannelId);
    }

    private void seedEntities() throws IOException {
        JsonNode seed = readResource("fixtures/entities-seed.json");
        for (JsonNode entitySeed : seed.path("entities")) {
            String canonicalName = entitySeed.path("canonical_name").asText();
            EntityType type = EntityType.valueOf(entitySeed.path("type").asText());
            String countryCode = entitySeed.path("country_code").asText();
            Long entityId = jdbcTemplate.query("""
                    SELECT id FROM entity
                    WHERE canonical_name = ? AND type = ? AND country_code = ?
                    ORDER BY id LIMIT 1
                    """, rs -> rs.next() ? rs.getLong(1) : null,
                    canonicalName, type.name(), countryCode);
            if (entityId == null) {
                entityId = jdbcTemplate.queryForObject("""
                        INSERT INTO entity (type, canonical_name, description, country_code)
                        VALUES (?, ?, ?, ?)
                        RETURNING id
                        """, Long.class, type.name(), canonicalName,
                        entitySeed.path("description").asText(), countryCode);
            }
            for (JsonNode alias : entitySeed.path("aliases")) {
                jdbcTemplate.update("""
                        INSERT INTO entity_alias (entity_id, alias, language)
                        VALUES (?, ?, ?)
                        ON CONFLICT (entity_id, alias) DO UPDATE SET language = EXCLUDED.language
                        """, entityId, alias.path("alias").asText(), alias.path("language").asText());
            }
        }
    }

    private void seedPlaces() throws IOException {
        JsonNode seed = readResource("fixtures/geonames-ua-subset.json");
        String countryCode = seed.path("country_code").asText();
        for (JsonNode place : seed.path("places")) {
            jdbcTemplate.update("""
                    INSERT INTO place (name, name_local, place_type, country_code, geonames_id, geom)
                    VALUES (?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography)
                    ON CONFLICT (geonames_id) DO NOTHING
                    """, place.path("name").asText(), place.path("name_local").asText(),
                    place.path("place_type").asText(), countryCode, place.path("geonames_id").asLong(),
                    place.path("longitude").asDouble(), place.path("latitude").asDouble());
        }
    }

    private JsonNode readResource(String path) throws IOException {
        try (InputStream input = new ClassPathResource(path).getInputStream()) {
            return objectMapper.readTree(input);
        }
    }

    private long createRun(ObjectNode output) throws Exception {
        long messageId = MESSAGE_IDS.incrementAndGet();
        jdbcTemplate.update("""
                INSERT INTO signal (source_channel_id, telegram_message_id, message_date, raw_text)
                VALUES (?, ?, ?, ?)
                """, channelId, messageId, OffsetDateTime.now(), "Normalization fixture");
        long signalId = jdbcTemplate.queryForObject("""
                SELECT id FROM signal WHERE source_channel_id = ? AND telegram_message_id = ?
                """, Long.class, channelId, messageId);
        long promptTemplateId = jdbcTemplate.queryForObject("""
                INSERT INTO prompt_template (name, version, body, output_schema_version, body_hash)
                VALUES ('normalization-test', 1, 'test', '1.0', repeat('a', 64))
                ON CONFLICT (name, version) DO UPDATE SET body = EXCLUDED.body
                RETURNING id
                """, Long.class);
        String outputJson = objectMapper.writeValueAsString(output);
        return jdbcTemplate.queryForObject("""
                INSERT INTO llm_analysis_run
                  (signal_id, prompt_template_id, prompt_hash, model, schema_version, status,
                   output, headline, category, urgency_score, threat_level_score,
                   confidence_score, sentiment_score)
                VALUES (?, ?, repeat('b', 64), 'test-model', '1.0', 'SUCCEEDED',
                        CAST(? AS jsonb), 'Test', 'OTHER', 1, 1, 90, 0)
                RETURNING id
                """, Long.class, signalId, promptTemplateId, outputJson);
    }

    private ObjectNode outputWithEntities(ObjectNode... mentions) {
        ObjectNode output = objectMapper.createObjectNode();
        output.set("entity_mentions", array(mentions));
        output.set("location_mentions", objectMapper.createArrayNode());
        return output;
    }

    private ObjectNode outputWithLocations(ObjectNode... mentions) {
        ObjectNode output = objectMapper.createObjectNode();
        output.set("entity_mentions", objectMapper.createArrayNode());
        output.set("location_mentions", array(mentions));
        return output;
    }

    private ArrayNode array(ObjectNode... values) {
        ArrayNode array = objectMapper.createArrayNode();
        for (ObjectNode value : values) {
            array.add(value);
        }
        return array;
    }

    private ObjectNode entityMention(String surface, String type, String role) {
        ObjectNode mention = objectMapper.createObjectNode();
        mention.put("surface_form", surface);
        mention.put("type", type);
        mention.put("role", role);
        return mention;
    }

    private ObjectNode locationMention(String surface, String precision, String country) {
        ObjectNode mention = objectMapper.createObjectNode();
        mention.put("surface_form", surface);
        mention.put("precision_hint", precision);
        mention.put("country_hint", country);
        mention.put("role", "EVENT_LOCATION");
        return mention;
    }

    private EntityRecord newEntity(String name) {
        EntityRecord entity = new EntityRecord();
        entity.setType(EntityType.OTHER);
        entity.setCanonicalName(name);
        entity.setCountryCode("UA");
        return entityRepository.saveAndFlush(entity);
    }

    private long runSignalId(long runId) {
        return jdbcTemplate.queryForObject(
                "SELECT signal_id FROM llm_analysis_run WHERE id = ?", Long.class, runId);
    }

    private List<String> normalizedSnapshot(long runId) {
        return jdbcTemplate.queryForList("""
                SELECT 'ENTITY:' || entity_id::text || ':' || surface_form || ':' || role
                       || ':' || resolution_confidence::text || ':' || resolution_method
                FROM signal_entity WHERE analysis_run_id = ?
                UNION ALL
                SELECT 'LOCATION:' || place_id::text || ':' || surface_form || ':' || role
                       || ':' || precision || ':' || geolocation_method || ':' || confidence::text
                       || ':' || (geom IS NULL)::text
                FROM signal_location WHERE analysis_run_id = ?
                UNION ALL
                SELECT 'UNRESOLVED:' || mention_kind || ':' || surface_form || ':'
                       || coalesce(role, '') || ':' || candidates::text || ':' || status
                FROM unresolved_mention WHERE analysis_run_id = ?
                """, String.class, runId, runId, runId).stream().sorted().toList();
    }

    private List<Long> rowIds(String table, long runId) {
        return jdbcTemplate.queryForList(
                "SELECT id FROM " + table + " WHERE analysis_run_id = ? ORDER BY id",
                Long.class, runId);
    }

    private record LocationRow(String surface, String precision, String method,
                               boolean geomIsNull, String placeName) {}
}
