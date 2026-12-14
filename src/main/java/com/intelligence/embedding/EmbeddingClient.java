package com.intelligence.embedding;

public interface EmbeddingClient {
    int DIMENSIONS = 768;

    String getModelName();

    float[] embed(String normalizedText) throws ClientException;

    class ClientException extends RuntimeException {
        public ClientException(String message) {
            super(message);
        }

        public ClientException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
