package com.captus.api.domain.social.service.oauth;

public class SocialOauthException extends RuntimeException {
    public SocialOauthException(String code) { super(code); }
}
