package com.captus.api.domain.social.repository;

import com.captus.api.domain.social.entity.SocialUpload;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SocialUploadRepository extends JpaRepository<SocialUpload, Long> {
    List<SocialUpload> findByUserIdAndRequestIdOrderById(Long userId, UUID requestId);

    List<SocialUpload> findByUserIdOrderByIdDesc(Long userId, Pageable pageable);

    List<SocialUpload> findByUserIdAndRenderJobIdOrderByIdDesc(Long userId, UUID renderJobId, Pageable pageable);

    Optional<SocialUpload> findByIdAndUserId(Long id, Long userId);
}
