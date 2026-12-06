package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJobEventInbox;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionJobEventInboxRepository
        extends JpaRepository<CollectionJobEventInbox, UUID> {

    boolean existsByCollectionJobIdAndEventType(
            UUID collectionJobId, String eventType);
}
