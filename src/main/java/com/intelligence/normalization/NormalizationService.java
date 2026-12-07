package com.intelligence.normalization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.domain.EntityRecord;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.NormalizationTypes.EntityRole;
import com.intelligence.domain.NormalizationTypes.LocationRole;
import com.intelligence.domain.NormalizationTypes.MentionKind;
import com.intelligence.domain.NormalizationTypes.Precision;
import com.intelligence.repository.LlmAnalysisRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Locale;

@Service
public class NormalizationService {
    private static final Logger logger = LoggerFactory.getLogger(NormalizationService.class);

    private final LlmAnalysisRunRepository runRepository;
    private final EntityResolver entityResolver;
    private final PlaceResolver placeResolver;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public NormalizationService(LlmAnalysisRunRepository runRepository,
                                EntityResolver entityResolver,
                                PlaceResolver placeResolver,
                                JdbcTemplate jdbcTemplate,
                                ObjectMapper objectMapper) {
        this.runRepository = runRepository;
        this.entityResolver = entityResolver;
        this.placeResolver = placeResolver;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public NormalizationResult normalize(Long analysisRunId) {
        if (analysisRunId == null) {
            throw new IllegalArgumentException("analysisRunId is required");
        }
        LlmAnalysisRun run = runRepository.findById(analysisRunId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run does not exist: " + analysisRunId));
        if (!"SUCCEEDED".equals(run.getStatus())) {
            throw new IllegalArgumentException("Only successful analysis runs can be normalized: " + analysisRunId);
        }

        JsonNode output = parseOutput(run.getOutput(), analysisRunId);
        long signalId = run.getSignalId();
        deleteForRun("signal_entity", analysisRunId);
        deleteForRun("signal_location", analysisRunId);
        deleteForRun("unresolved_mention", analysisRunId);

        int resolvedEntities = 0;
        int unresolvedEntities = 0;
        int resolvedLocations = 0;
        int unresolvedLocations = 0;
        for (JsonNode mention : requiredArray(output, "entity_mentions", analysisRunId)) {
            String surfaceForm = requiredText(mention, "surface_form", analysisRunId);
            EntityRole role = enumValue(EntityRole.class, requiredText(mention, "role", analysisRunId),
                    "entity role", analysisRunId);
            EntityResolver.Resolution resolution = entityResolver.resolve(surfaceForm);
            if (resolution.isResolved()) {
                insertSignalEntity(run, signalId, mention, surfaceForm, role, resolution);
                resolvedEntities++;
            } else if (resolution.isUnresolved()) {
                insertUnresolvedEntity(run, signalId, mention, surfaceForm, role, resolution);
                unresolvedEntities++;
            } else {
                logger.info("Entity mention below resolution threshold; runId={}, surfaceForm={}",
                        analysisRunId, surfaceForm);
            }
        }

        for (JsonNode mention : requiredArray(output, "location_mentions", analysisRunId)) {
            String surfaceForm = requiredText(mention, "surface_form", analysisRunId);
            LocationRole role = enumValue(LocationRole.class,
                    requiredText(mention, "role", analysisRunId), "location role", analysisRunId);
            String precisionHint = optionalText(mention, "precision_hint");
            String countryHint = optionalText(mention, "country_hint");
            PlaceResolver.Resolution resolution = placeResolver.resolve(surfaceForm, countryHint);
            if (resolution.isResolved()) {
                Precision precision = PlaceResolver.precisionFor(
                        precisionHint, resolution.place().getPlaceType(), resolution.pointFeature());
                insertSignalLocation(run, signalId, surfaceForm, role, precision,
                        resolution.place().getId());
                resolvedLocations++;
            } else {
                insertUnresolvedLocation(run, signalId, mention, surfaceForm, role, resolution);
                unresolvedLocations++;
            }
        }

        return new NormalizationResult(resolvedEntities, unresolvedEntities,
                resolvedLocations, unresolvedLocations);
    }

    private void deleteForRun(String table, Long analysisRunId) {
        jdbcTemplate.update("DELETE FROM " + table + " WHERE analysis_run_id = ?", analysisRunId);
    }

    private void insertSignalEntity(LlmAnalysisRun run, long signalId, JsonNode mention,
                                    String surfaceForm, EntityRole role,
                                    EntityResolver.Resolution resolution) {
        EntityRecord entity = resolution.entity();
        Short sentiment = optionalShort(mention, "sentiment");
        jdbcTemplate.update("""
                INSERT INTO signal_entity
                  (signal_id, analysis_run_id, entity_id, surface_form, role,
                   sentiment_score, resolution_confidence, resolution_method)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, signalId, run.getId(), entity.getId(), surfaceForm, role.name(),
                sentiment, resolution.confidence(), resolution.method());
    }

    private void insertUnresolvedEntity(LlmAnalysisRun run, long signalId, JsonNode mention,
                                        String surfaceForm, EntityRole role,
                                        EntityResolver.Resolution resolution) {
        jdbcTemplate.update("""
                INSERT INTO unresolved_mention
                  (signal_id, analysis_run_id, mention_kind, surface_form, role,
                   type_hint, candidates, status)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), 'PENDING')
                """, signalId, run.getId(), MentionKind.ENTITY.name(), surfaceForm, role.name(),
                optionalText(mention, "type"), writeCandidates(resolution.candidates()));
    }

    private void insertSignalLocation(LlmAnalysisRun run, long signalId, String surfaceForm,
                                      LocationRole role, Precision precision, Long placeId) {
        jdbcTemplate.update("""
                INSERT INTO signal_location
                  (signal_id, analysis_run_id, place_id, surface_form, role,
                   precision, geolocation_method, confidence)
                VALUES (?, ?, ?, ?, ?, ?, 'GAZETTEER', ?)
                """, signalId, run.getId(), placeId, surfaceForm, role.name(), precision.name(),
                run.getConfidenceScore());
    }

    private void insertUnresolvedLocation(LlmAnalysisRun run, long signalId, JsonNode mention,
                                          String surfaceForm, LocationRole role,
                                          PlaceResolver.Resolution resolution) {
        jdbcTemplate.update("""
                INSERT INTO unresolved_mention
                  (signal_id, analysis_run_id, mention_kind, surface_form, role,
                   type_hint, candidates, status)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), 'PENDING')
                """, signalId, run.getId(), MentionKind.LOCATION.name(), surfaceForm, role.name(),
                optionalText(mention, "precision_hint"), writeCandidates(resolution.candidates()));
    }

    private String writeCandidates(java.util.List<? extends Object> candidates) {
        ArrayNode result = objectMapper.createArrayNode();
        for (Object candidate : candidates) {
            ObjectNode node = result.addObject();
            if (candidate instanceof EntityResolver.Candidate entity) {
                node.put("id", entity.id());
                node.put("name", entity.name());
                node.put("score", entity.score());
            } else if (candidate instanceof PlaceResolver.Candidate place) {
                node.put("id", place.id());
                node.put("name", place.name());
                node.put("score", place.score());
            } else {
                throw new IllegalArgumentException("Unsupported unresolved candidate type");
            }
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialize mention candidates", e);
        }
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

    private static JsonNode requiredArray(JsonNode node, String field, Long analysisRunId) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException("Analysis output field '" + field
                    + "' must be an array for run " + analysisRunId);
        }
        return value;
    }

    private static String requiredText(JsonNode node, String field, Long analysisRunId) {
        String value = optionalText(node, field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Analysis output field '" + field
                    + "' must be non-empty text for run " + analysisRunId);
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static Short optionalShort(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            return null;
        }
        int number = value.intValue();
        if (number < Short.MIN_VALUE || number > Short.MAX_VALUE) {
            return null;
        }
        return (short) number;
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value, String label,
                                                    Long analysisRunId) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid " + label + " '" + value
                    + "' in analysis run " + analysisRunId, e);
        }
    }

    public record NormalizationResult(int resolvedEntities, int unresolvedEntities,
                                      int resolvedLocations, int unresolvedLocations) {}
}
