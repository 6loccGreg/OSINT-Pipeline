package com.intelligence.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intelligence.api.ApiDtos.PageResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class TriageAndChannelService {
    private static final Set<String> VALID_AFFILIATIONS = Set.of(
            "UNKNOWN", "OFFICIAL", "STATE_MEDIA", "NEWS_AGENCY",
            "MILITARY_BLOGGER", "OSINT_ANALYST", "PARTISAN", "ARMED_GROUP");
    private static final Set<String> VALID_GRADES = Set.of("A", "B", "C", "D", "E", "F");
    private static final Set<String> VALID_PRECISIONS = Set.of("EXACT", "SETTLEMENT", "REGION", "COUNTRY");

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public TriageAndChannelService(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public record CandidateItem(Long id, String name, int score) {
    }

    public record UnresolvedMentionItem(
            Long id,
            Long signalId,
            Long analysisRunId,
            String mentionKind,
            String surfaceForm,
            String role,
            String typeHint,
            List<CandidateItem> candidates,
            String status,
            Long resolvedEntityId,
            Long resolvedPlaceId,
            Instant createdAt
    ) {
    }

    public record ResolveMentionRequest(Long entityId, Long placeId, Boolean addAlias, String precision) {
    }

    public record MergeEntityRequest(Long targetEntityId) {
    }

    public record MergeEntityResponse(Long sourceEntityId, Long canonicalEntityId) {
    }

    public record ChannelItem(
            Long id,
            Long telegramChannelId,
            String username,
            String title,
            String language,
            String countryCode,
            String affiliation,
            String reliabilityGrade,
            boolean active,
            Long lastScrapedMessageId,
            String notes,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record CreateChannelRequest(
            Long telegramChannelId,
            String username,
            String title,
            String language,
            String countryCode,
            String affiliation,
            String reliabilityGrade,
            String notes
    ) {
    }

    public record UpdateChannelRequest(
            Boolean active,
            String reliabilityGrade,
            String affiliation,
            String title,
            String notes
    ) {
    }

    @Transactional(readOnly = true)
    public PageResponse<UnresolvedMentionItem> listUnresolvedMentions(
            String statusParam, String mentionKind, Integer limitParam, Integer offsetParam) {
        int limit = limitParam == null ? 50 : Math.max(1, Math.min(200, limitParam));
        int offset = offsetParam == null ? 0 : Math.max(0, offsetParam);
        String status = (statusParam == null || statusParam.isBlank()) ? "PENDING" : statusParam.strip().toUpperCase(Locale.ROOT);

        MapSqlParameterSource params = new MapSqlParameterSource("status", status);
        List<String> clauses = new ArrayList<>();
        clauses.add("status = :status");
        if (mentionKind != null && !mentionKind.isBlank()) {
            clauses.add("mention_kind = :kind");
            params.addValue("kind", mentionKind.strip().toUpperCase(Locale.ROOT));
        }
        String where = " WHERE " + String.join(" AND ", clauses) + " ";

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM unresolved_mention " + where, params, Long.class);
        params.addValue("limit", limit).addValue("offset", offset);

        List<UnresolvedMentionItem> items = jdbc.query("""
                SELECT id, signal_id, analysis_run_id, mention_kind, surface_form, role, type_hint,
                       candidates::text AS candidates_json, status, resolved_entity_id, resolved_place_id, created_at
                FROM unresolved_mention
                """ + where + """
                ORDER BY created_at DESC, id DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> mapMention(rs));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    @Transactional
    public UnresolvedMentionItem resolveMention(Long mentionId, ResolveMentionRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        UnresolvedMentionItem mention = findMentionById(mentionId);
        if (!"PENDING".equals(mention.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mention is already " + mention.status());
        }

        if ("ENTITY".equals(mention.mentionKind())) {
            if (req.entityId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "entityId is required for ENTITY mentions");
            }
            Long canonicalId = resolveCanonicalEntityId(req.entityId());
            String role = (mention.role() == null || mention.role().isBlank()) ? "MENTIONED" : mention.role();

            jdbc.update("""
                    INSERT INTO signal_entity
                      (signal_id, analysis_run_id, entity_id, surface_form, role, resolution_confidence, resolution_method)
                    VALUES (:signalId, :runId, :entityId, :surfaceForm, :role, 100, 'ANALYST')
                    ON CONFLICT (analysis_run_id, entity_id, role, surface_form) DO NOTHING
                    """, new MapSqlParameterSource()
                    .addValue("signalId", mention.signalId())
                    .addValue("runId", mention.analysisRunId())
                    .addValue("entityId", canonicalId)
                    .addValue("surfaceForm", mention.surfaceForm())
                    .addValue("role", role));

            boolean addAlias = req.addAlias() == null || req.addAlias();
            if (addAlias) {
                jdbc.update("""
                        INSERT INTO entity_alias (entity_id, alias)
                        VALUES (:entityId, :alias)
                        ON CONFLICT (entity_id, alias) DO NOTHING
                        """, new MapSqlParameterSource()
                        .addValue("entityId", canonicalId)
                        .addValue("alias", mention.surfaceForm()));
            }

            jdbc.update("""
                    UPDATE unresolved_mention
                    SET status = 'RESOLVED', resolved_entity_id = :entityId
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("entityId", canonicalId)
                    .addValue("id", mentionId));
        } else {
            if (req.placeId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "placeId is required for LOCATION mentions");
            }
            Long exists = jdbc.queryForObject("SELECT COUNT(*) FROM place WHERE id = :id",
                    new MapSqlParameterSource("id", req.placeId()), Long.class);
            if (exists == null || exists == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Place not found: " + req.placeId());
            }
            String role = (mention.role() == null || mention.role().isBlank()) ? "MENTIONED" : mention.role();
            String precision = (req.precision() == null || req.precision().isBlank())
                    ? "SETTLEMENT" : req.precision().strip().toUpperCase(Locale.ROOT);
            if (!VALID_PRECISIONS.contains(precision)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid precision: " + precision);
            }

            jdbc.update("""
                    INSERT INTO signal_location
                      (signal_id, analysis_run_id, place_id, surface_form, role, precision, geolocation_method, confidence)
                    VALUES (:signalId, :runId, :placeId, :surfaceForm, :role, :precision, 'ANALYST_VERIFIED', 100)
                    ON CONFLICT (analysis_run_id, place_id, role, surface_form) DO NOTHING
                    """, new MapSqlParameterSource()
                    .addValue("signalId", mention.signalId())
                    .addValue("runId", mention.analysisRunId())
                    .addValue("placeId", req.placeId())
                    .addValue("surfaceForm", mention.surfaceForm())
                    .addValue("role", role)
                    .addValue("precision", precision));

            jdbc.update("""
                    UPDATE unresolved_mention
                    SET status = 'RESOLVED', resolved_place_id = :placeId
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("placeId", req.placeId())
                    .addValue("id", mentionId));
        }

        return findMentionById(mentionId);
    }

    @Transactional
    public UnresolvedMentionItem rejectMention(Long mentionId) {
        UnresolvedMentionItem mention = findMentionById(mentionId);
        if (!"PENDING".equals(mention.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mention is already " + mention.status());
        }
        jdbc.update("UPDATE unresolved_mention SET status = 'REJECTED' WHERE id = :id",
                new MapSqlParameterSource("id", mentionId));
        return findMentionById(mentionId);
    }

    @Transactional
    public MergeEntityResponse mergeEntity(Long sourceId, MergeEntityRequest req) {
        if (req == null || req.targetEntityId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetEntityId is required");
        }
        if (sourceId.equals(req.targetEntityId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot merge an entity into itself");
        }
        Long sourceExists = jdbc.queryForObject("SELECT COUNT(*) FROM entity WHERE id = :id",
                new MapSqlParameterSource("id", sourceId), Long.class);
        if (sourceExists == null || sourceExists == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Source entity not found: " + sourceId);
        }

        Long canonicalTarget = resolveCanonicalEntityId(req.targetEntityId());
        if (canonicalTarget.equals(sourceId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Merge would create a cycle");
        }

        // Check if target is already a descendant of source
        Boolean createsCycle = jdbc.queryForObject("""
                WITH RECURSIVE descendants(id) AS (
                  SELECT id FROM entity WHERE id = :sourceId
                  UNION ALL
                  SELECT e.id FROM entity e JOIN descendants d ON e.merged_into_id = d.id
                )
                SELECT EXISTS (SELECT 1 FROM descendants WHERE id = :targetId)
                """, new MapSqlParameterSource()
                .addValue("sourceId", sourceId)
                .addValue("targetId", canonicalTarget), Boolean.class);
        if (Boolean.TRUE.equals(createsCycle)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Merge would create a cycle");
        }

        jdbc.update("UPDATE entity SET merged_into_id = :targetId WHERE id = :sourceId",
                new MapSqlParameterSource()
                        .addValue("targetId", canonicalTarget)
                        .addValue("sourceId", sourceId));

        return new MergeEntityResponse(sourceId, canonicalTarget);
    }

    @Transactional(readOnly = true)
    public List<ChannelItem> listChannels() {
        return jdbc.query("""
                SELECT id, telegram_channel_id, username, title, language, country_code,
                       affiliation, reliability_grade, active, last_scraped_message_id, notes,
                       created_at, updated_at
                FROM source_channel
                ORDER BY id ASC
                """, Map.of(), (rs, rowNum) -> mapChannel(rs));
    }

    @Transactional
    public ChannelItem createChannel(CreateChannelRequest req) {
        if (req == null || req.telegramChannelId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "telegramChannelId is required");
        }
        String affiliation = (req.affiliation() == null || req.affiliation().isBlank())
                ? "UNKNOWN" : req.affiliation().strip().toUpperCase(Locale.ROOT);
        if (!VALID_AFFILIATIONS.contains(affiliation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid affiliation: " + affiliation);
        }
        String grade = (req.reliabilityGrade() == null || req.reliabilityGrade().isBlank())
                ? "F" : req.reliabilityGrade().strip().toUpperCase(Locale.ROOT);
        if (!VALID_GRADES.contains(grade)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reliabilityGrade: " + grade);
        }
        String country = (req.countryCode() == null || req.countryCode().isBlank())
                ? null : req.countryCode().strip().toUpperCase(Locale.ROOT);
        if (country != null && country.length() != 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "countryCode must be 2 characters");
        }

        try {
            Long id = jdbc.queryForObject("""
                    INSERT INTO source_channel
                      (telegram_channel_id, username, title, language, country_code, affiliation, reliability_grade, notes)
                    VALUES (:tgId, :username, :title, :lang, :country, :affiliation, :grade, :notes)
                    RETURNING id
                    """, new MapSqlParameterSource()
                    .addValue("tgId", req.telegramChannelId())
                    .addValue("username", trimToNull(req.username()))
                    .addValue("title", trimToNull(req.title()))
                    .addValue("lang", trimToNull(req.language()))
                    .addValue("country", country)
                    .addValue("affiliation", affiliation)
                    .addValue("grade", grade)
                    .addValue("notes", trimToNull(req.notes())), Long.class);
            return findChannelById(id);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel already exists or violates constraint");
        }
    }

    @Transactional
    public ChannelItem updateChannel(Long channelId, UpdateChannelRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        ChannelItem existing = findChannelById(channelId);
        boolean active = req.active() != null ? req.active() : existing.active();
        String grade = existing.reliabilityGrade();
        if (req.reliabilityGrade() != null && !req.reliabilityGrade().isBlank()) {
            grade = req.reliabilityGrade().strip().toUpperCase(Locale.ROOT);
            if (!VALID_GRADES.contains(grade)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reliabilityGrade: " + grade);
            }
        }
        String affiliation = existing.affiliation();
        if (req.affiliation() != null && !req.affiliation().isBlank()) {
            affiliation = req.affiliation().strip().toUpperCase(Locale.ROOT);
            if (!VALID_AFFILIATIONS.contains(affiliation)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid affiliation: " + affiliation);
            }
        }
        String title = req.title() != null ? trimToNull(req.title()) : existing.title();
        String notes = req.notes() != null ? trimToNull(req.notes()) : existing.notes();

        jdbc.update("""
                UPDATE source_channel
                SET active = :active,
                    reliability_grade = :grade,
                    affiliation = :affiliation,
                    title = :title,
                    notes = :notes,
                    updated_at = now()
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("active", active)
                .addValue("grade", grade)
                .addValue("affiliation", affiliation)
                .addValue("title", title)
                .addValue("notes", notes)
                .addValue("id", channelId));
        return findChannelById(channelId);
    }

    private Long resolveCanonicalEntityId(Long entityId) {
        List<Long> roots = jdbc.queryForList("""
                WITH RECURSIVE upward(id, merged_into_id) AS (
                  SELECT id, merged_into_id FROM entity WHERE id = :id
                  UNION ALL
                  SELECT e.id, e.merged_into_id FROM upward u JOIN entity e ON e.id = u.merged_into_id
                )
                SELECT id FROM upward WHERE merged_into_id IS NULL LIMIT 1
                """, new MapSqlParameterSource("id", entityId), Long.class);
        if (roots.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Entity not found: " + entityId);
        }
        return roots.get(0);
    }

    private UnresolvedMentionItem findMentionById(Long id) {
        List<UnresolvedMentionItem> list = jdbc.query("""
                SELECT id, signal_id, analysis_run_id, mention_kind, surface_form, role, type_hint,
                       candidates::text AS candidates_json, status, resolved_entity_id, resolved_place_id, created_at
                FROM unresolved_mention
                WHERE id = :id
                """, new MapSqlParameterSource("id", id), (rs, rowNum) -> mapMention(rs));
        if (list.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unresolved mention not found: " + id);
        }
        return list.get(0);
    }

    private ChannelItem findChannelById(Long id) {
        List<ChannelItem> list = jdbc.query("""
                SELECT id, telegram_channel_id, username, title, language, country_code,
                       affiliation, reliability_grade, active, last_scraped_message_id, notes,
                       created_at, updated_at
                FROM source_channel
                WHERE id = :id
                """, new MapSqlParameterSource("id", id), (rs, rowNum) -> mapChannel(rs));
        if (list.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Channel not found: " + id);
        }
        return list.get(0);
    }

    private UnresolvedMentionItem mapMention(ResultSet rs) throws SQLException {
        List<CandidateItem> candidates = List.of();
        String rawCandidates = rs.getString("candidates_json");
        if (rawCandidates != null && !rawCandidates.isBlank()) {
            try {
                candidates = objectMapper.readValue(rawCandidates, new TypeReference<>() {});
            } catch (Exception ignored) {
                candidates = List.of();
            }
        }
        return new UnresolvedMentionItem(
                rs.getLong("id"),
                rs.getLong("signal_id"),
                rs.getLong("analysis_run_id"),
                rs.getString("mention_kind"),
                rs.getString("surface_form"),
                rs.getString("role"),
                rs.getString("type_hint"),
                candidates,
                rs.getString("status"),
                getLong(rs, "resolved_entity_id"),
                getLong(rs, "resolved_place_id"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static ChannelItem mapChannel(ResultSet rs) throws SQLException {
        return new ChannelItem(
                rs.getLong("id"),
                rs.getLong("telegram_channel_id"),
                rs.getString("username"),
                rs.getString("title"),
                rs.getString("language"),
                trimNullable(rs.getString("country_code")),
                rs.getString("affiliation"),
                trimNullable(rs.getString("reliability_grade")),
                rs.getBoolean("active"),
                getLong(rs, "last_scraped_message_id"),
                rs.getString("notes"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static Long getLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String trimNullable(String s) {
        return s == null ? null : s.strip();
    }

    private static String trimToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.strip();
    }
}
