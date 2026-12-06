package com.captus.api.domain.social.repository;

import com.captus.api.domain.social.dto.SocialConnectionResponse;
import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.type.SocialProvider;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SocialConnectionRepository extends JpaRepository<SocialConnection, Long> {
    Optional<SocialConnection> findByUserIdAndProviderAndProviderAccountId(
            Long userId, SocialProvider provider, String providerAccountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SocialConnection c where c.id = :id")
    Optional<SocialConnection> findLockedById(@Param("id") Long id);

    String SUMMARY = """
            select new com.captus.api.domain.social.dto.SocialConnectionResponse(
                c.id, c.provider, c.providerAccountId, c.displayName, c.profileImageUrl, c.grantedScopes,
                c.accessTokenExpiresAt, c.refreshTokenExpiresAt, c.createdAt, c.updatedAt, c.status, c.lastVerifiedAt)
            from SocialConnection c
            """;

    @Query(SUMMARY + " where c.userId = :userId order by c.id desc")
    List<SocialConnectionResponse> findSummariesByUserId(@Param("userId") Long userId);

    @Query(SUMMARY + " where c.userId = :userId and c.id = :id")
    Optional<SocialConnectionResponse> findSummary(
            @Param("userId") Long userId, @Param("id") Long id);

    @Modifying
    @Query("delete from SocialConnection c where c.userId = :userId and c.id = :id")
    int deleteOwnedConnection(@Param("userId") Long userId, @Param("id") Long id);
}
