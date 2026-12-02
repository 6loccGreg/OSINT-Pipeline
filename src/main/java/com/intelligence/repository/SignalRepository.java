package com.intelligence.repository;

import com.intelligence.domain.Signal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SignalRepository extends JpaRepository<Signal, Long> {

    @Modifying
    @Query(value = "INSERT INTO signal (source_channel_id, telegram_message_id, message_date, raw_text, language, content_hash, has_media, status) " +
            "VALUES (:channelId, :msgId, :msgDate, :rawText, :lang, :hash, :hasMedia, :status) " +
            "ON CONFLICT (source_channel_id, telegram_message_id) DO NOTHING", nativeQuery = true)
    int insertIgnore(@Param("channelId") Long channelId,
                     @Param("msgId") Long msgId,
                     @Param("msgDate") java.time.OffsetDateTime msgDate,
                     @Param("rawText") String rawText,
                     @Param("lang") String lang,
                     @Param("hash") String hash,
                     @Param("hasMedia") boolean hasMedia,
                     @Param("status") String status);
}
