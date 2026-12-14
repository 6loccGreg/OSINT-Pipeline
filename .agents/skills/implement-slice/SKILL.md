---
name: implement-slice
description: >-
  End-to-end runbook for implementing a contracted vertical slice in the
  telegram-intelligence Spring Boot pipeline. Use when asked to implement the
  next slice (e.g., Slice 4 events & embeddings, Slice 5 read API) or add a
  feature tied to .clinerules/02-schema-contract.md.
---

# Implement a Contracted Slice

Follow this sequence strictly so the schema contract, Flyway migrations, JPA validation, and Memory Bank stay in sync.

## 1. Load Contract & Context

Read before writing any code:
- `memorybank/activeContext.md`
- `memorybank/progress.md` (target slice checklist and acceptance criteria)
- `.clinerules/02-schema-contract.md` (target slice DDL and behavioral rules)
- `.clinerules/01-architecture.md` and `.clinerules/03-stack-conventions.md`

If the target slice has no contract section in `02-schema-contract.md`, **stop** and draft the contract first before writing migrations or Java code.

## 2. Inspect Existing Migrations & Entities

Check `src/main/resources/db/migration/` to verify:
- The next Flyway version number (`V{n}__{desc}.sql`).
- Whether any required extensions (`postgis`, `vector`) or tables already exist in earlier migrations.
- Never edit previously applied migration files (`V1`..`V4`).

## 3. Implement in Layers

1. **Migration:** Add `src/main/resources/db/migration/V{n}__{desc}.sql` matching `02-schema-contract.md` exactly (snake_case, `text`, `timestamptz`, `CHECK` constraints, FK indexes).
2. **Domain & Repositories:** Add JPA entities (`Instant` for timestamps, LAZY associations, `@Enumerated(EnumType.STRING)` for enums, no Lombok `@Data`) and Spring Data repositories in `com.intelligence.domain` / `com.intelligence.repository`.
3. **External Clients (if any):** Put behind an interface with a deterministic offline `Fake*Client` active by default (`@ConditionalOnProperty` with `matchIfMissing = true` or default config) and the real client opt-in so `mvn verify` stays 100% offline.
4. **Services:** Keep business logic in `@Service` classes; avoid holding DB row locks across external HTTP calls when possible. Ensure idempotent re-execution.

## 4. Write Acceptance Tests

- Add a Testcontainers integration test covering **every** numbered acceptance criterion in `memorybank/progress.md` for this slice.
- Use real PostgreSQL (PostGIS + pgvector) via the existing `ImageFromDockerfile` pattern in `FoundationAndIngestionTest` (no H2).
- Verify `spring.jpa.hibernate.ddl-auto=validate` passes on a clean migrated DB.

## 5. Verify & Update Memory Bank

1. Run:
   ```bash
   mvn verify -Dsurefire.useFile=false
   ```
2. If any test fails, inspect `target/surefire-reports/*.txt` before editing and re-running.
3. Only after `Failures: 0, Errors: 0`:
   - Check off completed items and acceptance criteria in `memorybank/progress.md` and append a dated line to the Done log.
   - Rewrite `memorybank/activeContext.md` with the new current slice, next step, and any new gotchas.
