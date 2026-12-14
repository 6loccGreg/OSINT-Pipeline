package com.intelligence.normalization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intelligence.domain.ClaimEvidence.SourceStance;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.repository.LlmAnalysisRunRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class ClaimNormalizationService {
    private final LlmAnalysisRunRepository runRepository;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public ClaimNormalizationService(LlmAnalysisRunRepository runRepository,
                                     JdbcTemplate jdbcTemplate,
                                     ObjectMapper objectMapper) {
        this.runRepository = runRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public int normalizeClaims(Long analysisRunId) {
        if (analysisRunId == null) {
            throw new IllegalArgumentException("analysisRunId is required");
        }
        LlmAnalysisRun run = runRepository.findById(analysisRunId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run does not exist: " + analysisRunId));
        if (!"SUCCEEDED".equals(run.getStatus())) {
            throw new IllegalArgumentException("Only SUCCEEDED analysis runs can normalize claims: " + analysisRunId);
        }

        List<Long> previouslyAffectedClaimIds = jdbcTemplate.queryForList(
                "SELECT DISTINCT claim_id FROM claim_evidence WHERE analysis_run_id = ?",
                Long.class,
                analysisRunId);
        jdbcTemplate.update("DELETE FROM claim_evidence WHERE analysis_run_id = ?", analysisRunId);

        JsonNode output = parseOutput(run.getOutput(), analysisRunId);
        JsonNode claimsNode = output.get("claims");
        Set<Long> touchedClaimIds = new LinkedHashSet<>(previouslyAffectedClaimIds);
        int evidenceInserted = 0;

        if (claimsNode != null && claimsNode.isArray()) {
            for (JsonNode claimNode : claimsNode) {
                String text = optionalText(claimNode, "text");
                String stanceRaw = optionalText(claimNode, "source_stance");
                if (text == null || text.isBlank() || stanceRaw == null || stanceRaw.isBlank()) {
                    continue;
                }
                SourceStance stance = SourceStance.valueOf(stanceRaw.strip().toUpperCase(Locale.ROOT));
                String attributedTo = optionalText(claimNode, "attributed_to");

                String normalized = normalizeClaimText(text);
                if (normalized.isEmpty()) {
                    continue;
                }
                String hash = sha256(normalized);
                Long claimId = upsertClaim(text.strip(), hash);
                touchedClaimIds.add(claimId);

                int rows = jdbcTemplate.update("""
                        INSERT INTO claim_evidence
                          (claim_id, signal_id, analysis_run_id, source_stance, attributed_to, extracted_text)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (analysis_run_id, claim_id, source_stance) DO NOTHING
                        """, claimId, run.getSignalId(), analysisRunId, stance.name(), attributedTo, text.strip());
                evidenceInserted += rows;
            }
        }

        for (Long claimId : touchedClaimIds) {
            recomputeClaimDerivedState(claimId);
        }

        return evidenceInserted;
    }

    private Long upsertClaim(String canonicalText, String normalizedHash) {
        jdbcTemplate.update("""
                INSERT INTO claim (canonical_text, normalized_hash)
                VALUES (?, ?)
                ON CONFLICT (normalized_hash) DO NOTHING
                """, canonicalText, normalizedHash);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM claim WHERE normalized_hash = ?",
                Long.class,
                normalizedHash);
    }

    public void recomputeClaimDerivedState(Long claimId) {
        jdbcTemplate.query("""
                SELECT COUNT(DISTINCT CASE WHEN ce.source_stance IN ('ASSERTS','REPORTS_OTHERS') THEN s.source_channel_id END) AS support_channels,
                       COUNT(DISTINCT CASE WHEN ce.source_stance IN ('DENIES','QUESTIONS') THEN s.source_channel_id END) AS contest_channels,
                       MIN(s.message_date) AS first_seen,
                       MAX(s.message_date) AS last_seen
                FROM claim_evidence ce
                JOIN signal s ON s.id = ce.signal_id
                WHERE ce.claim_id = ?
                  AND s.current_run_id = ce.analysis_run_id
                  AND s.deleted_at IS NULL
                """, rs -> {
            int supportChannels = rs.getInt("support_channels");
            int contestChannels = rs.getInt("contest_channels");
            Timestamp firstSeen = rs.getTimestamp("first_seen");
            Timestamp lastSeen = rs.getTimestamp("last_seen");

            String derivedStatus;
            if (supportChannels > 0 && contestChannels > 0) {
                derivedStatus = "CONTESTED";
            } else if (supportChannels >= 2) {
                derivedStatus = "CORROBORATED";
            } else {
                derivedStatus = "UNVERIFIED";
            }

            if (firstSeen != null && lastSeen != null) {
                jdbcTemplate.update("""
                        UPDATE claim
                        SET status = CASE WHEN status = 'REFUTED' THEN 'REFUTED' ELSE ? END,
                            first_seen_at = ?,
                            last_seen_at = ?
                        WHERE id = ?
                        """, derivedStatus, firstSeen, lastSeen, claimId);
            } else {
                jdbcTemplate.update("""
                        UPDATE claim
                        SET status = CASE WHEN status = 'REFUTED' THEN 'REFUTED' ELSE ? END
                        WHERE id = ?
                        """, derivedStatus, claimId);
            }
        }, claimId);
    }

    public static String normalizeClaimText(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\s]", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private JsonNode parseOutput(String value, Long analysisRunId) {
        try {
            JsonNode output = objectMapper.readTree(value);
            if (output == null || !output.isObject()) {
                throw new IllegalArgumentException("Analysis output must be a JSON object for run " + analysisRunId);
            }
            return output;
        } catch (IOException e) {
            throw new IllegalArgumentException("Analysis output is not valid JSON for run " + analysisRunId, e);
        }
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
