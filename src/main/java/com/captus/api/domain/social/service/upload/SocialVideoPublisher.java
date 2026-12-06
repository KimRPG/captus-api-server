package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.type.SocialProvider;

// One implementation per platform. Push-style platforms stream bytes from the VideoSource;
// pull-style platforms (Instagram, Threads) can hand over a signed URL instead.
public interface SocialVideoPublisher {
    SocialProvider provider();

    PublishedVideo publish(PublishRequest request, VideoSource source, UploadSession session);
}
