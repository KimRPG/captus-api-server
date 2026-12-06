package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.type.SocialProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

// YouTube Data API resumable upload: open a session, then PUT fixed-size chunks.
// A 308 response carries the committed byte range, which is also how interrupted uploads resume.
@Component
public class YoutubeVideoPublisher implements SocialVideoPublisher {
    static final int CHUNK_SIZE = 8 * 1024 * 1024; // must be a multiple of 256 KiB
    static final String START_URI =
            "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status";

    private final RestClient http;
    private final int chunkSize;

    @Autowired
    public YoutubeVideoPublisher() {
        this(createHttp(), CHUNK_SIZE);
    }

    YoutubeVideoPublisher(RestClient http, int chunkSize) {
        this.http = http;
        this.chunkSize = chunkSize;
    }

    @Override
    public SocialProvider provider() { return SocialProvider.YOUTUBE; }

    @Override
    public PublishedVideo publish(PublishRequest request, VideoSource source, UploadSession session) {
        long size = source.size();
        if (size <= 0) throw new SocialUploadException("social_upload_source_empty", false);
        try {
            String uri = session.resumeUri();
            long offset = 0;
            if (uri != null) {
                Step step = query(uri, request.accessToken(), size);
                if (step.video() != null) return step.video();
                if (step.expired()) {
                    session.resumeUriExpired();
                    uri = null;
                } else {
                    offset = step.offset();
                }
            }
            if (uri == null) {
                uri = start(request, size, source.contentType());
                session.resumeUriCreated(uri);
            }
            while (true) {
                int length = (int) Math.min(chunkSize, size - offset);
                Step step = send(uri, request.accessToken(), source.read(offset, length), offset, size);
                if (step.video() != null) {
                    session.progressed(size, size);
                    return step.video();
                }
                if (step.expired()) {
                    session.resumeUriExpired();
                    throw new SocialUploadException("youtube_upload_session_expired", true);
                }
                // A 308 that commits nothing new would otherwise resend the same chunk forever.
                if (step.offset() <= offset) {
                    throw new SocialUploadException("youtube_upload_stalled", true);
                }
                offset = step.offset();
                session.progressed(offset, size);
            }
        } catch (RestClientException exception) {
            // Transport failures are transient; never surface provider bodies or URLs.
            throw new SocialUploadException("youtube_upload_unavailable", true);
        }
    }

    private String start(PublishRequest request, long size, String contentType) {
        var body = Map.of(
                "snippet", Map.of("title", request.title(), "description", request.description()),
                "status", Map.of(
                        "privacyStatus", request.visibility().name().toLowerCase(Locale.ROOT),
                        "selfDeclaredMadeForKids", request.madeForKids()));
        return http.post().uri(URI.create(START_URI))
                .headers(h -> {
                    h.setBearerAuth(request.accessToken());
                    h.set("X-Upload-Content-Length", Long.toString(size));
                    h.set("X-Upload-Content-Type", contentType);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((req, res) -> {
                    int status = res.getStatusCode().value();
                    String location = res.getHeaders().getFirst(HttpHeaders.LOCATION);
                    if (status == 200 && location != null && location.startsWith("https://")) return location;
                    throw failure(status, json(res));
                });
    }

    private Step query(String uri, String token, long size) {
        return http.put().uri(URI.create(uri))
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Content-Range", "bytes */" + size);
                })
                .body(new byte[0])
                .exchange((req, res) -> step(res.getStatusCode().value(), res.getHeaders(), () -> json(res)));
    }

    private Step send(String uri, String token, byte[] chunk, long offset, long size) {
        long end = offset + chunk.length - 1;
        return http.put().uri(URI.create(uri))
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Content-Range", "bytes " + offset + "-" + end + "/" + size);
                })
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(chunk)
                .exchange((req, res) -> step(res.getStatusCode().value(), res.getHeaders(), () -> json(res)));
    }

    private Step step(int status, HttpHeaders headers, Supplier<JsonNode> body) {
        if (status == 200 || status == 201) {
            JsonNode video = body.get();
            String id = video == null ? "" : video.path("id").asText("");
            if (id.isBlank()) throw new SocialUploadException("youtube_upload_unavailable", true);
            return new Step(new PublishedVideo(id, "https://youtu.be/" + id), 0, false);
        }
        if (status == 308) return new Step(null, committed(headers.getFirst("Range")), false);
        if (status == 404 || status == 410) return new Step(null, 0, true);
        throw failure(status, body.get());
    }

    // Error bodies may be empty or non-JSON; classification then falls back to the status code.
    private static JsonNode json(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(JsonNode.class);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    // "Range: bytes=0-N" means bytes 0..N are stored; no header means nothing is stored yet.
    private static long committed(String range) {
        if (range == null || !range.startsWith("bytes=0-")) return 0;
        try {
            return Long.parseLong(range.substring("bytes=0-".length())) + 1;
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static SocialUploadException failure(int status, JsonNode body) {
        String reason = body == null ? "" : body.path("error").path("errors").path(0).path("reason").asText("");
        if (status == 401) {
            return reason.equals("youtubeSignupRequired")
                    ? new SocialUploadException("youtube_channel_required", false)
                    : new SocialUploadException("social_access_token_rejected", true);
        }
        if (status == 403) {
            return switch (reason) {
                case "quotaExceeded" -> new SocialUploadException("youtube_quota_exceeded", false);
                case "uploadLimitExceeded" -> new SocialUploadException("youtube_upload_limit_exceeded", false);
                default -> new SocialUploadException("youtube_upload_forbidden", false);
            };
        }
        if (status == 400) return new SocialUploadException("youtube_invalid_metadata", false);
        return new SocialUploadException("youtube_upload_unavailable", true);
    }

    private static RestClient createHttp() {
        // Redirects must stay off: 308 is the resumable-upload progress signal, not a redirect.
        var client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofMinutes(2));
        return RestClient.builder().requestFactory(factory).build();
    }

    private record Step(PublishedVideo video, long offset, boolean expired) {}
}
