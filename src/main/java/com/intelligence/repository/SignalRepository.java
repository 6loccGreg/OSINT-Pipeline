package com.intelligence.repository;

import com.intelligence.domain.Signal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

public interface SignalRepository extends JpaRepository<Signal, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Signal s WHERE s.id = :id")
    Optional<Signal> findByIdForUpdate(@Param("id") Long id);

    @Query(value = """
            SELECT s.*
            FROM signal s
            WHERE s.deleted_at IS NULL
              AND (
                s.status = 'NEW'
                OR (
                  s.status = 'ANALYSIS_FAILED'
                  AND (
                    SELECT count(*)
                    FROM llm_analysis_run r
                    WHERE r.signal_id = s.id AND r.status <> 'SUCCEEDED'
                  ) < :maxAttempts
                  AND NOT EXISTS (
                    SELECT 1
                    FROM llm_analysis_run r
                    WHERE r.signal_id = s.id AND r.status = 'INVALID_OUTPUT'
                  )
                )
              )
            ORDER BY s.id
            LIMIT 1
            FOR UPDATE OF s SKIP LOCKED
            """, nativeQuery = true)
    Optional<Signal> claimNextForAnalysis(@Param("maxAttempts") int maxAttempts);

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
