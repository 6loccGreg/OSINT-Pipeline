package com.intelligence.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.api.ApiDtos.*;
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
import java.util.Optional;

@Service
@Transactional(readOnly = true)
public class ReadApiService {
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;
    private static final int MAX_GEOJSON_FEATURES = 500;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ReadApiService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public PageResponse<EventSummary> listEvents(
            String status,
            String eventType,
            Instant from,
            Instant to,
            Long entityId,
            String bbox,
            Integer limitParam,
            Integer offsetParam
    ) {
        int limit = clampLimit(limitParam);
        int offset = clampOffset(offsetParam);
        validateRange(from, to);

        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = buildEventWhere(status, eventType, from, to, entityId, bbox, params, false);

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM event e LEFT JOIN place p ON p.id = e.primary_place_id " + where,
                params,
                Long.class);

        params.addValue("limit", limit);
        params.addValue("offset", offset);

        List<EventSummary> items = jdbc.query("""
                SELECT e.id, e.title, e.summary, e.event_type, e.status, e.start_at, e.end_at, e.signal_count,
                       p.id AS place_id, p.name AS place_name, p.country_code AS place_country_code,
                       p.place_type AS place_type,
                       CASE WHEN p.geom IS NOT NULL THEN ST_X(ST_Centroid(p.geom::geometry)) END AS place_lon,
                       CASE WHEN p.geom IS NOT NULL THEN ST_Y(ST_Centroid(p.geom::geometry)) END AS place_lat
                FROM event e
                LEFT JOIN place p ON p.id = e.primary_place_id
                """ + where + """
                ORDER BY e.start_at DESC, e.id DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> mapEventSummary(rs));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    public Optional<EventDetail> getEventDetail(Long eventId) {
        MapSqlParameterSource params = new MapSqlParameterSource("eventId", eventId);
        List<EventSummary> found = jdbc.query("""
                SELECT e.id, e.title, e.summary, e.event_type, e.status, e.start_at, e.end_at, e.signal_count,
                       p.id AS place_id, p.name AS place_name, p.country_code AS place_country_code,
                       p.place_type AS place_type,
                       CASE WHEN p.geom IS NOT NULL THEN ST_X(ST_Centroid(p.geom::geometry)) END AS place_lon,
                       CASE WHEN p.geom IS NOT NULL THEN ST_Y(ST_Centroid(p.geom::geometry)) END AS place_lat
                FROM event e
                LEFT JOIN place p ON p.id = e.primary_place_id
                WHERE e.id = :eventId
                """, params, (rs, rowNum) -> mapEventSummary(rs));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        EventSummary summary = found.get(0);

        List<EventSignalItem> signals = jdbc.query("""
                SELECT es.signal_id, es.similarity_score, s.message_date,
                       r.headline, r.category, r.urgency_score, r.threat_level_score,
                       r.confidence_score, r.sentiment_score,
                       sc.title AS channel_title, sc.username AS channel_username
                FROM event_signal es
                JOIN signal s ON s.id = es.signal_id
                JOIN source_channel sc ON sc.id = s.source_channel_id
                LEFT JOIN llm_analysis_run r ON r.id = s.current_run_id
                WHERE es.event_id = :eventId
                  AND s.deleted_at IS NULL
                ORDER BY s.message_date ASC, s.id ASC
                """, params, (rs, rowNum) -> new EventSignalItem(
                rs.getLong("signal_id"),
                rs.getBigDecimal("similarity_score"),
                toInstant(rs.getTimestamp("message_date")),
                rs.getString("headline"),
                rs.getString("category"),
                getShort(rs, "urgency_score"),
                getShort(rs, "threat_level_score"),
                getShort(rs, "confidence_score"),
                getShort(rs, "sentiment_score"),
                rs.getString("channel_title"),
                rs.getString("channel_username")
        ));

        List<EventEntityItem> entities = jdbc.query("""
                SELECT ee.entity_id, en.canonical_name, en.type, ee.mention_count
                FROM event_entity ee
                JOIN entity en ON en.id = ee.entity_id
                WHERE ee.event_id = :eventId
                ORDER BY ee.mention_count DESC, en.canonical_name ASC
                """, params, (rs, rowNum) -> new EventEntityItem(
                rs.getLong("entity_id"),
                rs.getString("canonical_name"),
                rs.getString("type"),
                rs.getInt("mention_count")
        ));

        return Optional.of(new EventDetail(
                summary.id(),
                summary.title(),
                summary.summary(),
                summary.eventType(),
                summary.status(),
                summary.startAt(),
                summary.endAt(),
                summary.signalCount(),
                summary.primaryPlace(),
                signals,
                entities
        ));
    }

    public ObjectNode getEventsGeoJson(
            String status,
            String eventType,
            Instant from,
            Instant to,
            Long entityId,
            String bbox
    ) {
        validateRange(from, to);
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = buildEventWhere(status, eventType, from, to, entityId, bbox, params, true);
        params.addValue("limit", MAX_GEOJSON_FEATURES);

        ObjectNode featureCollection = objectMapper.createObjectNode();
        featureCollection.put("type", "FeatureCollection");
        ArrayNode features = featureCollection.putArray("features");

        jdbc.query("""
                SELECT e.id, e.title, e.summary, e.event_type, e.status, e.start_at, e.end_at, e.signal_count,
                       p.id AS place_id, p.name AS place_name, p.country_code AS place_country_code,
                       p.place_type AS place_type,
                       ST_AsGeoJSON(ST_Centroid(p.geom::geometry)) AS geom_json
                FROM event e
                JOIN place p ON p.id = e.primary_place_id
                """ + where + """
                ORDER BY e.start_at DESC, e.id DESC
                LIMIT :limit
                """, params, rs -> {
            String geomJson = rs.getString("geom_json");
            if (geomJson == null) {
                return;
            }
            try {
                JsonNode geometry = objectMapper.readTree(geomJson);
                ObjectNode feature = features.addObject();
                feature.put("type", "Feature");
                feature.put("id", rs.getLong("id"));
                feature.set("geometry", geometry);

                ObjectNode props = feature.putObject("properties");
                props.put("id", rs.getLong("id"));
                props.put("title", rs.getString("title"));
                putNullable(props, "summary", rs.getString("summary"));
                props.put("eventType", rs.getString("event_type"));
                props.put("status", rs.getString("status"));
                props.put("startAt", toInstant(rs.getTimestamp("start_at")).toString());
                Instant endAt = toInstant(rs.getTimestamp("end_at"));
                putNullable(props, "endAt", endAt == null ? null : endAt.toString());
                props.put("signalCount", rs.getInt("signal_count"));
                props.put("placeId", rs.getLong("place_id"));
                props.put("placeName", rs.getString("place_name"));
                putNullable(props, "countryCode", trimNullable(rs.getString("place_country_code")));
                props.put("placeType", rs.getString("place_type"));
            } catch (Exception e) {
                throw new IllegalStateException("Failed to parse PostGIS GeoJSON geometry", e);
            }
        });

        return featureCollection;
    }

    public PageResponse<SignalSummary> listSignals(
            String category,
            Long channelId,
            Integer minThreat,
            Instant from,
            Instant to,
            String q,
            Integer limitParam,
            Integer offsetParam
    ) {
        int limit = clampLimit(limitParam);
        int offset = clampOffset(offsetParam);
        validateRange(from, to);

        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> clauses = new ArrayList<>();
        clauses.add("sca.deleted_at IS NULL");

        if (category != null && !category.isBlank()) {
            clauses.add("sca.category = :category");
            params.addValue("category", category.strip().toUpperCase());
        }
        if (channelId != null) {
            clauses.add("sca.source_channel_id = :channelId");
            params.addValue("channelId", channelId);
        }
        if (minThreat != null) {
            clauses.add("sca.threat_level_score >= :minThreat");
            params.addValue("minThreat", minThreat);
        }
        if (from != null) {
            clauses.add("sca.message_date >= :from");
            params.addValue("from", Timestamp.from(from));
        }
        if (to != null) {
            clauses.add("sca.message_date <= :to");
            params.addValue("to", Timestamp.from(to));
        }
        if (q != null && !q.isBlank()) {
            clauses.add("(sca.headline ILIKE :q OR sca.summary ILIKE :q OR sca.raw_text ILIKE :q)");
            params.addValue("q", "%" + q.strip() + "%");
        }

        String where = " WHERE " + String.join(" AND ", clauses) + " ";

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM signal_current_analysis sca JOIN source_channel sc ON sc.id = sca.source_channel_id " + where,
                params,
                Long.class);

        params.addValue("limit", limit);
        params.addValue("offset", offset);

        List<SignalSummary> items = jdbc.query("""
                SELECT sca.id, sca.source_channel_id, sc.title AS channel_title, sc.username AS channel_username,
                       sc.reliability_grade, sca.message_date, sca.language, sca.status,
                       sca.headline, sca.summary, sca.keywords, sca.category,
                       sca.urgency_score, sca.threat_level_score, sca.confidence_score, sca.sentiment_score,
                       sca.analyzed_at
                FROM signal_current_analysis sca
                JOIN source_channel sc ON sc.id = sca.source_channel_id
                """ + where + """
                ORDER BY sca.message_date DESC, sca.id DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> mapSignalSummary(rs));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    public Optional<SignalDetail> getSignalDetail(Long signalId) {
        MapSqlParameterSource params = new MapSqlParameterSource("signalId", signalId);
        List<SignalDetailRow> rows = jdbc.query("""
                SELECT s.id, s.source_channel_id, sc.title AS channel_title, sc.username AS channel_username,
                       sc.reliability_grade, s.message_date, s.language, s.status, s.current_run_id,
                       s.raw_text, s.edited_at, s.has_media, s.urls,
                       r.headline, r.summary, r.keywords, r.category,
                       r.urgency_score, r.threat_level_score, r.confidence_score, r.sentiment_score,
                       r.created_at AS analyzed_at
                FROM signal s
                JOIN source_channel sc ON sc.id = s.source_channel_id
                LEFT JOIN llm_analysis_run r ON r.id = s.current_run_id
                WHERE s.id = :signalId
                  AND s.deleted_at IS NULL
                """, params, (rs, rowNum) -> new SignalDetailRow(
                mapSignalSummary(rs),
                getLong(rs, "current_run_id"),
                rs.getString("raw_text"),
                toInstant(rs.getTimestamp("edited_at")),
                rs.getBoolean("has_media"),
                readStringArray(rs, "urls")
        ));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        SignalDetailRow row = rows.get(0);

        List<SignalEntityRef> entities = List.of();
        List<SignalLocationRef> locations = List.of();
        if (row.currentRunId() != null) {
            MapSqlParameterSource runParams = new MapSqlParameterSource()
                    .addValue("signalId", signalId)
                    .addValue("runId", row.currentRunId());
            entities = jdbc.query("""
                    SELECT se.entity_id, e.canonical_name, e.type, se.surface_form, se.role,
                           se.resolution_confidence, se.resolution_method
                    FROM signal_entity se
                    JOIN entity e ON e.id = se.entity_id
                    WHERE se.signal_id = :signalId AND se.analysis_run_id = :runId
                    ORDER BY se.id ASC
                    """, runParams, (rs, rowNum) -> new SignalEntityRef(
                    rs.getLong("entity_id"),
                    rs.getString("canonical_name"),
                    rs.getString("type"),
                    rs.getString("surface_form"),
                    rs.getString("role"),
                    getShort(rs, "resolution_confidence"),
                    rs.getString("resolution_method")
            ));

            locations = jdbc.query("""
                    SELECT sl.place_id, p.name AS place_name, p.country_code, sl.surface_form, sl.role,
                           sl.precision, sl.geolocation_method,
                           CASE WHEN p.geom IS NOT NULL THEN ST_X(ST_Centroid(p.geom::geometry)) END AS lon,
                           CASE WHEN p.geom IS NOT NULL THEN ST_Y(ST_Centroid(p.geom::geometry)) END AS lat
                    FROM signal_location sl
                    JOIN place p ON p.id = sl.place_id
                    WHERE sl.signal_id = :signalId AND sl.analysis_run_id = :runId
                    ORDER BY sl.id ASC
                    """, runParams, (rs, rowNum) -> new SignalLocationRef(
                    rs.getLong("place_id"),
                    rs.getString("place_name"),
                    trimNullable(rs.getString("country_code")),
                    rs.getString("surface_form"),
                    rs.getString("role"),
                    rs.getString("precision"),
                    rs.getString("geolocation_method"),
                    getDouble(rs, "lon"),
                    getDouble(rs, "lat")
            ));
        }

        List<Long> eventIds = jdbc.queryForList(
                "SELECT event_id FROM event_signal WHERE signal_id = :signalId ORDER BY event_id ASC",
                params,
                Long.class);

        return Optional.of(new SignalDetail(
                row.summary(),
                row.rawText(),
                row.editedAt(),
                row.hasMedia(),
                row.urls(),
                entities,
                locations,
                eventIds
        ));
    }

    public PageResponse<EntitySummary> listEntities(
            String type,
            String q,
            Integer limitParam,
            Integer offsetParam
    ) {
        int limit = clampLimit(limitParam);
        int offset = clampOffset(offsetParam);

        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> clauses = new ArrayList<>();
        clauses.add("c.merged_into_id IS NULL");

        if (type != null && !type.isBlank()) {
            clauses.add("c.type = :type");
            params.addValue("type", type.strip().toUpperCase());
        }
        if (q != null && !q.isBlank()) {
            clauses.add("""
                    (
                      c.canonical_name ILIKE :q
                      OR EXISTS (
                        SELECT 1 FROM entity_tree t
                        JOIN entity_alias ea ON ea.entity_id = t.member_id
                        WHERE t.root_id = c.id AND ea.alias ILIKE :q
                      )
                    )
                    """);
            params.addValue("q", "%" + q.strip() + "%");
        }

        String cte = """
                WITH RECURSIVE entity_tree(root_id, member_id) AS (
                  SELECT id, id FROM entity WHERE merged_into_id IS NULL
                  UNION ALL
                  SELECT t.root_id, e.id
                  FROM entity_tree t
                  JOIN entity e ON e.merged_into_id = t.member_id
                )
                """;
        String where = " WHERE " + String.join(" AND ", clauses) + " ";

        Long total = jdbc.queryForObject(
                cte + " SELECT COUNT(*) FROM entity c " + where,
                params,
                Long.class);

        params.addValue("limit", limit);
        params.addValue("offset", offset);

        List<EntitySummary> items = jdbc.query(cte + """
                SELECT c.id, c.type, c.canonical_name, c.description, c.country_code, c.wikidata_qid,
                       COALESCE((
                         SELECT COUNT(*)
                         FROM entity_tree t
                         JOIN signal_entity se ON se.entity_id = t.member_id
                         JOIN signal s ON s.id = se.signal_id AND s.current_run_id = se.analysis_run_id
                         WHERE t.root_id = c.id AND s.deleted_at IS NULL
                       ), 0) AS mention_count,
                       COALESCE((
                         SELECT array_agg(DISTINCT ea.alias ORDER BY ea.alias)
                         FROM entity_tree t
                         JOIN entity_alias ea ON ea.entity_id = t.member_id
                         WHERE t.root_id = c.id
                       ), ARRAY[]::text[]) AS aliases
                FROM entity c
                """ + where + """
                ORDER BY mention_count DESC, c.canonical_name ASC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> new EntitySummary(
                rs.getLong("id"),
                rs.getString("type"),
                rs.getString("canonical_name"),
                rs.getString("description"),
                trimNullable(rs.getString("country_code")),
                rs.getString("wikidata_qid"),
                rs.getLong("mention_count"),
                readStringArray(rs, "aliases")
        ));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    public Optional<EntityDetail> getEntityDetail(Long entityId) {
        MapSqlParameterSource params = new MapSqlParameterSource("entityId", entityId);

        // Resolve canonical root by walking merged_into_id upward
        List<Long> roots = jdbc.queryForList("""
                WITH RECURSIVE upward(id, merged_into_id) AS (
                  SELECT id, merged_into_id FROM entity WHERE id = :entityId
                  UNION ALL
                  SELECT e.id, e.merged_into_id
                  FROM upward u
                  JOIN entity e ON e.id = u.merged_into_id
                )
                SELECT id FROM upward WHERE merged_into_id IS NULL LIMIT 1
                """, params, Long.class);
        if (roots.isEmpty()) {
            return Optional.empty();
        }
        Long rootId = roots.get(0);
        MapSqlParameterSource rootParams = new MapSqlParameterSource("rootId", rootId);

        // Gather entire merge tree (root + all entities merged into it transitively)
        List<Long> treeIds = jdbc.queryForList("""
                WITH RECURSIVE tree(id) AS (
                  SELECT id FROM entity WHERE id = :rootId
                  UNION ALL
                  SELECT e.id FROM entity e JOIN tree t ON e.merged_into_id = t.id
                )
                SELECT id FROM tree ORDER BY id ASC
                """, rootParams, Long.class);
        List<Long> mergedEntityIds = treeIds.stream().filter(id -> !id.equals(rootId)).toList();

        EntityCore core = jdbc.queryForObject("""
                SELECT id, type, canonical_name, description, country_code, wikidata_qid
                FROM entity WHERE id = :rootId
                """, rootParams, (rs, rowNum) -> new EntityCore(
                rs.getLong("id"),
                rs.getString("type"),
                rs.getString("canonical_name"),
                rs.getString("description"),
                trimNullable(rs.getString("country_code")),
                rs.getString("wikidata_qid")
        ));

        MapSqlParameterSource treeParams = new MapSqlParameterSource("treeIds", treeIds);

        List<String> aliases = jdbc.queryForList("""
                SELECT DISTINCT alias
                FROM entity_alias
                WHERE entity_id IN (:treeIds)
                ORDER BY alias ASC
                """, treeParams, String.class);

        List<SignalSummary> signals = jdbc.query("""
                SELECT DISTINCT ON (sca.message_date, sca.id)
                       sca.id, sca.source_channel_id, sc.title AS channel_title, sc.username AS channel_username,
                       sc.reliability_grade, sca.message_date, sca.language, sca.status,
                       sca.headline, sca.summary, sca.keywords, sca.category,
                       sca.urgency_score, sca.threat_level_score, sca.confidence_score, sca.sentiment_score,
                       sca.analyzed_at
                FROM signal_entity se
                JOIN signal_current_analysis sca ON sca.id = se.signal_id AND sca.current_run_id = se.analysis_run_id
                JOIN source_channel sc ON sc.id = sca.source_channel_id
                WHERE se.entity_id IN (:treeIds)
                  AND sca.deleted_at IS NULL
                ORDER BY sca.message_date DESC, sca.id DESC
                LIMIT 50
                """, treeParams, (rs, rowNum) -> mapSignalSummary(rs));

        List<EventSummary> events = jdbc.query("""
                SELECT DISTINCT ON (e.start_at, e.id)
                       e.id, e.title, e.summary, e.event_type, e.status, e.start_at, e.end_at, e.signal_count,
                       p.id AS place_id, p.name AS place_name, p.country_code AS place_country_code,
                       p.place_type AS place_type,
                       CASE WHEN p.geom IS NOT NULL THEN ST_X(ST_Centroid(p.geom::geometry)) END AS place_lon,
                       CASE WHEN p.geom IS NOT NULL THEN ST_Y(ST_Centroid(p.geom::geometry)) END AS place_lat
                FROM event_entity ee
                JOIN event e ON e.id = ee.event_id
                LEFT JOIN place p ON p.id = e.primary_place_id
                WHERE ee.entity_id IN (:treeIds)
                ORDER BY e.start_at DESC, e.id DESC
                LIMIT 50
                """, treeParams, (rs, rowNum) -> mapEventSummary(rs));

        return Optional.of(new EntityDetail(
                core.id(),
                core.type(),
                core.canonicalName(),
                core.description(),
                core.countryCode(),
                core.wikidataQid(),
                mergedEntityIds,
                aliases,
                signals,
                events
        ));
    }

    private String buildEventWhere(
            String status,
            String eventType,
            Instant from,
            Instant to,
            Long entityId,
            String bbox,
            MapSqlParameterSource params,
            boolean requireGeometry
    ) {
        List<String> clauses = new ArrayList<>();
        if (requireGeometry) {
            clauses.add("p.geom IS NOT NULL");
        }
        if (status != null && !status.isBlank()) {
            clauses.add("e.status = :status");
            params.addValue("status", status.strip().toUpperCase());
        }
        if (eventType != null && !eventType.isBlank()) {
            clauses.add("e.event_type = :eventType");
            params.addValue("eventType", eventType.strip().toUpperCase());
        }
        if (from != null) {
            clauses.add("COALESCE(e.end_at, e.start_at) >= :from");
            params.addValue("from", Timestamp.from(from));
        }
        if (to != null) {
            clauses.add("e.start_at <= :to");
            params.addValue("to", Timestamp.from(to));
        }
        if (entityId != null) {
            clauses.add("""
                    EXISTS (
                      WITH RECURSIVE upward(id, merged_into_id) AS (
                        SELECT id, merged_into_id FROM entity WHERE id = :entityId
                        UNION ALL
                        SELECT en.id, en.merged_into_id FROM upward u JOIN entity en ON en.id = u.merged_into_id
                      ),
                      tree(id) AS (
                        SELECT id FROM upward WHERE merged_into_id IS NULL
                        UNION ALL
                        SELECT en.id FROM entity en JOIN tree t ON en.merged_into_id = t.id
                      )
                      SELECT 1 FROM event_entity ee WHERE ee.event_id = e.id AND ee.entity_id IN (SELECT id FROM tree)
                    )
                    """);
            params.addValue("entityId", entityId);
        }
        if (bbox != null && !bbox.isBlank()) {
            double[] coords = parseBbox(bbox);
            clauses.add("p.geom IS NOT NULL AND ST_Intersects(p.geom::geometry, ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326))");
            params.addValue("minLon", coords[0]);
            params.addValue("minLat", coords[1]);
            params.addValue("maxLon", coords[2]);
            params.addValue("maxLat", coords[3]);
        }
        return clauses.isEmpty() ? " " : " WHERE " + String.join(" AND ", clauses) + " ";
    }

    private static double[] parseBbox(String bbox) {
        String[] parts = bbox.split(",");
        if (parts.length != 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "bbox must be formatted as minLon,minLat,maxLon,maxLat");
        }
        double[] values = new double[4];
        try {
            for (int i = 0; i < 4; i++) {
                values[i] = Double.parseDouble(parts[i].strip());
                if (!Double.isFinite(values[i])) {
                    throw new NumberFormatException("Non-finite coordinate");
                }
            }
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "bbox coordinates must be valid finite numbers");
        }
        if (values[0] > values[2] || values[1] > values[3]) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "bbox min coordinates must be <= max coordinates");
        }
        return values;
    }

    private static void validateRange(Instant from, Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must not be after 'to'");
        }
    }

    private static int clampLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, limit));
    }

    private static int clampOffset(Integer offset) {
        return offset == null ? 0 : Math.max(0, offset);
    }

    private static EventSummary mapEventSummary(ResultSet rs) throws SQLException {
        Long placeId = getLong(rs, "place_id");
        PlaceRef place = placeId == null ? null : new PlaceRef(
                placeId,
                rs.getString("place_name"),
                trimNullable(rs.getString("place_country_code")),
                rs.getString("place_type"),
                getDouble(rs, "place_lon"),
                getDouble(rs, "place_lat")
        );
        return new EventSummary(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("event_type"),
                rs.getString("status"),
                toInstant(rs.getTimestamp("start_at")),
                toInstant(rs.getTimestamp("end_at")),
                rs.getInt("signal_count"),
                place
        );
    }

    private static SignalSummary mapSignalSummary(ResultSet rs) throws SQLException {
        return new SignalSummary(
                rs.getLong("id"),
                rs.getLong("source_channel_id"),
                rs.getString("channel_title"),
                rs.getString("channel_username"),
                trimNullable(rs.getString("reliability_grade")),
                toInstant(rs.getTimestamp("message_date")),
                rs.getString("language"),
                rs.getString("status"),
                rs.getString("headline"),
                rs.getString("summary"),
                readStringArray(rs, "keywords"),
                rs.getString("category"),
                getShort(rs, "urgency_score"),
                getShort(rs, "threat_level_score"),
                getShort(rs, "confidence_score"),
                getShort(rs, "sentiment_score"),
                toInstant(rs.getTimestamp("analyzed_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static Long getLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    private static Short getShort(ResultSet rs, String col) throws SQLException {
        short val = rs.getShort(col);
        return rs.wasNull() ? null : val;
    }

    private static Double getDouble(ResultSet rs, String col) throws SQLException {
        double val = rs.getDouble(col);
        return rs.wasNull() ? null : val;
    }

    private static String trimNullable(String value) {
        return value == null ? null : value.strip();
    }

    private static List<String> readStringArray(ResultSet rs, String col) throws SQLException {
        Array arr = rs.getArray(col);
        if (arr == null) {
            return Collections.emptyList();
        }
        Object raw = arr.getArray();
        if (raw instanceof String[] strings) {
            return Arrays.asList(strings);
        }
        return Collections.emptyList();
    }

    private static void putNullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private record SignalDetailRow(
            SignalSummary summary,
            Long currentRunId,
            String rawText,
            Instant editedAt,
            boolean hasMedia,
            List<String> urls
    ) {
    }

    private record EntityCore(
            Long id,
            String type,
            String canonicalName,
            String description,
            String countryCode,
            String wikidataQid
    ) {
    }
}
