package com.captus.api.domain.template.service;

import com.captus.api.domain.template.dto.StyleTemplateGenerationJobResponse;
import com.captus.api.domain.template.exception.StyleTemplateException;
import com.captus.api.domain.template.repository.StyleTemplateGenerationJobRepository;
import com.captus.api.domain.user.service.UserLockService;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class StyleTemplateGenerationJobService {

    private final StyleTemplateGenerationService generator;
    private final StyleTemplateGenerationJobRepository jobs;
    private final UserLockService userLockService;
    private final Clock clock;

    @Transactional
    public StyleTemplateGenerationJobResponse submit(Long userId, MultipartFile image) {
        var reference = generator.prepare(image);
        userLockService.lock(userId);
        if (jobs.hasActiveJob(userId)) {
            throw new StyleTemplateException(HttpStatus.TOO_MANY_REQUESTS, "style_template_generation_in_progress");
        }
        UUID id = UUID.randomUUID();
        var now = clock.instant();
        jobs.insert(id, userId, reference, now);
        return jobs.find(userId, id, now).orElseThrow();
    }

    @Transactional(readOnly = true)
    public StyleTemplateGenerationJobResponse find(Long userId, UUID id) {
        return jobs.find(userId, id, clock.instant()).orElseThrow(() ->
                new StyleTemplateException(HttpStatus.NOT_FOUND, "style_template_generation_not_found"));
    }
}
