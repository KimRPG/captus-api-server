package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.type.SocialProvider;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SocialVideoPublishers {
    private final List<SocialVideoPublisher> publishers;

    public boolean supports(SocialProvider provider) {
        return find(provider).isPresent();
    }

    public SocialVideoPublisher get(SocialProvider provider) {
        return find(provider).orElseThrow(
                () -> new SocialUploadException("social_provider_upload_unsupported", false));
    }

    // Resolved per call so publishers registered later (or test doubles) are honoured.
    private Optional<SocialVideoPublisher> find(SocialProvider provider) {
        return publishers.stream().filter(p -> p.provider() == provider).findFirst();
    }
}
