package com.intelligence;

import com.intelligence.domain.Signal;
import com.intelligence.domain.SourceChannel;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SourceChannelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class FoundationAndIngestionTest {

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
    private SourceChannelRepository channelRepository;

    @Autowired
    private SignalRepository signalRepository;

    @Autowired
    private jakarta.persistence.EntityManager entityManager;

    @Test
    void migrationsApplyCleanlyAndSeedLoads() {
        long count = channelRepository.count();
        assertThat(count).isGreaterThan(0);
    }

    @Test
    @Transactional
    void idempotentIngestionTest() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(999888777L);
        channel.setReliabilityGrade("A");
        channel = channelRepository.save(channel);

        OffsetDateTime now = OffsetDateTime.now();
        int inserted1 = signalRepository.insertIgnore(channel.getId(), 1L, now, "Test text", "en", "hash1", false, "NEW");
        int inserted2 = signalRepository.insertIgnore(channel.getId(), 1L, now, "Test text", "en", "hash1", false, "NEW");

        assertThat(inserted1).isEqualTo(1);
        assertThat(inserted2).isEqualTo(0);
        assertThat(signalRepository.count()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @Transactional
    void signalImmutabilityGuardTest() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(111222333L);
        channel.setReliabilityGrade("C");
        channel = channelRepository.save(channel);

        Signal signal = new Signal();
        signal.setSourceChannelId(channel.getId());
        signal.setTelegramMessageId(42L);
        signal.setMessageDate(Instant.now());
        signal.setRawText("Original text");
        signal = signalRepository.save(signal);
        entityManager.flush();

        final Long signalId = signal.getId();
        assertThatThrownBy(() -> {
            entityManager.createNativeQuery("UPDATE signal SET raw_text = 'Changed text' WHERE id = ?")
                    .setParameter(1, signalId)
                    .executeUpdate();
            entityManager.flush();
        }).isInstanceOf(RuntimeException.class);
    }

    @Test
    @Transactional
    void signalStatusUpdateTest() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(111222444L);
        channel.setReliabilityGrade("C");
        channel = channelRepository.save(channel);

        Signal signal = new Signal();
        signal.setSourceChannelId(channel.getId());
        signal.setTelegramMessageId(43L);
        signal.setMessageDate(Instant.now());
        signal.setRawText("Original text 2");
        signal = signalRepository.save(signal);
        entityManager.flush();

        signal.setStatus("REVIEWED");
        signalRepository.save(signal);
        entityManager.flush();
        assertThat(signalRepository.findById(signal.getId()).get().getStatus()).isEqualTo("REVIEWED");
    }

    @Test
    @Transactional
    void signalErasureAllowedTest() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(444555666L);
        channel.setReliabilityGrade("D");
        channel = channelRepository.save(channel);

        Signal signal = new Signal();
        signal.setSourceChannelId(channel.getId());
        signal.setTelegramMessageId(77L);
        signal.setMessageDate(Instant.now());
        signal.setRawText("Erase me");
        signal = signalRepository.save(signal);
        entityManager.flush();

        entityManager.createNativeQuery("SET LOCAL app.allow_erasure = 'on'").executeUpdate();
        signalRepository.delete(signal);
        entityManager.flush();

        assertThat(signalRepository.findById(signal.getId())).isEmpty();
    }

    @Test
    @Transactional
    void signalCreatedAtPopulatedTest() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(555666777L);
        channel.setReliabilityGrade("B");
        channel = channelRepository.save(channel);

        Signal signal = new Signal();
        signal.setSourceChannelId(channel.getId());
        signal.setTelegramMessageId(88L);
        signal.setMessageDate(Instant.now());
        signal.setRawText("Timestamp test");
        signal = signalRepository.save(signal);
        entityManager.flush();
        entityManager.refresh(signal);

        assertThat(signal.getCreatedAt()).isNotNull();
    }

    @Test
    @Transactional
    void invalidReliabilityGradeOrStatusRejected() {
        SourceChannel channel = new SourceChannel();
        channel.setTelegramChannelId(777888999L);
        channel.setReliabilityGrade("Z");
        assertThatThrownBy(() -> {
            channelRepository.save(channel);
            entityManager.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }
}
