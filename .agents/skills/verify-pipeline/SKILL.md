---
name: verify-pipeline
description: >-
  Run and troubleshoot the Maven build, Testcontainers PostgreSQL/PostGIS/pgvector
  integration tests, Hibernate schema validation, and opt-in live Gemini LLM tests.
  Use when verifying changes, debugging test failures, or running live API checks.
---

# Verify Pipeline & Run Tests

## Default Offline Verification

Always run with `-Dsurefire.useFile=false` so full stack traces print directly. If `default-java` points to a JRE without `javac`, pass `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`:

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn verify -Dsurefire.useFile=false
```

This runs all unit and Testcontainers integration tests offline (`app.llm.provider=fake`, `app.embedding.provider=fake`) and skips `@Tag("live-llm")` tests.

## Targeted Test Runs

Run a single test class or method:

```bash
mvn test -Dtest=AnalysisPipelineTest -Dsurefire.useFile=false
mvn test -Dtest=NormalizationIntegrationTest#methodName -Dsurefire.useFile=false
```

## Opt-In Live Gemini Integration Test

Only run when explicitly requested by the user (requires `GEMINI_API_KEY` and incurs API usage):

```bash
GEMINI_API_KEY=... mvn -Dgroups=live-llm -Dtest=GeminiLiveLlmIntegrationTest test -Dsurefire.useFile=false
```

## Troubleshooting Checklist

1. **Always inspect `target/surefire-reports/*.txt`** before re-running failed tests.
2. **Docker / Testcontainers errors:** Ensure `<api.version>1.44</api.version>` remains configured in `pom.xml` surefire plugin and `src/test/resources/docker-java-properties` is intact.
3. **Hibernate `SchemaManagementException`:** `ddl-auto=validate` is strict. Compare column types (`bpchar(64)`, `jsonb`, `text[]`, `vector(768)`, `geography`) against the Flyway migration and `.clinerules/02-schema-contract.md`.
4. **Signal trigger failures in tests:** `trg_signal_guard` blocks `DELETE` and raw-column `UPDATE` on `signal`. For test cleanup, execute `SET LOCAL app.allow_erasure = 'on'` inside the active transaction first.
