package com.intelligence.embedding;

import com.intelligence.domain.LlmAnalysisRun;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SignalEmbedding;
import com.intelligence.repository.LlmAnalysisRunRepository;
import com.intelligence.repository.SignalEmbeddingRepository;
import com.intelligence.repository.SignalRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

@Service
public class EmbeddingService {
    private final SignalRepository signalRepository;
    private final LlmAnalysisRunRepository analysisRunRepository;
    private final SignalEmbeddingRepository signalEmbeddingRepository;
    private final EmbeddingClient embeddingClient;
    private final JdbcTemplate jdbcTemplate;

    public EmbeddingService(SignalRepository signalRepository,
                            LlmAnalysisRunRepository analysisRunRepository,
                            SignalEmbeddingRepository signalEmbeddingRepository,
                            EmbeddingClient embeddingClient,
                            JdbcTemplate jdbcTemplate) {
        this.signalRepository = signalRepository;
        this.analysisRunRepository = analysisRunRepository;
        this.signalEmbeddingRepository = signalEmbeddingRepository;
        this.embeddingClient = embeddingClient;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public EmbeddingResult embedSignal(Long signalId) {
        Signal signal = signalRepository.findById(signalId)
                .orElseThrow(() -> new IllegalArgumentException("Signal does not exist: " + signalId));
        return embedSignal(signal);
    }

    @Transactional
    public EmbeddingResult embedSignal(Signal signal) {
        if (signal.getDeletedAt() != null) {
            return EmbeddingResult.SKIPPED_DELETED;
        }
        String normalizedText = normalizedSourceText(signal);
        if (normalizedText.isEmpty()) {
            return EmbeddingResult.SKIPPED_EMPTY;
        }

        String modelName = embeddingClient.getModelName();
        String contentHash = sha256(normalizedText);
        Optional<SignalEmbedding> existing = signalEmbeddingRepository
                .findBySignalIdAndModelName(signal.getId(), modelName);
        if (existing.isPresent() && contentHash.equals(existing.get().getContentHash())) {
            return EmbeddingResult.UNCHANGED;
        }

        float[] vector = embeddingClient.embed(normalizedText);
        if (vector == null || vector.length != EmbeddingClient.DIMENSIONS) {
            throw new IllegalStateException("Embedding client must return exactly "
                    + EmbeddingClient.DIMENSIONS + " dimensions");
        }

        jdbcTemplate.update("""
                INSERT INTO signal_embedding
                  (signal_id, model_name, dimensions, embedding, content_hash, created_at)
                VALUES (?, ?, ?, CAST(? AS vector), ?, now())
                ON CONFLICT (signal_id, model_name)
                DO UPDATE SET
                  dimensions = EXCLUDED.dimensions,
                  embedding = EXCLUDED.embedding,
                  content_hash = EXCLUDED.content_hash,
                  created_at = now()
                """, signal.getId(), modelName, EmbeddingClient.DIMENSIONS, formatVector(vector), contentHash);
        return existing.isPresent() ? EmbeddingResult.REFRESHED : EmbeddingResult.CREATED;
    }

    public String normalizedSourceText(Signal signal) {
        if (signal == null || signal.getDeletedAt() != null) {
            return "";
        }
        StringBuilder combined = new StringBuilder();
        if (signal.getCurrentRunId() != null) {
            Optional<LlmAnalysisRun> run = analysisRunRepository.findById(signal.getCurrentRunId());
            if (run.isPresent() && "SUCCEEDED".equals(run.get().getStatus())) {
                appendNonBlank(combined, run.get().getHeadline());
                appendNonBlank(combined, run.get().getSummary());
            }
        }
        appendNonBlank(combined, signal.getRawText());
        return normalize(combined.toString());
    }

    public static String normalize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll("(?U)\\s+", " ")
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public static String formatVector(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    private static void appendNonBlank(StringBuilder sb, String part) {
        if (part != null && !part.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(part);
        }
    }

    public enum EmbeddingResult {
        CREATED,
        REFRESHED,
        UNCHANGED,
        SKIPPED_DELETED,
        SKIPPED_EMPTY
    }
}
