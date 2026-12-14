package com.intelligence.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.api.ApiDtos.PageResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class WatchlistAndAlertApiService {
    private static final Set<String> VALID_ALERT_STATUS = Set.of("OPEN", "ACKNOWLEDGED", "DISMISSED");

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public WatchlistAndAlertApiService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public record WatchlistItem(
            Long id,
            String name,
            String description,
            boolean active,
            List<String> keywords,
            List<String> categories,
            List<Long> entityIds,
            Short minThreatLevel,
            Double centerLon,
            Double centerLat,
            Double radiusKm,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record CreateWatchlistRequest(
            String name,
            String description,
            List<String> keywords,
            List<String> categories,
            List<Long> entityIds,
            Short minThreatLevel,
            Double centerLon,
            Double centerLat,
            Double radiusKm
    ) {
    }

    public record UpdateWatchlistRequest(
            Boolean active,
            String description,
            List<String> keywords,
            List<String> categories,
            Short minThreatLevel
    ) {
    }

    public record AlertItem(
            Long id,
            Long watchlistId,
            String watchlistName,
            Long signalId,
            String signalHeadline,
            Instant signalMessageDate,
            List<String> matchedRules,
            String status,
            Instant createdAt,
            Instant acknowledgedAt
    ) {
    }

    public record UpdateAlertRequest(String status) {
    }

    @Transactional(readOnly = true)
    public List<WatchlistItem> listWatchlists() {
        return jdbc.query("""
                SELECT id, name, description, active, keywords, categories, entity_ids, min_threat_level,
                       CASE WHEN center_geom IS NOT NULL THEN ST_X(center_geom::geometry) END AS center_lon,
                       CASE WHEN center_geom IS NOT NULL THEN ST_Y(center_geom::geometry) END AS center_lat,
                       radius_km, created_at, updated_at
                FROM watchlist
                ORDER BY id ASC
                """, Map.of(), (rs, rowNum) -> mapWatchlist(rs));
    }

    @Transactional
    public WatchlistItem createWatchlist(CreateWatchlistRequest req) {
        if (req == null || req.name() == null || req.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Watchlist name is required");
        }
        if (req.minThreatLevel() != null && (req.minThreatLevel() < 0 || req.minThreatLevel() > 100)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "minThreatLevel must be 0..100");
        }
        boolean hasGeo = req.centerLon() != null || req.centerLat() != null || req.radiusKm() != null;
        if (hasGeo && (req.centerLon() == null || req.centerLat() == null || req.radiusKm() == null || req.radiusKm() <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "centerLon, centerLat, and positive radiusKm must all be provided together");
        }

        String[] keywords = req.keywords() == null ? new String[0] : req.keywords().toArray(new String[0]);
        String[] categories = req.categories() == null ? new String[0]
                : req.categories().stream().map(c -> c.strip().toUpperCase(Locale.ROOT)).toArray(String[]::new);
        Long[] entityIds = req.entityIds() == null ? new Long[0] : req.entityIds().toArray(new Long[0]);

        try {
            Long id = jdbc.queryForObject("""
                    INSERT INTO watchlist
                      (name, description, keywords, categories, entity_ids, min_threat_level, center_geom, radius_km)
                    VALUES (
                      :name, :description, :keywords, :categories, :entityIds, :minThreat,
                      CASE WHEN :hasGeo THEN ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography ELSE NULL END,
                      :radiusKm
                    )
                    RETURNING id
                    """, new MapSqlParameterSource()
                    .addValue("name", req.name().strip())
                    .addValue("description", trimToNull(req.description()))
                    .addValue("keywords", keywords)
                    .addValue("categories", categories)
                    .addValue("entityIds", entityIds)
                    .addValue("minThreat", req.minThreatLevel())
                    .addValue("hasGeo", hasGeo)
                    .addValue("lon", req.centerLon() == null ? 0.0 : req.centerLon())
                    .addValue("lat", req.centerLat() == null ? 0.0 : req.centerLat())
                    .addValue("radiusKm", req.radiusKm()), Long.class);
            return findWatchlistById(id);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Watchlist name already exists or invalid values");
        }
    }

    @Transactional
    public WatchlistItem updateWatchlist(Long id, UpdateWatchlistRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        WatchlistItem existing = findWatchlistById(id);
        boolean active = req.active() != null ? req.active() : existing.active();
        String description = req.description() != null ? trimToNull(req.description()) : existing.description();
        String[] keywords = (req.keywords() != null ? req.keywords() : existing.keywords()).toArray(new String[0]);
        String[] categories = (req.categories() != null ? req.categories() : existing.categories())
                .stream().map(c -> c.strip().toUpperCase(Locale.ROOT)).toArray(String[]::new);
        Short minThreat = req.minThreatLevel() != null ? req.minThreatLevel() : existing.minThreatLevel();

        jdbc.update("""
                UPDATE watchlist
                SET active = :active,
                    description = :description,
                    keywords = :keywords,
                    categories = :categories,
                    min_threat_level = :minThreat,
                    updated_at = now()
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("active", active)
                .addValue("description", description)
                .addValue("keywords", keywords)
                .addValue("categories", categories)
                .addValue("minThreat", minThreat)
                .addValue("id", id));
        return findWatchlistById(id);
    }

    @Transactional(readOnly = true)
    public PageResponse<AlertItem> listAlerts(String status, Long watchlistId, Integer limitParam, Integer offsetParam) {
        int limit = limitParam == null ? 50 : Math.max(1, Math.min(200, limitParam));
        int offset = offsetParam == null ? 0 : Math.max(0, offsetParam);

        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> clauses = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            clauses.add("a.status = :status");
            params.addValue("status", status.strip().toUpperCase(Locale.ROOT));
        }
        if (watchlistId != null) {
            clauses.add("a.watchlist_id = :watchlistId");
            params.addValue("watchlistId", watchlistId);
        }
        String where = clauses.isEmpty() ? " " : " WHERE " + String.join(" AND ", clauses) + " ";

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM alert a " + where, params, Long.class);
        params.addValue("limit", limit).addValue("offset", offset);

        List<AlertItem> items = jdbc.query("""
                SELECT a.id, a.watchlist_id, w.name AS watchlist_name, a.signal_id,
                       r.headline AS signal_headline, s.message_date AS signal_message_date,
                       a.matched_rules, a.status, a.created_at, a.acknowledged_at
                FROM alert a
                JOIN watchlist w ON w.id = a.watchlist_id
                JOIN signal s ON s.id = a.signal_id
                LEFT JOIN llm_analysis_run r ON r.id = s.current_run_id
                """ + where + """
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> mapAlert(rs));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    @Transactional
    public AlertItem updateAlert(Long alertId, UpdateAlertRequest req) {
        if (req == null || req.status() == null || req.status().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status is required");
        }
        String status = req.status().strip().toUpperCase(Locale.ROOT);
        if (!VALID_ALERT_STATUS.contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid alert status: " + status);
        }

        int updated = jdbc.update("""
                UPDATE alert
                SET status = :status,
                    acknowledged_at = CASE WHEN :status IN ('ACKNOWLEDGED','DISMISSED') THEN COALESCE(acknowledged_at, now()) ELSE NULL END
                WHERE id = :id
                """, new MapSqlParameterSource().addValue("status", status).addValue("id", alertId));
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found: " + alertId);
        }

        return jdbc.queryForObject("""
                SELECT a.id, a.watchlist_id, w.name AS watchlist_name, a.signal_id,
                       r.headline AS signal_headline, s.message_date AS signal_message_date,
                       a.matched_rules, a.status, a.created_at, a.acknowledged_at
                FROM alert a
                JOIN watchlist w ON w.id = a.watchlist_id
                JOIN signal s ON s.id = a.signal_id
                LEFT JOIN llm_analysis_run r ON r.id = s.current_run_id
                WHERE a.id = :id
                """, new MapSqlParameterSource("id", alertId), (rs, rowNum) -> mapAlert(rs));
    }

    @Transactional(readOnly = true)
    public ObjectNode getDensityGeoJson(Double cellDegreesParam) {
        double cell = cellDegreesParam == null ? 0.5 : Math.max(0.1, Math.min(5.0, cellDegreesParam));
        ObjectNode fc = objectMapper.createObjectNode();
        fc.put("type", "FeatureCollection");
        ArrayNode features = fc.putArray("features");

        jdbc.query("""
                SELECT ST_AsGeoJSON(cell_geom) AS geom_json,
                       COUNT(*)::int AS event_count,
                       COALESCE(SUM(e.signal_count), 0)::int AS signal_count
                FROM (
                  SELECT e.id, e.signal_count,
                         ST_SnapToGrid(ST_Centroid(p.geom::geometry), :cell) AS cell_geom
                  FROM event e
                  JOIN place p ON p.id = e.primary_place_id
                  WHERE p.geom IS NOT NULL
                ) e
                GROUP BY cell_geom
                ORDER BY signal_count DESC
                LIMIT 500
                """, new MapSqlParameterSource("cell", cell), rs -> {
            String geomJson = rs.getString("geom_json");
            if (geomJson == null) return;
            try {
                JsonNode geom = objectMapper.readTree(geomJson);
                ObjectNode feature = features.addObject();
                feature.put("type", "Feature");
                feature.set("geometry", geom);
                ObjectNode props = feature.putObject("properties");
                props.put("eventCount", rs.getInt("event_count"));
                props.put("signalCount", rs.getInt("signal_count"));
                props.put("cellDegrees", cell);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to serialize density GeoJSON cell", e);
            }
        });

        return fc;
    }

    private WatchlistItem findWatchlistById(Long id) {
        List<WatchlistItem> list = jdbc.query("""
                SELECT id, name, description, active, keywords, categories, entity_ids, min_threat_level,
                       CASE WHEN center_geom IS NOT NULL THEN ST_X(center_geom::geometry) END AS center_lon,
                       CASE WHEN center_geom IS NOT NULL THEN ST_Y(center_geom::geometry) END AS center_lat,
                       radius_km, created_at, updated_at
                FROM watchlist
                WHERE id = :id
                """, new MapSqlParameterSource("id", id), (rs, rowNum) -> mapWatchlist(rs));
        if (list.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Watchlist not found: " + id);
        }
        return list.get(0);
    }

    private static WatchlistItem mapWatchlist(ResultSet rs) throws SQLException {
        return new WatchlistItem(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getBoolean("active"),
                readStringArray(rs, "keywords"),
                readStringArray(rs, "categories"),
                readLongArray(rs, "entity_ids"),
                getShort(rs, "min_threat_level"),
                getDouble(rs, "center_lon"),
                getDouble(rs, "center_lat"),
                getDouble(rs, "radius_km"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static AlertItem mapAlert(ResultSet rs) throws SQLException {
        return new AlertItem(
                rs.getLong("id"),
                rs.getLong("watchlist_id"),
                rs.getString("watchlist_name"),
                rs.getLong("signal_id"),
                rs.getString("signal_headline"),
                toInstant(rs.getTimestamp("signal_message_date")),
                readStringArray(rs, "matched_rules"),
                rs.getString("status"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("acknowledged_at"))
        );
    }

    private static Short getShort(ResultSet rs, String col) throws SQLException {
        short v = rs.getShort(col);
        return rs.wasNull() ? null : v;
    }

    private static Double getDouble(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.strip();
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
}
