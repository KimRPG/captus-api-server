package com.captus.api.domain.collection.exception;

public class CollectionJobInProgressException extends RuntimeException {

    public CollectionJobInProgressException() {
        super("Cannot delete history for an active collection job");
    }
}
