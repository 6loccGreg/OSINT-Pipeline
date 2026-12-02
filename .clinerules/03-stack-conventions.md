# Stack & Conventions

## Decisions

- **Backend/worker:** Java 21, Spring Boot 3.x, Maven (`./mvnw`), Hibernate 6.5+
  (`hibernate-spatial`, `pgvector-java`)
- **Database:** PostgreSQL 16 with `postgis` and `pgvector`; extensions created in migration V1
- **Migrations:** Flyway SQL in `src/main/resources/db/migration`, named `V{n}__{slice}_{desc}.sql`
- **JPA:** `spring.jpa.hibernate.ddl-auto=validate`. Never `update` or `create`.
- **Tests:** JUnit 5 + Testcontainers using a PostGIS+pgvector image
  (e.g. `pgvector/pgvector` with PostGIS added, or a custom image). Real DB, no H2.
- **Frontend:** not decided. Out of scope until Slice 5.
- **LLM client / scraper:** not decided. Define behind an interface; do not pick a vendor SDK until the slice needs it.

## Code rules

- Entities: LAZY associations, `Instant` for time, no Lombok `@Data`, no `LocalDateTime`.
- Immutable `signal` columns carry `@Column(updatable = false)`.
- Enums: Java enum + `@Enumerated(EnumType.STRING)`, values exactly as in `02-schema-contract.md`.
- JSON columns: `@JdbcTypeCode(SqlTypes.JSON)`; arrays: `@JdbcTypeCode(SqlTypes.ARRAY)`.
- Use `INSERT ... ON CONFLICT DO NOTHING` (native query or `@Modifying`) for signal ingestion.
- No business logic in entities; services own transactions.
- Package by feature: `ingestion`, `analysis`, `normalization`, `domain`.

## Definition of done (every slice)

1. `./mvnw verify` passes.
2. Migrations apply cleanly from an empty database in a Testcontainers test.
3. Hibernate `validate` passes against the migrated schema.
4. Each acceptance criterion in `progress.md` has a test.
5. `progress.md` and `activeContext.md` updated.

## Scope

- Build only the tables/columns in the current slice's section of `02-schema-contract.md`.
- Do not add auth, RBAC, multi-tenancy, Docker/K8s, CI, or monitoring during prototyping.
- If a needed change is not in the contract, update the contract first and say so.
