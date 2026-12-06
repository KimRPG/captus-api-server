package com.captus.api.domain.stream.repository;

import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.channel.type.StreamingPlatform;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StreamRepository extends JpaRepository<Stream, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select stream from Stream stream where stream.id = :id")
    Optional<Stream> findByIdForUpdate(@Param("id") Long id);

    Optional<Stream> findByChannelIdAndPlatformStreamId(Long channelId, String platformStreamId);

    Optional<Stream> findByChannelPlatformAndPlatformStreamId(
            StreamingPlatform platform, String platformStreamId);
}
