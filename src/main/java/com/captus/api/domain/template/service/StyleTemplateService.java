package com.captus.api.domain.template.service;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.collection.service.ClipEditProjectV2Validator;
import com.captus.api.domain.template.entity.UserStyleTemplate;
import com.captus.api.domain.template.exception.StyleTemplateException;
import com.captus.api.domain.template.repository.UserStyleTemplateRepository;
import com.captus.api.domain.user.service.UserLockService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * A user's own style templates. The editor makes their IDs, because edit documents already
 * record them; the server only keeps each template's version increasing.
 */
@Service
@RequiredArgsConstructor
public class StyleTemplateService {

    static final int MAX_TEMPLATES = 100;
    static final int MAX_TEMPLATE_BYTES = 65_536;
    static final int MAX_LABEL_LENGTH = 100;
    static final int MAX_VERSION = Integer.MAX_VALUE - 1;
    // Matches the app's createUserStyleTemplateId, so no user template can take a built-in ID.
    private static final Pattern TEMPLATE_ID = Pattern.compile(
            "user:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final UserStyleTemplateRepository repository;
    private final ClipEditProjectV2Validator validator;
    private final UserLockService userLockService;
    private final ObjectMapper objectMapper;

    /** Oldest first, the order the editor lists them in. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long userId) {
        return repository.findAllByUserIdOrderByCreatedAtAscIdAsc(userId).stream()
                .map(UserStyleTemplate::getTemplate)
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> find(Long userId, String templateId) {
        requireTemplateId(templateId);
        return repository.findByUserIdAndTemplateId(userId, templateId)
                .map(UserStyleTemplate::getTemplate)
                .orElseThrow(StyleTemplateException::notFound);
    }

    /**
     * Adds the template, or replaces the one with its ID. A replacement gets a higher version
     * than the stored one, so documents styled with the old look can tell it changed.
     */
    @Transactional
    public Map<String, Object> save(Long userId, String templateId, Map<String, Object> template) {
        requireTemplateId(templateId);
        validate(templateId, template);
        // One user's writes run one at a time, so the count limit and versions hold.
        userLockService.lock(userId);
        UserStyleTemplate existing = repository.findByUserIdAndTemplateId(userId, templateId)
                .orElse(null);
        if (existing != null && existing.getVersion() >= MAX_VERSION) {
            throw StyleTemplateException.versionExhausted();
        }
        int requested = template.containsKey("version")
                ? ((Number) template.get("version")).intValue() : 1;
        int version = existing == null ? requested : Math.max(requested, existing.getVersion() + 1);
        Map<String, Object> saved = new LinkedHashMap<>(template);
        saved.put("version", version);
        if (existing != null) {
            existing.replace(version, saved);
            return saved;
        }
        if (repository.countByUserId(userId) >= MAX_TEMPLATES) {
            throw StyleTemplateException.limitExceeded();
        }
        repository.save(UserStyleTemplate.builder()
                .userId(userId).templateId(templateId).version(version).template(saved).build());
        return saved;
    }

    /** Deleting a template that is already gone succeeds, like the editor's local store. */
    @Transactional
    public void delete(Long userId, String templateId) {
        requireTemplateId(templateId);
        userLockService.lock(userId);
        repository.findByUserIdAndTemplateId(userId, templateId).ifPresent(repository::delete);
    }

    private void requireTemplateId(String templateId) {
        if (templateId == null || !TEMPLATE_ID.matcher(templateId).matches()) {
            throw StyleTemplateException.notFound();
        }
    }

    private void validate(String templateId, Map<String, Object> template) {
        if (template == null || !templateId.equals(template.get("id"))) {
            throw StyleTemplateException.invalid();
        }
        try {
            if (objectMapper.writeValueAsBytes(template).length > MAX_TEMPLATE_BYTES) {
                throw StyleTemplateException.invalid();
            }
        } catch (JacksonException exception) {
            throw StyleTemplateException.invalid();
        }
        try {
            validator.validateStyleTemplate(template);
        } catch (InvalidClipEditProjectException exception) {
            throw StyleTemplateException.invalid();
        }
        if (((String) template.get("label")).length() > MAX_LABEL_LENGTH
                || (template.containsKey("version")
                        && ((Number) template.get("version")).longValue() > MAX_VERSION)) {
            throw StyleTemplateException.invalid();
        }
    }
}
