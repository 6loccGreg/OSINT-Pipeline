package com.intelligence.api;

import com.intelligence.api.ApiDtos.PageResponse;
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
import java.util.Optional;
import java.util.Set;

@Service
public class ClaimApiService {
    private static final Set<String> VALID_CREDIBILITY = Set.of("1", "2", "3", "4", "5", "6");
    private static final Set<String> VALID_STATUS = Set.of("UNVERIFIED", "CORROBORATED", "CONTESTED", "REFUTED");

    private final NamedParameterJdbcTemplate jdbc;

    public ClaimApiService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ClaimSummary(
            Long id,
            String canonicalText,
            String credibilityGrade,
            String status,
            Instant firstSeenAt,
            Instant lastSeenAt,
            int evidenceCount,
            int supportCount,
            int contestCount,
            int distinctChannels
    ) {
    }

    public record ClaimEvidenceItem(
            Long id,
            Long signalId,
            String headline,
            Instant messageDate,
            String channelTitle,
            String channelUsername,
            String channelReliabilityGrade,
            String sourceStance,
            String attributedTo,
            String extractedText
    ) {
    }

    public record ClaimDetail(
            ClaimSummary claim,
            List<ClaimEvidenceItem> evidence
    ) {
    }

    public record UpdateClaimRequest(String credibilityGrade, String status) {
    }

    @Transactional(readOnly = true)
    public PageResponse<ClaimSummary> listClaims(
            String status, String credibilityGrade, String q, Integer limitParam, Integer offsetParam) {
        int limit = limitParam == null ? 50 : Math.max(1, Math.min(200, limitParam));
        int offset = offsetParam == null ? 0 : Math.max(0, offsetParam);

        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> clauses = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            clauses.add("c.status = :status");
            params.addValue("status", status.strip().toUpperCase(Locale.ROOT));
        }
        if (credibilityGrade != null && !credibilityGrade.isBlank()) {
            clauses.add("c.credibility_grade = :cred");
            params.addValue("cred", credibilityGrade.strip());
        }
        if (q != null && !q.isBlank()) {
            clauses.add("c.canonical_text ILIKE :q");
            params.addValue("q", "%" + q.strip() + "%");
        }
        String where = clauses.isEmpty() ? " " : " WHERE " + String.join(" AND ", clauses) + " ";

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM claim c " + where, params, Long.class);
        params.addValue("limit", limit).addValue("offset", offset);

        List<ClaimSummary> items = jdbc.query("""
                SELECT c.id, c.canonical_text, c.credibility_grade, c.status, c.first_seen_at, c.last_seen_at,
                       COUNT(ce.id)::int AS evidence_count,
                       COUNT(CASE WHEN ce.source_stance IN ('ASSERTS','REPORTS_OTHERS') THEN 1 END)::int AS support_count,
                       COUNT(CASE WHEN ce.source_stance IN ('DENIES','QUESTIONS') THEN 1 END)::int AS contest_count,
                       COUNT(DISTINCT s.source_channel_id)::int AS distinct_channels
                FROM claim c
                LEFT JOIN claim_evidence ce ON ce.claim_id = c.id
                LEFT JOIN signal s ON s.id = ce.signal_id AND s.current_run_id = ce.analysis_run_id AND s.deleted_at IS NULL
                """ + where + """
                GROUP BY c.id
                ORDER BY c.last_seen_at DESC, c.id DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, rowNum) -> mapClaimSummary(rs));

        return new PageResponse<>(items, total == null ? 0L : total, limit, offset);
    }

    @Transactional(readOnly = true)
    public Optional<ClaimDetail> getClaimDetail(Long claimId) {
        MapSqlParameterSource params = new MapSqlParameterSource("claimId", claimId);
        List<ClaimSummary> found = jdbc.query("""
                SELECT c.id, c.canonical_text, c.credibility_grade, c.status, c.first_seen_at, c.last_seen_at,
                       COUNT(ce.id)::int AS evidence_count,
                       COUNT(CASE WHEN ce.source_stance IN ('ASSERTS','REPORTS_OTHERS') THEN 1 END)::int AS support_count,
                       COUNT(CASE WHEN ce.source_stance IN ('DENIES','QUESTIONS') THEN 1 END)::int AS contest_count,
                       COUNT(DISTINCT s.source_channel_id)::int AS distinct_channels
                FROM claim c
                LEFT JOIN claim_evidence ce ON ce.claim_id = c.id
                LEFT JOIN signal s ON s.id = ce.signal_id AND s.current_run_id = ce.analysis_run_id AND s.deleted_at IS NULL
                WHERE c.id = :claimId
                GROUP BY c.id
                """, params, (rs, rowNum) -> mapClaimSummary(rs));
        if (found.isEmpty()) {
            return Optional.empty();
        }

        List<ClaimEvidenceItem> evidence = jdbc.query("""
                SELECT ce.id, ce.signal_id, r.headline, s.message_date,
                       sc.title AS channel_title, sc.username AS channel_username,
                       sc.reliability_grade, ce.source_stance, ce.attributed_to, ce.extracted_text
                FROM claim_evidence ce
                JOIN signal s ON s.id = ce.signal_id
                JOIN source_channel sc ON sc.id = s.source_channel_id
                LEFT JOIN llm_analysis_run r ON r.id = ce.analysis_run_id
                WHERE ce.claim_id = :claimId
                  AND s.current_run_id = ce.analysis_run_id
                  AND s.deleted_at IS NULL
                ORDER BY s.message_date DESC, ce.id DESC
                """, params, (rs, rowNum) -> new ClaimEvidenceItem(
                rs.getLong("id"),
                rs.getLong("signal_id"),
                rs.getString("headline"),
                toInstant(rs.getTimestamp("message_date")),
                rs.getString("channel_title"),
                rs.getString("channel_username"),
                trimNullable(rs.getString("reliability_grade")),
                rs.getString("source_stance"),
                rs.getString("attributed_to"),
                rs.getString("extracted_text")
        ));

        return Optional.of(new ClaimDetail(found.get(0), evidence));
    }

    @Transactional
    public ClaimDetail updateClaim(Long claimId, UpdateClaimRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        ClaimDetail existing = getClaimDetail(claimId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Claim not found: " + claimId));

        String cred = existing.claim().credibilityGrade();
        if (req.credibilityGrade() != null && !req.credibilityGrade().isBlank()) {
            cred = req.credibilityGrade().strip();
            if (!VALID_CREDIBILITY.contains(cred)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid credibilityGrade (must be 1-6): " + cred);
            }
        }
        String status = existing.claim().status();
        if (req.status() != null && !req.status().isBlank()) {
            status = req.status().strip().toUpperCase(Locale.ROOT);
            if (!VALID_STATUS.contains(status)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status: " + status);
            }
        }

        jdbc.update("""
                UPDATE claim
                SET credibility_grade = :cred,
                    status = :status
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("cred", cred)
                .addValue("status", status)
                .addValue("id", claimId));

        return getClaimDetail(claimId).orElseThrow();
    }

    private static ClaimSummary mapClaimSummary(ResultSet rs) throws SQLException {
        return new ClaimSummary(
                rs.getLong("id"),
                rs.getString("canonical_text"),
                trimNullable(rs.getString("credibility_grade")),
                rs.getString("status"),
                toInstant(rs.getTimestamp("first_seen_at")),
                toInstant(rs.getTimestamp("last_seen_at")),
                rs.getInt("evidence_count"),
                rs.getInt("support_count"),
                rs.getInt("contest_count"),
                rs.getInt("distinct_channels")
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String trimNullable(String value) {
        return value == null ? null : value.strip();
    }
}
