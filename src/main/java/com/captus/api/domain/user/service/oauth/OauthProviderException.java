package com.captus.api.domain.user.service.oauth;

public class OauthProviderException extends RuntimeException {

    public OauthProviderException(String message) {
        super(message);
    }

    public OauthProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
