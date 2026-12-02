#Project Rules & Guardrails

## Stack & Infrastructure (Do Not Break)

- Java 17, Spring Boot 3.x, PostgreSQL 16 (PostGIS + pgvector), Flyway, Testcontainers.
- Keep Docker API `1.44` configuration in `pom.xml` and the existing `ImageFromDockerfile` setup in `FoundationAndIngestionTest` untouched.
- Never downgrade `spring.jpa.hibernate.ddl-auto=validate`.

## Domain & Schema Invariants

- `Signal` raw fields (`rawText`, `telegramMessageId`, `sourceChannelId`, `messageDate`, `contentHash`) are immutable; edits create `signal_revision` rows and update `editedAt` without altering `rawText`.
- `Signal` rows cannot be deleted unless `SET LOCAL app.allow_erasure = 'on'` is active in the transaction.
- Only workflow fields (e.g., `status`) are mutable on `Signal`.

## Execution Discipline

- Always start in Plan Mode: read the target contract, migrations, and existing entities before proposing edits.
- Never run `mvn test` in a loop without reading `target/surefire-reports/*.txt` and editing code between runs.
- Always pass `-Dsurefire.useFile=false` or inspect `target/surefire-reports/` directly so full stack traces are visible.
- Update `progress.md` checkboxes only after all tests pass (`Failures: 0, Errors: 0`).
