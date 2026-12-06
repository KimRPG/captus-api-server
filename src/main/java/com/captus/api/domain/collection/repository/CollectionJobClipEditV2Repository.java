package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJobClipEditV2;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionJobClipEditV2Repository
        extends JpaRepository<CollectionJobClipEditV2, UUID> {

    Optional<CollectionJobClipEditV2> findByClipIdAndUserId(UUID clipId, Long userId);
}
