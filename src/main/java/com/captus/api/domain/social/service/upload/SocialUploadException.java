package com.captus.api.domain.social.service.upload;

// Codes are stored and returned to clients; messages never carry provider bodies or tokens.
public class SocialUploadException extends RuntimeException {
    private final boolean retryable;

    public SocialUploadException(String code, boolean retryable) {
        super(code);
        this.retryable = retryable;
    }

    public String code() { return getMessage(); }

    public boolean retryable() { return retryable; }
}
