package com.intelligence.embedding;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "app.embedding.provider", havingValue = "fake", matchIfMissing = true)
public class FakeEmbeddingClient implements EmbeddingClient {
    public static final String MODEL_NAME = "fake-embedding-768";

    private final Map<String, float[]> overrides = new ConcurrentHashMap<>();

    @Override
    public String getModelName() {
        return MODEL_NAME;
    }

    public void registerOverride(String normalizedText, float[] vector) {
        if (vector == null || vector.length != DIMENSIONS) {
            throw new IllegalArgumentException("Override vector must have exactly " + DIMENSIONS + " dimensions");
        }
        overrides.put(normalizedText, Arrays.copyOf(vector, DIMENSIONS));
    }

    public void clearOverrides() {
        overrides.clear();
    }

    @Override
    public float[] embed(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            throw new ClientException("Cannot embed empty normalized text");
        }
        float[] override = overrides.get(normalizedText);
        if (override != null) {
            return Arrays.copyOf(override, DIMENSIONS);
        }

        float[] vector = new float[DIMENSIONS];
        String[] tokens = normalizedText.split("\\s+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            addFeature(vector, token, 1.0f);
        }
        normalizeL2(vector);
        return vector;
    }

    private static void addFeature(float[] vector, String feature, float weight) {
        byte[] digest = sha256(feature);
        ByteBuffer buffer = ByteBuffer.wrap(digest);
        for (int i = 0; i < 4; i++) {
            int hash = buffer.getInt();
            int index = Math.floorMod(hash, DIMENSIONS);
            float sign = (hash & 1) == 0 ? 1.0f : -1.0f;
            vector[index] += sign * weight;
        }
    }

    private static void normalizeL2(float[] vector) {
        double sumSquares = 0.0;
        for (float v : vector) {
            sumSquares += (double) v * v;
        }
        if (sumSquares == 0.0) {
            vector[0] = 1.0f;
            return;
        }
        float norm = (float) Math.sqrt(sumSquares);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
