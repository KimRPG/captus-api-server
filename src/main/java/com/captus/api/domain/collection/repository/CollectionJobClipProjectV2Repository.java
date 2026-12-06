package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionJobClipProjectV2Repository
        extends JpaRepository<CollectionJobClipProjectV2, UUID> {

    Optional<CollectionJobClipProjectV2> findByClipId(UUID clipId);

    boolean existsByClipIdAndSourceS3Uri(UUID clipId, String sourceS3Uri);
}
