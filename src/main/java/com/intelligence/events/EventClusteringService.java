package com.intelligence.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intelligence.domain.Event;
import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.Signal;
import com.intelligence.embedding.EmbeddingClient;
import com.intelligence.embedding.EmbeddingService;
import com.intelligence.repository.EventRepository;
import com.intelligence.repository.EventSignalRepository;
import com.intelligence.repository.LlmAnalysisRunRepository;
import com.intelligence.repository.SignalRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class EventClusteringService {
    private static final BigDecimal SELF_SIMILARITY = BigDecimal.ONE.setScale(5, RoundingMode.HALF_UP);

    private final SignalRepository signalRepository;
    private final LlmAnalysisRunRepository analysisRunRepository;
    private final EventRepository eventRepository;
    private final EventSignalRepository eventSignalRepository;
    private final EmbeddingService embeddingService;
    private final EmbeddingClient embeddingClient;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    private final double cosineThreshold;
    private final long maxSpanHours;
    private final double sharedEntityBoost;
    private final double nearbyPlaceBoost;
    private final double nearbyPlaceMeters;

    public EventClusteringService(
            SignalRepository signalRepository,
            LlmAnalysisRunRepository analysisRunRepository,
            EventRepository eventRepository,
            EventSignalRepository eventSignalRepository,
            EmbeddingService embeddingService,
            EmbeddingClient embeddingClient,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.clustering.cosine-threshold:0.82}") double cosineThreshold,
            @Value("${app.clustering.max-span-hours:48}") long maxSpanHours,
            @Value("${app.clustering.shared-entity-boost:0.05}") double sharedEntityBoost,
            @Value("${app.clustering.nearby-place-boost:0.05}") double nearbyPlaceBoost,
            @Value("${app.clustering.nearby-place-meters:25000}") double nearbyPlaceMeters) {
        this.signalRepository = signalRepository;
        this.analysisRunRepository = analysisRunRepository;
        this.eventRepository = eventRepository;
        this.eventSignalRepository = eventSignalRepository;
        this.embeddingService = embeddingService;
        this.embeddingClient = embeddingClient;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.cosineThreshold = cosineThreshold;
        this.maxSpanHours = maxSpanHours;
        this.sharedEntityBoost = sharedEntityBoost;
        this.nearbyPlaceBoost = nearbyPlaceBoost;
        this.nearbyPlaceMeters = nearbyPlaceMeters;
    }

    @Transactional
    public ClusteringResult clusterAllEligibleSignals() {
        List<Long> orderedSignalIds = jdbcTemplate.queryForList("""
                SELECT id
                FROM signal
                WHERE deleted_at IS NULL
                ORDER BY message_date ASC, id ASC
                """, Long.class);
        return clusterOrderedSignals(orderedSignalIds);
    }

    @Transactional
    public ClusteringResult clusterSignals(Collection<Long> signalIds) {
        if (signalIds == null || signalIds.isEmpty()) {
            return new ClusteringResult(0, 0, 0, 0);
        }
        Set<Long> uniqueIds = new HashSet<>(signalIds);
        List<Signal> signals = signalRepository.findAllById(uniqueIds).stream()
                .filter(s -> s.getDeletedAt() == null)
                .sorted(Comparator.comparing(Signal::getMessageDate).thenComparing(Signal::getId))
                .toList();
        return clusterOrderedSignals(signals.stream().map(Signal::getId).toList());
    }

    private ClusteringResult clusterOrderedSignals(List<Long> orderedSignalIds) {
        int signalsProcessed = 0;
        int signalsSkipped = 0;
        int eventsCreated = 0;
        int signalsLinked = 0;
        Set<Long> touchedEventIds = new LinkedHashSet<>();

        String modelName = embeddingClient.getModelName();
        Duration maxSpan = Duration.ofHours(maxSpanHours);

        for (Long signalId : orderedSignalIds) {
            Signal signal = signalRepository.findById(signalId).orElse(null);
            if (signal == null || signal.getDeletedAt() != null) {
                signalsSkipped++;
                continue;
            }

            EmbeddingService.EmbeddingResult embeddingResult = embeddingService.embedSignal(signal);
            if (embeddingResult == EmbeddingService.EmbeddingResult.SKIPPED_DELETED
                    || embeddingResult == EmbeddingService.EmbeddingResult.SKIPPED_EMPTY) {
                signalsSkipped++;
                continue;
            }

            signalsProcessed++;
            Optional<Long> existingEventId = eventSignalRepository
                    .findFirstBySignalIdOrderByEventIdAsc(signal.getId())
                    .map(es -> es.getEventId());
            if (existingEventId.isPresent()) {
                touchedEventIds.add(existingEventId.get());
                continue;
            }

            Optional<CandidateMatch> bestCandidate = findBestCandidateEvent(signal, modelName, maxSpan);
            if (bestCandidate.isPresent()) {
                CandidateMatch match = bestCandidate.get();
                BigDecimal rawCosine = toSimilarityScore(match.bestCosine());
                insertEventSignal(match.eventId(), signal.getId(), rawCosine);
                refreshEventDerivedData(match.eventId());
                touchedEventIds.add(match.eventId());
                signalsLinked++;
            } else {
                Long newEventId = createEventForSignal(signal);
                insertEventSignal(newEventId, signal.getId(), SELF_SIMILARITY);
                refreshEventDerivedData(newEventId);
                touchedEventIds.add(newEventId);
                eventsCreated++;
                signalsLinked++;
            }
        }

        for (Long eventId : touchedEventIds) {
            refreshEventDerivedData(eventId);
        }

        return new ClusteringResult(signalsProcessed, signalsSkipped, eventsCreated, signalsLinked);
    }

    private Optional<CandidateMatch> findBestCandidateEvent(Signal signal, String modelName, Duration maxSpan) {
        List<Event> activeEvents = eventRepository.findByStatusOrderByIdAsc(Event.Status.ACTIVE);
        if (activeEvents.isEmpty()) {
            return Optional.empty();
        }

        CandidateMatch best = null;
        Instant signalDate = signal.getMessageDate();

        for (Event event : activeEvents) {
            Instant candidateStart = event.getStartAt().isBefore(signalDate) ? event.getStartAt() : signalDate;
            Instant currentEnd = event.getEndAt() != null ? event.getEndAt() : event.getStartAt();
            Instant candidateEnd = currentEnd.isAfter(signalDate) ? currentEnd : signalDate;
            if (Duration.between(candidateStart, candidateEnd).compareTo(maxSpan) > 0) {
                continue;
            }

            Double bestCosine = queryBestCosineSimilarity(signal.getId(), event.getId(), modelName);
            if (bestCosine == null || bestCosine < cosineThreshold) {
                continue;
            }

            double boostedScore = bestCosine;
            if (hasSharedCurrentRunEntity(signal, event.getId())) {
                boostedScore += sharedEntityBoost;
            }
            if (event.getPrimaryPlaceId() != null && hasNearbyResolvedPlace(signal, event.getPrimaryPlaceId())) {
                boostedScore += nearbyPlaceBoost;
            }

            CandidateMatch candidate = new CandidateMatch(event.getId(), bestCosine, boostedScore);
            if (best == null || isBetterCandidate(candidate, best)) {
                best = candidate;
            }
        }

        return Optional.ofNullable(best);
    }

    private static boolean isBetterCandidate(CandidateMatch candidate, CandidateMatch currentBest) {
        int scoreCmp = Double.compare(candidate.boostedScore(), currentBest.boostedScore());
        if (scoreCmp != 0) {
            return scoreCmp > 0;
        }
        return candidate.eventId() < currentBest.eventId();
    }

    private Double queryBestCosineSimilarity(Long signalId, Long eventId, String modelName) {
        return jdbcTemplate.queryForObject("""
                SELECT MAX(1.0 - (se_s.embedding <=> se_m.embedding))
                FROM event_signal es
                JOIN signal_embedding se_m
                  ON se_m.signal_id = es.signal_id AND se_m.model_name = ?
                JOIN signal_embedding se_s
                  ON se_s.signal_id = ? AND se_s.model_name = ?
                WHERE es.event_id = ?
                """, Double.class, modelName, signalId, modelName, eventId);
    }

    private boolean hasSharedCurrentRunEntity(Signal signal, Long eventId) {
        if (signal.getCurrentRunId() == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                  SELECT 1
                  FROM signal_entity se_sig
                  JOIN event_signal es ON es.event_id = ?
                  JOIN signal m ON m.id = es.signal_id
                  JOIN signal_entity se_mem
                    ON se_mem.signal_id = m.id
                   AND se_mem.analysis_run_id = m.current_run_id
                   AND se_mem.entity_id = se_sig.entity_id
                  WHERE se_sig.signal_id = ?
                    AND se_sig.analysis_run_id = ?
                )
                """, Boolean.class, eventId, signal.getId(), signal.getCurrentRunId());
        return Boolean.TRUE.equals(exists);
    }

    private boolean hasNearbyResolvedPlace(Signal signal, Long eventPrimaryPlaceId) {
        if (signal.getCurrentRunId() == null || eventPrimaryPlaceId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                  SELECT 1
                  FROM signal_location sl
                  JOIN place p_sig ON p_sig.id = sl.place_id
                  JOIN place p_ev ON p_ev.id = ?
                  WHERE sl.signal_id = ?
                    AND sl.analysis_run_id = ?
                    AND p_sig.geom IS NOT NULL
                    AND p_ev.geom IS NOT NULL
                    AND ST_DWithin(p_sig.geom, p_ev.geom, ?)
                )
                """, Boolean.class, eventPrimaryPlaceId, signal.getId(), signal.getCurrentRunId(), nearbyPlaceMeters);
        return Boolean.TRUE.equals(exists);
    }

    private Long createEventForSignal(Signal signal) {
        Event event = new Event();
        String title = truncate(signal.getRawText(), 140);
        String summary = null;
        String eventType = "OTHER";

        if (signal.getCurrentRunId() != null) {
            Optional<LlmAnalysisRun> runOpt = analysisRunRepository.findById(signal.getCurrentRunId());
            if (runOpt.isPresent() && "SUCCEEDED".equals(runOpt.get().getStatus())) {
                LlmAnalysisRun run = runOpt.get();
                if (run.getHeadline() != null && !run.getHeadline().isBlank()) {
                    title = run.getHeadline();
                }
                summary = run.getSummary();
                eventType = extractEventType(run);
            }
        }
        if (title == null || title.isBlank()) {
            title = "Signal " + signal.getId();
        }

        event.setTitle(title);
        event.setSummary(summary);
        event.setEventType(eventType);
        event.setStartAt(signal.getMessageDate());
        event.setEndAt(signal.getMessageDate());
        event.setSignalCount(0);
        event.setStatus(Event.Status.ACTIVE);
        event.setUpdatedAt(Instant.now());
        Event saved = eventRepository.saveAndFlush(event);
        return saved.getId();
    }

    private String extractEventType(LlmAnalysisRun run) {
        try {
            if (run.getOutput() != null && !run.getOutput().isBlank()) {
                JsonNode root = objectMapper.readTree(run.getOutput());
                JsonNode hints = root.path("event_hints");
                if (hints.isArray() && !hints.isEmpty()) {
                    String hintType = hints.get(0).path("event_type").asText(null);
                    if (hintType != null && !hintType.isBlank()) {
                        return hintType;
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall back to category
        }
        return run.getCategory() != null && !run.getCategory().isBlank() ? run.getCategory() : "OTHER";
    }

    private void insertEventSignal(Long eventId, Long signalId, BigDecimal similarityScore) {
        jdbcTemplate.update("""
                INSERT INTO event_signal (event_id, signal_id, similarity_score)
                VALUES (?, ?, ?)
                ON CONFLICT (event_id, signal_id) DO NOTHING
                """, eventId, signalId, similarityScore);
    }

    @Transactional
    public void refreshEventDerivedData(Long eventId) {
        jdbcTemplate.query("""
                SELECT MIN(s.message_date) AS start_at,
                       MAX(s.message_date) AS end_at,
                       COUNT(*)::int AS signal_count
                FROM event_signal es
                JOIN signal s ON s.id = es.signal_id
                WHERE es.event_id = ?
                """, rs -> {
            Timestamp startTs = rs.getTimestamp("start_at");
            Timestamp endTs = rs.getTimestamp("end_at");
            int count = rs.getInt("signal_count");
            if (startTs != null) {
                Long primaryPlaceId = computePrimaryPlaceId(eventId);
                jdbcTemplate.update("""
                        UPDATE event
                        SET start_at = ?,
                            end_at = ?,
                            signal_count = ?,
                            primary_place_id = ?,
                            updated_at = now()
                        WHERE id = ?
                        """, startTs, endTs, count, primaryPlaceId, eventId);
            }
        }, eventId);

        jdbcTemplate.update("DELETE FROM event_entity WHERE event_id = ?", eventId);
        jdbcTemplate.update("""
                INSERT INTO event_entity (event_id, entity_id, mention_count)
                SELECT es.event_id, se.entity_id, COUNT(*)::int
                FROM event_signal es
                JOIN signal s ON s.id = es.signal_id
                JOIN signal_entity se
                  ON se.signal_id = s.id
                 AND se.analysis_run_id = s.current_run_id
                WHERE es.event_id = ?
                  AND s.current_run_id IS NOT NULL
                GROUP BY es.event_id, se.entity_id
                """, eventId);
    }

    private Long computePrimaryPlaceId(Long eventId) {
        List<Long> placeIds = jdbcTemplate.queryForList("""
                SELECT sl.place_id
                FROM event_signal es
                JOIN signal s ON s.id = es.signal_id
                JOIN signal_location sl
                  ON sl.signal_id = s.id
                 AND sl.analysis_run_id = s.current_run_id
                WHERE es.event_id = ?
                  AND s.current_run_id IS NOT NULL
                GROUP BY sl.place_id
                ORDER BY
                  SUM(CASE WHEN sl.role = 'EVENT_LOCATION' THEN 1 ELSE 0 END) DESC,
                  COUNT(*) DESC,
                  sl.place_id ASC
                LIMIT 1
                """, Long.class, eventId);
        return placeIds.isEmpty() ? null : placeIds.get(0);
    }

    private static BigDecimal toSimilarityScore(double rawCosine) {
        double clamped = Math.max(-1.0, Math.min(1.0, rawCosine));
        return BigDecimal.valueOf(clamped).setScale(5, RoundingMode.HALF_UP);
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return null;
        }
        String stripped = text.strip();
        return stripped.length() <= maxLen ? stripped : stripped.substring(0, maxLen);
    }

    private record CandidateMatch(Long eventId, double bestCosine, double boostedScore) {
    }

    public record ClusteringResult(int signalsProcessed, int signalsSkipped,
                                   int eventsCreated, int signalsLinked) {
    }
}
