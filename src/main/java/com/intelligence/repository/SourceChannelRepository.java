package com.intelligence.repository;

import com.intelligence.domain.SourceChannel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface SourceChannelRepository extends JpaRepository<SourceChannel, Long> {

    Optional<SourceChannel> findByTelegramChannelId(Long telegramChannelId);

    @Modifying
    @Query(value = "INSERT INTO source_channel (telegram_channel_id, username, title, language, country_code) " +
            "VALUES (:telegramChannelId, :username, :title, :language, :countryCode) " +
            "ON CONFLICT (telegram_channel_id) DO NOTHING", nativeQuery = true)
    int insertIgnore(@Param("telegramChannelId") Long telegramChannelId,
                     @Param("username") String username,
                     @Param("title") String title,
                     @Param("language") String language,
                     @Param("countryCode") String countryCode);
}
