package com.intelligence.pipeline;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class WatchlistEvaluatorService {
    private final JdbcTemplate jdbcTemplate;

    public WatchlistEvaluatorService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public int evaluateForSignal(Long signalId) {
        if (signalId == null) {
            return 0;
        }
        List<SignalSnapshot> signals = jdbcTemplate.query("""
                SELECT s.id, s.raw_text, s.current_run_id, s.deleted_at,
                       r.headline, r.summary, r.category, r.threat_level_score
                FROM signal s
                LEFT JOIN llm_analysis_run r ON r.id = s.current_run_id
                WHERE s.id = ?
                """, (rs, rowNum) -> new SignalSnapshot(
                rs.getLong("id"),
                rs.getString("raw_text"),
                getLong(rs, "current_run_id"),
                rs.getTimestamp("deleted_at") != null,
                rs.getString("headline"),
                rs.getString("summary"),
                rs.getString("category"),
                getShort(rs, "threat_level_score")
        ), signalId);
        if (signals.isEmpty() || signals.get(0).deleted()) {
            return 0;
        }
        SignalSnapshot sig = signals.get(0);

        List<WatchlistRow> watchlists = jdbcTemplate.query("""
                SELECT id, keywords, categories, entity_ids, min_threat_level,
                       center_geom IS NOT NULL AS has_geo, radius_km
                FROM watchlist
                WHERE active = true
                ORDER BY id ASC
                """, (rs, rowNum) -> new WatchlistRow(
                rs.getLong("id"),
                readStringArray(rs, "keywords"),
                readStringArray(rs, "categories"),
                readLongArray(rs, "entity_ids"),
                getShort(rs, "min_threat_level"),
                rs.getBoolean("has_geo"),
                getDouble(rs, "radius_km")
        ));
        if (watchlists.isEmpty()) {
            return 0;
        }

        String searchableText = ((sig.headline() == null ? "" : sig.headline()) + " "
                + (sig.summary() == null ? "" : sig.summary()) + " "
                + (sig.rawText() == null ? "" : sig.rawText())).toLowerCase(Locale.ROOT);

        Set<Long> signalCanonicalEntityIds = sig.currentRunId() == null
                ? Set.of()
                : resolveSignalCanonicalEntityIds(sig.id(), sig.currentRunId());

        int alertsCreated = 0;
        for (WatchlistRow wl : watchlists) {
            List<String> matchedRules = evaluateWatchlist(wl, sig, searchableText, signalCanonicalEntityIds);
            if (!matchedRules.isEmpty()) {
                int inserted = jdbcTemplate.update("""
                        INSERT INTO alert (watchlist_id, signal_id, matched_rules, status)
                        VALUES (?, ?, ?, 'OPEN')
                        ON CONFLICT (watchlist_id, signal_id) DO NOTHING
                        """, wl.id(), sig.id(), matchedRules.toArray(new String[0]));
                alertsCreated += inserted;
            }
        }
        return alertsCreated;
    }

    private List<String> evaluateWatchlist(
            WatchlistRow wl,
            SignalSnapshot sig,
            String searchableText,
            Set<Long> signalCanonicalEntityIds
    ) {
        List<String> matched = new ArrayList<>();
        boolean hasAnyCriterion = false;

        if (!wl.keywords().isEmpty()) {
            hasAnyCriterion = true;
            String hit = wl.keywords().stream()
                    .filter(k -> k != null && !k.isBlank() && searchableText.contains(k.strip().toLowerCase(Locale.ROOT)))
                    .findFirst()
                    .orElse(null);
            if (hit == null) {
                return List.of();
            }
            matched.add("keyword:" + hit.strip());
        }

        if (!wl.categories().isEmpty()) {
            hasAnyCriterion = true;
            if (sig.category() == null) {
                return List.of();
            }
            boolean match = wl.categories().stream()
                    .anyMatch(c -> sig.category().equalsIgnoreCase(c.strip()));
            if (!match) {
                return List.of();
            }
            matched.add("category:" + sig.category());
        }

        if (!wl.entityIds().isEmpty()) {
            hasAnyCriterion = true;
            Long hitEntity = wl.entityIds().stream()
                    .filter(signalCanonicalEntityIds::contains)
                    .findFirst()
                    .orElse(null);
            if (hitEntity == null) {
                return List.of();
            }
            matched.add("entity:" + hitEntity);
        }

        if (wl.minThreatLevel() != null) {
            hasAnyCriterion = true;
            if (sig.threatLevelScore() == null || sig.threatLevelScore() < wl.minThreatLevel()) {
                return List.of();
            }
            matched.add("threat>=" + wl.minThreatLevel());
        }

        if (wl.hasGeo() && wl.radiusKm() != null) {
            hasAnyCriterion = true;
            if (sig.currentRunId() == null || !matchesGeoRadius(sig.id(), sig.currentRunId(), wl.id(), wl.radiusKm() * 1000.0)) {
                return List.of();
            }
            matched.add("geo:<=" + wl.radiusKm() + "km");
        }

        return hasAnyCriterion ? matched : List.of();
    }

    private Set<Long> resolveSignalCanonicalEntityIds(Long signalId, Long runId) {
        List<Long> ids = jdbcTemplate.queryForList("""
                WITH RECURSIVE upward(id, merged_into_id) AS (
                  SELECT e.id, e.merged_into_id
                  FROM signal_entity se
                  JOIN entity e ON e.id = se.entity_id
                  WHERE se.signal_id = ? AND se.analysis_run_id = ?
                  UNION ALL
                  SELECT parent.id, parent.merged_into_id
                  FROM upward u
                  JOIN entity parent ON parent.id = u.merged_into_id
                )
                SELECT DISTINCT id FROM upward
                """, Long.class, signalId, runId);
        return new HashSet<>(ids);
    }

    private boolean matchesGeoRadius(Long signalId, Long runId, Long watchlistId, double radiusMeters) {
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                  SELECT 1
                  FROM signal_location sl
                  JOIN place p ON p.id = sl.place_id
                  JOIN watchlist w ON w.id = ?
                  WHERE sl.signal_id = ?
                    AND sl.analysis_run_id = ?
                    AND p.geom IS NOT NULL
                    AND w.center_geom IS NOT NULL
                    AND ST_DWithin(p.geom, w.center_geom, ?)
                )
                """, Boolean.class, watchlistId, signalId, runId, radiusMeters);
        return Boolean.TRUE.equals(exists);
    }

    private static Long getLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static Short getShort(ResultSet rs, String col) throws SQLException {
        short v = rs.getShort(col);
        return rs.wasNull() ? null : v;
    }

    private static Double getDouble(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static List<String> readStringArray(ResultSet rs, String col) throws SQLException {
        Array arr = rs.getArray(col);
        if (arr == null) return Collections.emptyList();
        Object raw = arr.getArray();
        return raw instanceof String[] s ? Arrays.asList(s) : Collections.emptyList();
    }

    private static List<Long> readLongArray(ResultSet rs, String col) throws SQLException {
        Array arr = rs.getArray(col);
        if (arr == null) return Collections.emptyList();
        Object raw = arr.getArray();
        return raw instanceof Long[] l ? Arrays.asList(l) : Collections.emptyList();
    }

    private record SignalSnapshot(
            Long id, String rawText, Long currentRunId, boolean deleted,
            String headline, String summary, String category, Short threatLevelScore
    ) {}

    private record WatchlistRow(
            Long id, List<String> keywords, List<String> categories, List<Long> entityIds,
            Short minThreatLevel, boolean hasGeo, Double radiusKm
    ) {}
}
