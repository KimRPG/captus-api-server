package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.exception.ClipEditProjectStateException;
import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.ObjectStorageProperties;
import jakarta.persistence.EntityNotFoundException;
import java.net.URI;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class ClipEditProjectSourceLoader {

    private final ObjectStorageClient objectStorageClient;
    private final ObjectStorageProperties objectStorageProperties;
    private final ObjectMapper objectMapper;
    private final ClipEditProjectValidator validator;

    public Map<String, Object> load(String s3Uri) {
        Map<String, Object> project = loadRaw(s3Uri);
        if (project.get("version") instanceof Number version && version.doubleValue() == 2) {
            throw ClipEditProjectStateException.versionUnavailable();
        }
        try {
            validator.validate(project);
            return project;
        } catch (InvalidClipEditProjectException exception) {
            throw new IllegalStateException("Stored clip edit project is invalid", exception);
        }
    }

    public Map<String, Object> loadRaw(String s3Uri) {
        try {
            Map<String, Object> project = read(parse(s3Uri));
            if (project == null) {
                throw new IllegalStateException("Stored clip edit project is invalid");
            }
            return project;
        } catch (JacksonException exception) {
            throw new IllegalStateException("Stored clip edit project is invalid", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(Location location) throws JacksonException {
        byte[] bytes = objectStorageClient.read(location.bucket(), location.key());
        if (bytes.length > ClipEditDocumentLimits.MAX_DOCUMENT_BYTES) {
            throw new IllegalStateException("Stored clip edit project is too large");
        }
        return objectMapper.readValue(bytes, Map.class);
    }

    private Location parse(String value) {
        if (value == null || value.isBlank()) {
            throw new EntityNotFoundException("Clip edit project source not found");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Clip edit project S3 URI is invalid", exception);
        }
        if (!"s3".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || uri.getHost().isBlank()
                || uri.getUserInfo() != null
                || uri.getPort() != -1
                || uri.getQuery() != null
                || uri.getFragment() != null
                || uri.getPath() == null
                || uri.getPath().length() <= 1) {
            throw new IllegalStateException("Clip edit project S3 URI is invalid");
        }
        if (!objectStorageProperties.bucket().equals(uri.getHost())) {
            throw new IllegalStateException("Clip edit project S3 bucket is invalid");
        }
        return new Location(uri.getHost(), uri.getPath().substring(1));
    }

    private record Location(String bucket, String key) {}
}
