package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectionRequestServiceTest {

    private static final long USER_ID = 1L;

    @Mock private CollectionJobRegistrationService registrationService;
    @Mock private CollectionJobRequestDispatcher requestDispatcher;
    @Mock private CollectionMetrics collectionMetrics;

    private CollectionRequestService service;

    @BeforeEach
    void setUp() {
        service =
                new CollectionRequestService(
                        registrationService,
                        requestDispatcher,
                        new CollectionTargetParser(),
                        collectionMetrics);
    }

    @Test
    void dispatchesNewVodCollectionJobToQueue() {
        CollectionJob job = job(CollectionType.VOD);
        when(registrationService.register(
                        anyVodTarget(), CollectionJobKind.CHAT, USER_ID))
                .thenReturn(new CollectionRequestResult(job, false));

        CollectionRequestResult result = service.request(VOD_URL, USER_ID);

        assertThat(result.reused()).isFalse();
        verify(collectionMetrics).recordRequest(CollectionJobKind.CHAT);
        verify(requestDispatcher).dispatch(job);
    }

    @Test
    void doesNotStartAnotherProcessForReusableJob() {
        CollectionJob job = job(CollectionType.VOD);
        when(registrationService.register(
                        anyVodTarget(), CollectionJobKind.CHAT, USER_ID))
                .thenReturn(new CollectionRequestResult(job, true));

        CollectionRequestResult result = service.request(VOD_URL, USER_ID);

        assertThat(result.reused()).isTrue();
        verify(collectionMetrics).recordRequest(CollectionJobKind.CHAT);
        verify(requestDispatcher, never()).dispatch(job);
    }

    @Test
    void dispatchesNewClipVodJobToQueue() {
        CollectionJob job = job(CollectionType.VOD, CollectionJobKind.CLIP);
        when(registrationService.register(
                        anyVodTarget(), CollectionJobKind.CLIP, USER_ID))
                .thenReturn(new CollectionRequestResult(job, false));

        CollectionRequestResult result =
                service.request(VOD_URL, CollectionJobKind.CLIP, USER_ID);

        assertThat(result.job().getJobKind()).isEqualTo(CollectionJobKind.CLIP);
        verify(collectionMetrics).recordRequest(CollectionJobKind.CLIP);
        verify(requestDispatcher).dispatch(job);
    }

    @Test
    void rejectsClipJobForLiveTarget() {
        String liveUrl =
                "https://chzzk.naver.com/live/bc64d1142877738a7d31f584ae13ea79";

        assertThatThrownBy(
                        () ->
                                service.request(
                                        liveUrl,
                                        CollectionJobKind.CLIP,
                                        USER_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("unsupported collection url");

        verify(requestDispatcher, never()).dispatch(org.mockito.ArgumentMatchers.any());
    }

    private CollectionJob job(CollectionType type) {
        return job(type, CollectionJobKind.CHAT);
    }

    private CollectionJob job(
            CollectionType type, CollectionJobKind jobKind) {
        return CollectionJob.builder()
                .id(UUID.randomUUID())
                .jobKind(jobKind)
                .type(type)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14205098")
                .targetUrl(VOD_URL)
                .build();
    }

    private CollectionTarget anyVodTarget() {
        return new CollectionTarget(
                CollectionType.VOD,
                StreamingPlatform.CHZZK,
                "14205098",
                VOD_URL);
    }

    private static final String VOD_URL =
            "https://chzzk.naver.com/video/14205098";
}
