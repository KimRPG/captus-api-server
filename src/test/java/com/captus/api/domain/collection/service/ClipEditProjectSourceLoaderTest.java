package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.ObjectStorageProperties;
import jakarta.persistence.EntityNotFoundException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ClipEditProjectSourceLoaderTest {

    private final ObjectStorageClient objectStorageClient = mock(ObjectStorageClient.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ClipEditProjectSourceLoader loader =
            new ClipEditProjectSourceLoader(
                    objectStorageClient,
                    new ObjectStorageProperties(
                            "captus",
                            "us-east-1",
                            null,
                            null,
                            null,
                            false,
                            Duration.ofHours(1)),
                    objectMapper,
                    new ClipEditProjectValidator(objectMapper));

    @Test
    void rejectsSourceOutsideConfiguredBucket() {
        assertThatThrownBy(() -> loader.load("s3://other/clips/spike.edit.json"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void reportsMissingSourceAsNotFound() {
        assertThatThrownBy(() -> loader.load(null))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(objectStorageClient);
    }
}
