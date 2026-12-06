package com.captus.api.domain.social.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.entity.SocialUpload;
import com.captus.api.domain.social.notification.WebexYoutubeNotifier.AccountConnected;
import com.captus.api.domain.social.notification.WebexYoutubeNotifier.VideoUploaded;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.repository.SocialUploadRepository;
import com.captus.api.domain.social.service.SocialConnectionWriter;
import com.captus.api.domain.social.service.oauth.SocialAuthorization;
import com.captus.api.domain.social.service.upload.PublishedVideo;
import com.captus.api.domain.social.service.upload.SocialUploadStore;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.social.type.SocialUploadStatus;
import com.captus.api.domain.social.type.SocialVideoVisibility;
import com.captus.api.domain.user.service.UserLockService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class YoutubeNotificationEventsTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-30T00:00:00Z"), ZoneOffset.UTC);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SocialConnectionRepository connections = mock(SocialConnectionRepository.class);
    private final SocialUploadRepository uploads = mock(SocialUploadRepository.class);

    @Test
    void emitsConnectionEventForYoutubeIncludingReconnect() {
        SocialConnection connection = connection(SocialProvider.YOUTUBE);
        when(connections.findLockedById(3L)).thenReturn(Optional.of(connection));
        when(connections.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var writer = new SocialConnectionWriter(connections, mock(UserLockService.class), clock, events);
        writer.save(7L, SocialProvider.YOUTUBE,
                new SocialAuthorization("channel", "캡터스", null, "secret", "secret", null, null, ""), 3L);
        verify(events).publishEvent(new AccountConnected(7L, 3L, "캡터스", "channel"));
    }

    @Test
    void skipsOtherProviderConnection() {
        when(connections.findLockedById(3L)).thenReturn(Optional.of(connection(SocialProvider.TIKTOK)));
        when(connections.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var writer = new SocialConnectionWriter(connections, mock(UserLockService.class), clock, events);
        writer.save(7L, SocialProvider.TIKTOK,
                new SocialAuthorization("channel", "캡터스", null, "secret", "secret", null, null, ""), 3L);
        verifyNoInteractions(events);
    }

    @Test
    void emitsUploadEventOnlyOnceWhenRunningUploadBecomesPublished() {
        SocialUpload upload = upload(SocialProvider.YOUTUBE, SocialUploadStatus.UPLOADING);
        when(uploads.findById(9L)).thenReturn(Optional.of(upload));
        var store = new SocialUploadStore(uploads, null, null, clock, null, events);
        var video = new PublishedVideo("video", "https://youtu.be/video");
        store.published(9L, video);
        store.published(9L, video);
        verify(events).publishEvent(new VideoUploaded(7L, 9L, 3L, "하이라이트", "https://youtu.be/video"));
        verifyNoMoreInteractions(events);
    }

    @Test
    void skipsQueuedUploadsAndOtherProviders() {
        var store = new SocialUploadStore(uploads, null, null, clock, null, events);
        when(uploads.findById(9L)).thenReturn(Optional.of(upload(SocialProvider.YOUTUBE, SocialUploadStatus.QUEUED)));
        store.published(9L, new PublishedVideo("video", "https://youtu.be/video"));
        when(uploads.findById(9L)).thenReturn(Optional.of(upload(SocialProvider.TIKTOK, SocialUploadStatus.UPLOADING)));
        store.published(9L, new PublishedVideo("video", "https://example.com/video"));
        verifyNoInteractions(events);
    }

    private SocialConnection connection(SocialProvider provider) {
        return SocialConnection.builder().id(3L).userId(7L).provider(provider).providerAccountId("channel").build();
    }

    private SocialUpload upload(SocialProvider provider, SocialUploadStatus status) {
        SocialUpload upload = SocialUpload.queue(7L, UUID.randomUUID(), UUID.randomUUID(), connection(provider),
                "하이라이트", "", SocialVideoVisibility.PUBLIC, false, clock.instant());
        ReflectionTestUtils.setField(upload, "id", 9L);
        ReflectionTestUtils.setField(upload, "status", status);
        return upload;
    }
}
