package com.captus.api.domain.collection.exception;

public class CollectionActiveJobLimitExceededException extends RuntimeException {

    public CollectionActiveJobLimitExceededException() {
        super("Collection active job limit exceeded");
    }
}
