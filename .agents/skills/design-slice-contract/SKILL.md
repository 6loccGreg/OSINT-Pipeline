---
name: design-slice-contract
description: >-
  Draft and approve the schema/API contract, architectural decisions, and testable
  acceptance criteria for an uncontracted vertical slice (such as Slice 5 Read API
  and frontend, Slice 1c Telegram collector, or Slice 6 claims/credibility) before
  any implementation begins.
---

# Design a Slice Contract

Never write migrations, endpoints, or UI code for a slice that does not yet have an approved contract.

## 1. Read Current Boundaries

Read:
- `memorybank/projectbrief.md` (scope, non-goals, compliance)
- `memorybank/activeContext.md` (open questions, decisions already made)
- `memorybank/progress.md` (blocked slice description)
- `.clinerules/01-architecture.md` (non-negotiable invariants)
- `.clinerules/02-schema-contract.md` (existing tables, views, indexes, and "NOT YET IN CONTRACT")
- `.clinerules/03-stack-conventions.md` (stack choices)

## 2. Resolve Blocking Decisions

Identify every open decision that blocks the slice (for example, for Slice 5: REST/GeoJSON endpoint shapes, pagination/filtering, H3 rollup strategy, and frontend stack; for Slice 1c: Java vs Python/Telethon worker and GDPR retention policy). Ask the user to confirm choices before locking the contract.

## 3. Write the Contract

Update the source-of-truth files **before** creating any code or migrations:
1. **`.clinerules/02-schema-contract.md`**: Add a `# SLICE {N}: ...` section with exact DDL (if new tables/views/indexes are needed), query/API contract, and behavioral invariants. Move newly contracted tables out of `# NOT YET IN CONTRACT`.
2. **`.clinerules/03-stack-conventions.md`**: Record any new stack/framework decisions (e.g., frontend framework, HTTP/OpenAPI conventions).
3. **`memorybank/progress.md`**: Change the slice status from `[!]` to `[ ]`, add a concrete implementation checklist, and write numbered, objectively testable acceptance criteria.
4. **`memorybank/activeContext.md`**: Update `Current slice`, `Next step`, and move resolved questions into `Decisions already made`.

## 4. Handoff to Implementation

Once the user approves the contract, switch to the `implement-slice` skill to execute it cleanly.
