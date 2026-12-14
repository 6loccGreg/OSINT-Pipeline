---
name: update-memorybank
description: >-
  Audit the codebase, migrations, git history, and test suite against
  memorybank/activeContext.md and memorybank/progress.md to eliminate drift.
  Use at the end of a session, after merging a PR, or when asked to refresh
  the memory bank.
---

# Update Memory Bank

Keep `memorybank/activeContext.md` and `memorybank/progress.md` strictly accurate against the actual repository state.

## Audit Steps

1. **Check git state:** Run `git status` and `git log --oneline -n 15` to see recently merged slices and uncommitted contract changes.
2. **Cross-check migrations & config:** Inspect `pom.xml`, `src/main/resources/application*.yml`, and `src/main/resources/db/migration/` for version drift (Java version, Flyway migrations, default providers/models, extensions).
3. **Cross-check slice status:** For each slice in `memorybank/progress.md`:
   - Confirm whether code + tests exist for every checked `[x]` item.
   - Confirm acceptance criteria wording matches what the tests actually assert.
   - Ensure the Done log is chronological and includes every completed/implemented slice.
4. **Refresh `memorybank/activeContext.md`:**
   - Update `Last updated` date and `Current slice` / `Next step`.
   - Remove resolved items from `Open questions` and move them to `Decisions already made`.
   - Record concrete code-level gotchas or tech debt discovered during the session.
5. **Preserve stability:** Do not rewrite `memorybank/projectbrief.md` unless scope or non-goals actually changed.
