package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.type.SocialVideoVisibility;

public record PublishRequest(
        String accessToken, String title, String description,
        SocialVideoVisibility visibility, boolean madeForKids) {
    @Override
    public String toString() { return "PublishRequest[redacted]"; }
}
