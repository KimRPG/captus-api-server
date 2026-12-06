package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionJobClipEditRepository
        extends JpaRepository<CollectionJobClipEdit, UUID> {

    Optional<CollectionJobClipEdit> findByClipIdAndUserId(UUID clipId, Long userId);
}
