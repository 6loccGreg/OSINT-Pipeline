package com.intelligence.repository;

import com.intelligence.domain.Signal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;

public interface SignalRepository extends JpaRepository<Signal, Long> {

    @Modifying
    @Query(value = "INSERT INTO signal (source_channel_id, telegram_message_id, message_date, raw_text, language, content_hash, " +
            "forwarded_from_channel_id, forwarded_message_id, reply_to_message_id, has_media, raw_payload, edited_at, deleted_at, status) " +
            "VALUES (:channelId, :msgId, :msgDate, :rawText, :lang, :hash, :forwardedFromChannelId, :forwardedMessageId, " +
            ":replyToMessageId, :hasMedia, CAST(:rawPayload AS jsonb), :editedAt, :deletedAt, :status) " +
            "ON CONFLICT (source_channel_id, telegram_message_id) DO NOTHING", nativeQuery = true)
    int insertIgnoreWithMetadata(@Param("channelId") Long channelId,
                                 @Param("msgId") Long msgId,
                                 @Param("msgDate") OffsetDateTime msgDate,
                                 @Param("rawText") String rawText,
                                 @Param("lang") String lang,
                                 @Param("hash") String hash,
                                 @Param("forwardedFromChannelId") Long forwardedFromChannelId,
                                 @Param("forwardedMessageId") Long forwardedMessageId,
                                 @Param("replyToMessageId") Long replyToMessageId,
                                 @Param("hasMedia") boolean hasMedia,
                                 @Param("rawPayload") String rawPayload,
                                 @Param("editedAt") OffsetDateTime editedAt,
                                 @Param("deletedAt") OffsetDateTime deletedAt,
                                 @Param("status") String status);

    Optional<Signal> findBySourceChannelIdAndTelegramMessageId(Long sourceChannelId, Long telegramMessageId);

    default int insertIgnore(Long channelId,
                             Long messageId,
                             OffsetDateTime messageDate,
                             String rawText,
                             String language,
                             String contentHash,
                             boolean hasMedia,
                             String status) {
        return insertIgnoreWithMetadata(channelId, messageId, messageDate, rawText, language, contentHash,
                null, null, null, hasMedia, null, null, null, status);
    }
}
