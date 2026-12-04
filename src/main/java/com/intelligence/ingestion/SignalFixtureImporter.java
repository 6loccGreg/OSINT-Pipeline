package com.intelligence.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intelligence.domain.Signal;
import com.intelligence.domain.SignalRevision;
import com.intelligence.domain.SourceChannel;
import com.intelligence.repository.SignalRepository;
import com.intelligence.repository.SignalRevisionRepository;
import com.intelligence.repository.SourceChannelRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Service
public class SignalFixtureImporter {

    private final ObjectMapper objectMapper;
    private final SourceChannelRepository sourceChannelRepository;
    private final SignalRepository signalRepository;
    private final SignalRevisionRepository signalRevisionRepository;

    public SignalFixtureImporter(ObjectMapper objectMapper,
                                 SourceChannelRepository sourceChannelRepository,
                                 SignalRepository signalRepository,
                                 SignalRevisionRepository signalRevisionRepository) {
        this.objectMapper = objectMapper;
        this.sourceChannelRepository = sourceChannelRepository;
        this.signalRepository = signalRepository;
        this.signalRevisionRepository = signalRevisionRepository;
    }

    @Transactional(rollbackFor = IOException.class)
    public ImportResult importFixture(InputStream fixture) throws IOException {
        JsonNode root = objectMapper.readTree(fixture);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Fixture root must be a JSON object");
        }

        Map<Long, Long> channelIds = new HashMap<>();
        int channelsInserted = 0;
        for (JsonNode channel : requiredArray(root, "channels")) {
            long telegramChannelId = requiredLong(channel, "telegram_channel_id");
            channelsInserted += sourceChannelRepository.insertIgnore(
                    telegramChannelId,
                    optionalText(channel, "username"),
                    optionalText(channel, "title"),
                    optionalText(channel, "language"),
                    optionalText(channel, "country_code"));

            SourceChannel persisted = sourceChannelRepository.findByTelegramChannelId(telegramChannelId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Channel was not persisted for Telegram ID " + telegramChannelId));
            channelIds.put(telegramChannelId, persisted.getId());
        }

        int signalsInserted = 0;
        for (JsonNode message : requiredArray(root, "signals")) {
            long telegramChannelId = requiredLong(message, "telegram_channel_id");
            Long channelId = channelIds.get(telegramChannelId);
            if (channelId == null) {
                throw new IllegalArgumentException(
                        "Signal references an unknown Telegram channel ID " + telegramChannelId);
            }

            long messageId = requiredLong(message, "telegram_message_id");
            String rawText = requiredText(message, "raw_text");
            OffsetDateTime editedAt = optionalTimestamp(message, "edited_at");
            int inserted = signalRepository.insertIgnoreWithMetadata(
                    channelId,
                    messageId,
                    requiredTimestamp(message, "message_date"),
                    rawText,
                    requiredText(message, "language"),
                    contentHash(rawText),
                    optionalLong(message, "forwarded_from_channel_id"),
                    optionalLong(message, "forwarded_message_id"),
                    optionalLong(message, "reply_to_message_id"),
                    optionalBoolean(message, "has_media", false),
                    objectMapper.writeValueAsString(message),
                    editedAt,
                    optionalTimestamp(message, "deleted_at"),
                    optionalText(message, "status", "NEW"));

            signalsInserted += inserted;
            JsonNode revisionNode = message.get("revision");
            if (inserted == 1 && revisionNode != null && !revisionNode.isNull()) {
                if (editedAt == null) {
                    throw new IllegalArgumentException(
                            "Edited signal " + messageId + " must have an edited_at timestamp");
                }
                Signal persisted = signalRepository.findBySourceChannelIdAndTelegramMessageId(channelId, messageId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Signal was not persisted for Telegram message ID " + messageId));
                SignalRevision revision = new SignalRevision();
                revision.setSignalId(persisted.getId());
                revision.setRevisionNo(requiredInt(revisionNode, "revision_no"));
                revision.setRawText(requiredText(revisionNode, "raw_text"));
                OffsetDateTime revisionDate = optionalTimestamp(revisionNode, "edit_date");
                revision.setEditDate(revisionDate == null ? editedAt.toInstant() : revisionDate.toInstant());
                signalRevisionRepository.save(revision);
            }
        }

        return new ImportResult(channelsInserted, signalsInserted);
    }

    private static String contentHash(String rawText) {
        String normalized = rawText.replaceAll("(?U)\\s+", " ").strip().toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static JsonNode requiredArray(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be an array");
        }
        return value;
    }

    private static long requiredLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be an integer");
        }
        return value.longValue();
    }

    private static int requiredInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be an integer");
        }
        return value.intValue();
    }

    private static Long optionalLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be an integer or null");
        }
        return value.longValue();
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be a string");
        }
        return value.textValue();
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be a string or null");
        }
        return value.textValue();
    }

    private static String optionalText(JsonNode node, String field, String defaultValue) {
        String value = optionalText(node, field);
        return value == null ? defaultValue : value;
    }

    private static boolean optionalBoolean(JsonNode node, String field, boolean defaultValue) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return defaultValue;
        }
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be a boolean or null");
        }
        return value.booleanValue();
    }

    private static OffsetDateTime requiredTimestamp(JsonNode node, String field) {
        OffsetDateTime value = optionalTimestamp(node, field);
        if (value == null) {
            throw new IllegalArgumentException("Fixture field '" + field + "' must be an ISO-8601 timestamp");
        }
        return value;
    }

    private static OffsetDateTime optionalTimestamp(JsonNode node, String field) {
        String value = optionalText(node, field);
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "Fixture field '" + field + "' must be an ISO-8601 timestamp", e);
        }
    }

    public record ImportResult(int channelsInserted, int signalsInserted) {
    }
}
