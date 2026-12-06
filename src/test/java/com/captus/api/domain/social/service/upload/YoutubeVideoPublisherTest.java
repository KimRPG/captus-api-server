package com.captus.api.domain.social.service.upload;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import com.captus.api.domain.social.type.SocialVideoVisibility;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class YoutubeVideoPublisherTest {
    private static final String SESSION = "https://upload.example.com/session?upload_id=abc";
    private final PublishRequest request =
            new PublishRequest("access", "Clip", "Summary", SocialVideoVisibility.UNLISTED, false);
    private MockRestServiceServer server;
    private YoutubeVideoPublisher publisher;

    @BeforeEach
    void setup() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        publisher = new YoutubeVideoPublisher(builder.build(), 4);
    }

    @Test
    void opensSessionAndStreamsChunksUntilYoutubeReturnsTheVideo() {
        server.expect(requestTo(YoutubeVideoPublisher.START_URI)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer access"))
                .andExpect(header("X-Upload-Content-Length", "10"))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("\"privacyStatus\":\"unlisted\""),
                        org.hamcrest.Matchers.containsString("\"selfDeclaredMadeForKids\":false"))))
                .andRespond(withSuccess().header(HttpHeaders.LOCATION, SESSION));
        expectChunk("bytes 0-3/10", "0123").andRespond(withStatus(HttpStatus.PERMANENT_REDIRECT).header("Range", "bytes=0-3"));
        expectChunk("bytes 4-7/10", "4567").andRespond(withStatus(HttpStatus.PERMANENT_REDIRECT).header("Range", "bytes=0-7"));
        expectChunk("bytes 8-9/10", "89").andRespond(withStatus(HttpStatus.CREATED)
                .contentType(MediaType.APPLICATION_JSON).body("{\"id\":\"video-id\"}"));

        var session = new FakeSession(null);
        var video = publisher.publish(request, source("0123456789"), session);

        assertThat(video).isEqualTo(new PublishedVideo("video-id", "https://youtu.be/video-id"));
        assertThat(session.uri).isEqualTo(SESSION);
        assertThat(session.progress).containsExactly(4L, 8L, 10L);
        server.verify();
    }

    @Test
    void resumesFromTheCommittedRangeOfAnExistingSession() {
        server.expect(requestTo(SESSION)).andExpect(method(HttpMethod.PUT))
                .andExpect(header("Content-Range", "bytes */10"))
                .andRespond(withStatus(HttpStatus.PERMANENT_REDIRECT).header("Range", "bytes=0-5"));
        server.expect(requestTo(SESSION)).andExpect(header("Content-Range", "bytes 6-9/10"))
                .andRespond(withSuccess("{\"id\":\"resumed\"}", MediaType.APPLICATION_JSON));

        var video = publisher.publish(request, source("0123456789"), new FakeSession(SESSION));

        assertThat(video.remoteId()).isEqualTo("resumed");
        server.verify();
    }

    @Test
    void startsOverWhenTheStoredSessionExpired() {
        server.expect(requestTo(SESSION)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(YoutubeVideoPublisher.START_URI))
                .andRespond(withSuccess().header(HttpHeaders.LOCATION, SESSION + "&next=1"));
        server.expect(requestTo(SESSION + "&next=1")).andExpect(header("Content-Range", "bytes 0-3/4"))
                .andRespond(withSuccess("{\"id\":\"fresh\"}", MediaType.APPLICATION_JSON));

        var session = new FakeSession(SESSION);
        assertThat(publisher.publish(request, source("0123"), session).remoteId()).isEqualTo("fresh");
        assertThat(session.uri).isEqualTo(SESSION + "&next=1");
        server.verify();
    }

    @Test
    void quotaErrorsAreReportedWithoutAutomaticRetry() {
        server.expect(requestTo(YoutubeVideoPublisher.START_URI)).andRespond(withStatus(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":{\"errors\":[{\"reason\":\"quotaExceeded\"}]}}"));

        assertThatThrownBy(() -> publisher.publish(request, source("0123"), new FakeSession(null)))
                .isInstanceOfSatisfying(SocialUploadException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("youtube_quota_exceeded");
                    assertThat(exception.retryable()).isFalse();
                });
    }

    @Test
    void progressWithoutNewBytesIsRetriedLaterInsteadOfLooping() {
        server.expect(requestTo(SESSION)).andRespond(withStatus(HttpStatus.PERMANENT_REDIRECT).header("Range", "bytes=0-3"));
        server.expect(requestTo(SESSION)).andExpect(header("Content-Range", "bytes 4-7/10"))
                .andRespond(withStatus(HttpStatus.PERMANENT_REDIRECT).header("Range", "bytes=0-3"));

        assertThatThrownBy(() -> publisher.publish(request, source("0123456789"), new FakeSession(SESSION)))
                .isInstanceOfSatisfying(SocialUploadException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("youtube_upload_stalled");
                    assertThat(exception.retryable()).isTrue();
                });
    }

    private org.springframework.test.web.client.ResponseActions expectChunk(String range, String body) {
        return server.expect(requestTo(SESSION)).andExpect(method(HttpMethod.PUT))
                .andExpect(header("Content-Range", range)).andExpect(content().string(body));
    }

    private static VideoSource source(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return new VideoSource() {
            @Override public long size() { return bytes.length; }
            @Override public String contentType() { return "video/mp4"; }
            @Override public byte[] read(long offset, int length) {
                return Arrays.copyOfRange(bytes, (int) offset, (int) offset + length);
            }
        };
    }

    private static final class FakeSession implements UploadSession {
        String uri;
        final List<Long> progress = new ArrayList<>();

        FakeSession(String uri) { this.uri = uri; }

        @Override public String resumeUri() { return uri; }
        @Override public void resumeUriCreated(String value) { uri = value; }
        @Override public void resumeUriExpired() { uri = null; }
        @Override public void progressed(long sent, long total) { progress.add(sent); }
    }
}
