package com.intelligence.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
@Profile("dev")
public class DevFixtureImportRunner implements CommandLineRunner {

    private static final Logger logger = LoggerFactory.getLogger(DevFixtureImportRunner.class);

    private final SignalFixtureImporter importer;
    private final Path fixturePath;

    public DevFixtureImportRunner(
            SignalFixtureImporter importer,
            @Value("${app.fixture-import.path}") String fixturePath) {
        this.importer = importer;
        this.fixturePath = Path.of(fixturePath);
    }

    @Override
    public void run(String... args) throws Exception {
        try (InputStream fixture = Files.newInputStream(fixturePath)) {
            SignalFixtureImporter.ImportResult result = importer.importFixture(fixture);
            logger.info("Fixture import complete: {} channels and {} signals inserted",
                    result.channelsInserted(), result.signalsInserted());
        }
    }
}
