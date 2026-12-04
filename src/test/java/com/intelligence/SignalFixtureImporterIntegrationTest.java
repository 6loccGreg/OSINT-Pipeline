package com.intelligence;

import com.intelligence.domain.SourceChannel;
import com.intelligence.ingestion.SignalFixtureImporter;
import com.intelligence.repository.SourceChannelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("dev")
class SignalFixtureImporterIntegrationTest {

    private static final long RU_CHANNEL = -1001111111111L;
    private static final long UK_CHANNEL = -1002222222222L;
    private static final long AR_CHANNEL = -1003333333333L;
    private static final long EN_CHANNEL = -1004444444444L;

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

    @Autowired
    private SignalFixtureImporter importer;

    @Autowired
    private SourceChannelRepository channelRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void importingFixtureIsIdempotentAndPreservesRequiredSignalData() throws Exception {
        long channelsBefore = channelRepository.count();
        long signalsBefore = count("signal");

        assertThat(fixtureChannelCount()).isEqualTo(4);
        assertThat(fixtureSignalCount()).isEqualTo(9);

        SignalFixtureImporter.ImportResult secondImport = importFixture();
        assertThat(secondImport.channelsInserted()).isZero();
        assertThat(secondImport.signalsInserted()).isZero();
        assertThat(channelRepository.count()).isEqualTo(channelsBefore);
        assertThat(count("signal")).isEqualTo(signalsBefore);
        assertThat(fixtureChannelCount()).isEqualTo(4);
        assertThat(fixtureSignalCount()).isEqualTo(9);

        String firstDuplicateHash = signalValue("content_hash", RU_CHANNEL, 1103);
        String secondDuplicateHash = signalValue("content_hash", EN_CHANNEL, 4402);
        assertThat(firstDuplicateHash).isEqualTo(secondDuplicateHash);

        List<String> otherHashes = jdbcTemplate.queryForList(
                "SELECT content_hash FROM signal WHERE telegram_message_id IN (1101, 2201, 3301, 4401, 1102, 3302, 4403)",
                String.class);
        assertThat(otherHashes).doesNotContain(firstDuplicateHash);
        assertThat(otherHashes).doesNotHaveDuplicates();

        assertThat(signalValue("language", UK_CHANNEL, 2201)).isEqualTo("uk");
        assertThat(signalValue("raw_payload ->> 'telegram_message_id'", AR_CHANNEL, 3301)).isEqualTo("3301");
        assertThat(signalValue("forwarded_from_channel_id::text", UK_CHANNEL, 2201)).isEqualTo("-1005555555555");
        assertThat(signalValue("reply_to_message_id::text", AR_CHANNEL, 3301)).isEqualTo("3300");

        long editedSignalId = signalId(EN_CHANNEL, 4401);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM signal_revision WHERE signal_id = ?", Long.class, editedSignalId))
                .isEqualTo(1L);
        assertThat(signalBoolean("edited_at IS NOT NULL", EN_CHANNEL, 4401)).isTrue();

        assertThat(signalBoolean("deleted_at IS NOT NULL", RU_CHANNEL, 1102)).isTrue();
        assertThat(signalValue("raw_text", AR_CHANNEL, 3302)).isEmpty();
        assertThat(signalBoolean("has_media", AR_CHANNEL, 3302)).isTrue();
    }

    private SignalFixtureImporter.ImportResult importFixture() throws Exception {
        try (InputStream fixture = new ClassPathResource("fixtures/signals.json").getInputStream()) {
            return importer.importFixture(fixture);
        }
    }

    private long count(String tableName) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + tableName, Long.class);
    }

    private long fixtureChannelCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM source_channel WHERE telegram_channel_id IN (?, ?, ?, ?)",
                Long.class,
                RU_CHANNEL,
                UK_CHANNEL,
                AR_CHANNEL,
                EN_CHANNEL);
    }

    private long fixtureSignalCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM signal s JOIN source_channel c ON c.id = s.source_channel_id " +
                        "WHERE c.telegram_channel_id IN (?, ?, ?, ?)",
                Long.class,
                RU_CHANNEL,
                UK_CHANNEL,
                AR_CHANNEL,
                EN_CHANNEL);
    }

    private String signalValue(String expression, long telegramChannelId, long messageId) {
        SourceChannel channel = channelRepository.findByTelegramChannelId(telegramChannelId).orElseThrow();
        return jdbcTemplate.queryForObject(
                "SELECT " + expression + " FROM signal WHERE source_channel_id = ? AND telegram_message_id = ?",
                String.class,
                channel.getId(),
                messageId);
    }

    private boolean signalBoolean(String expression, long telegramChannelId, long messageId) {
        SourceChannel channel = channelRepository.findByTelegramChannelId(telegramChannelId).orElseThrow();
        return jdbcTemplate.queryForObject(
                "SELECT " + expression + " FROM signal WHERE source_channel_id = ? AND telegram_message_id = ?",
                Boolean.class,
                channel.getId(),
                messageId);
    }

    private long signalId(long telegramChannelId, long messageId) {
        SourceChannel channel = channelRepository.findByTelegramChannelId(telegramChannelId).orElseThrow();
        return jdbcTemplate.queryForObject(
                "SELECT id FROM signal WHERE source_channel_id = ? AND telegram_message_id = ?",
                Long.class,
                channel.getId(),
                messageId);
    }
}
