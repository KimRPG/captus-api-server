package com.captus.api.domain.stream.exception;

public class ForbiddenStreamAccessException extends RuntimeException {

    public ForbiddenStreamAccessException(Long streamId, Long userId) {
        super("User " + userId + " cannot access stream: " + streamId);
    }
}
