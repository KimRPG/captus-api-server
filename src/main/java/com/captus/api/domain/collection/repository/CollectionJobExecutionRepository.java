package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJobExecution;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionJobExecutionRepository
        extends JpaRepository<CollectionJobExecution, UUID> {

    Optional<CollectionJobExecution> findByCollectionJobIdAndClaimRequestId(
            UUID collectionJobId, UUID claimRequestId);
}
