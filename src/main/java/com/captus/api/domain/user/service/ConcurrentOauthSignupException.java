package com.captus.api.domain.user.service;

import org.springframework.dao.DataIntegrityViolationException;

public class ConcurrentOauthSignupException extends RuntimeException {

    public ConcurrentOauthSignupException(DataIntegrityViolationException cause) {
        super(cause);
    }
}
