package com.captus.api.domain.stream.exception;

public class StreamNotFoundException extends RuntimeException {

    public StreamNotFoundException(Long streamId) {
        super("Stream not found: " + streamId);
    }

    public StreamNotFoundException(String streamIdentifier) {
        super("Stream not found: " + streamIdentifier);
    }
}
