package com.intelligence.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ApiDtos {
    private ApiDtos() {
    }

    public record PageResponse<T>(List<T> items, long total, int limit, int offset) {
    }

    public record PlaceRef(Long id, String name, String countryCode, String placeType, Double lon, Double lat) {
    }

    public record EventSummary(
            Long id,
            String title,
            String summary,
            String eventType,
            String status,
            Instant startAt,
            Instant endAt,
            int signalCount,
            PlaceRef primaryPlace
    ) {
    }

    public record EventSignalItem(
            Long signalId,
            BigDecimal similarityScore,
            Instant messageDate,
            String headline,
            String category,
            Short urgencyScore,
            Short threatLevelScore,
            Short confidenceScore,
            Short sentimentScore,
            String channelTitle,
            String channelUsername
    ) {
    }

    public record EventEntityItem(
            Long entityId,
            String canonicalName,
            String type,
            int mentionCount
    ) {
    }

    public record EventDetail(
            Long id,
            String title,
            String summary,
            String eventType,
            String status,
            Instant startAt,
            Instant endAt,
            int signalCount,
            PlaceRef primaryPlace,
            List<EventSignalItem> signals,
            List<EventEntityItem> entities
    ) {
    }

    public record SignalSummary(
            Long id,
            Long sourceChannelId,
            String channelTitle,
            String channelUsername,
            String reliabilityGrade,
            Instant messageDate,
            String language,
            String status,
            String headline,
            String summary,
            List<String> keywords,
            String category,
            Short urgencyScore,
            Short threatLevelScore,
            Short confidenceScore,
            Short sentimentScore,
            Instant analyzedAt
    ) {
    }

    public record SignalEntityRef(
            Long entityId,
            String canonicalName,
            String type,
            String surfaceForm,
            String role,
            Short resolutionConfidence,
            String resolutionMethod
    ) {
    }

    public record SignalLocationRef(
            Long placeId,
            String placeName,
            String countryCode,
            String surfaceForm,
            String role,
            String precision,
            String geolocationMethod,
            Double lon,
            Double lat
    ) {
    }

    public record SignalDetail(
            SignalSummary signal,
            String rawText,
            Instant editedAt,
            boolean hasMedia,
            List<String> urls,
            List<SignalEntityRef> entities,
            List<SignalLocationRef> locations,
            List<Long> eventIds
    ) {
    }

    public record EntitySummary(
            Long id,
            String type,
            String canonicalName,
            String description,
            String countryCode,
            String wikidataQid,
            long mentionCount,
            List<String> aliases
    ) {
    }

    public record EntityDetail(
            Long id,
            String type,
            String canonicalName,
            String description,
            String countryCode,
            String wikidataQid,
            List<Long> mergedEntityIds,
            List<String> aliases,
            List<SignalSummary> signals,
            List<EventSummary> events
    ) {
    }
}
