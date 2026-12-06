package com.captus.api.domain.user.type;

public enum OauthProvider {
    CHZZK,
    KAKAO,
    SOOP,
    GOOGLE;

    public static OauthProvider fromPath(String path) {
        return switch (path) {
            case "chzzk" -> CHZZK;
            case "kakao" -> KAKAO;
            case "soop" -> SOOP;
            case "google" -> GOOGLE;
            default -> throw new IllegalArgumentException("지원하지 않는 OAuth provider입니다.");
        };
    }
}
