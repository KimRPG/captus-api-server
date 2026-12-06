package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.captus.api.domain.collection.repository.CollectionJobClipEditRepository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import jakarta.persistence.EntityNotFoundException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClipEditSourceServiceTest {
    @Test void checksJobOwnershipBeforeLoadingAnySourceData() {
        var state = mock(CollectionJobStateService.class);
        var clips = mock(CollectionJobClipRepository.class);
        var source = mock(ClipEditSourceLoader.class);
        var service = new CollectionJobClipEditService(state, clips,
                mock(CollectionJobClipEditRepository.class), mock(ClipEditProjectSourceLoader.class),
                mock(ClipEditProjectValidator.class), source);
        var jobId = UUID.randomUUID();
        when(state.find(jobId, 42L)).thenThrow(new EntityNotFoundException());
        assertThatThrownBy(() -> service.source(jobId, "spike_150", 42L)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(clips, source);
    }
}
