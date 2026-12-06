package com.captus.api.domain.social.service.oauth;

import com.captus.api.domain.social.config.SocialProperties;
import com.captus.api.domain.social.type.SocialProvider;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class SocialOauthClient {
    private final SocialProperties properties;
    private final Clock clock;
    private final RestClient http;

    @Autowired
    public SocialOauthClient(SocialProperties properties, Clock clock) {
        this(properties, clock, createHttp());
    }

    SocialOauthClient(SocialProperties properties, Clock clock, RestClient http) {
        this.properties = properties; this.clock = clock; this.http = http;
    }

    public boolean configured(SocialProvider provider) {
        var p = properties.providers() == null ? null : properties.providers().get(provider);
        return p != null && nonblank(p.clientId()) && nonblank(p.clientSecret())
                && validCallback(p.callbackUri(), provider);
    }

    public List<String> scopes(SocialProvider provider) {
        return switch (provider) {
            case YOUTUBE -> List.of("https://www.googleapis.com/auth/youtube.upload", "https://www.googleapis.com/auth/youtube.readonly");
            case INSTAGRAM -> List.of("instagram_business_basic", "instagram_business_content_publish");
            case THREADS -> List.of("threads_basic", "threads_content_publish");
            case TIKTOK -> List.of("user.info.basic", "video.publish");
            case X -> List.of("tweet.read", "users.read", "tweet.write", "media.write", "offline.access");
        };
    }

    public URI authorizationUri(SocialProvider provider, SocialOauthStateService.Pending pending) {
        var p = configuration(provider);
        Map<String, String> params = new LinkedHashMap<>();
        params.put(provider == SocialProvider.TIKTOK ? "client_key" : "client_id", p.clientId());
        params.put("redirect_uri", p.callbackUri().toString());
        params.put("response_type", "code");
        params.put("state", pending.state());
        params.put("scope", String.join(provider == SocialProvider.YOUTUBE || provider == SocialProvider.X ? " " : ",", scopes(provider)));
        if (pkce(provider)) {
            params.put("code_challenge", SocialOauthStateService.challenge(pending.verifier()));
            params.put("code_challenge_method", "S256");
        }
        if (provider == SocialProvider.YOUTUBE) {
            params.put("access_type", "offline");
            params.put("prompt", "consent select_account");
        }
        if (provider == SocialProvider.INSTAGRAM) {
            params.put("enable_fb_login", "0");
            params.put("force_authentication", "1");
        }
        return uri(switch (provider) {
            case YOUTUBE -> "https://accounts.google.com/o/oauth2/v2/auth";
            case INSTAGRAM -> "https://www.instagram.com/oauth/authorize";
            case THREADS -> "https://threads.net/oauth/authorize";
            case TIKTOK -> "https://www.tiktok.com/v2/auth/authorize/";
            case X -> "https://x.com/i/oauth2/authorize";
        }, params);
    }

    public SocialAuthorization exchange(SocialProvider provider, String code, String verifier) {
        var p = configuration(provider);
        if (!nonblank(code) || code.length() > 8192) throw failure();
        try {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "authorization_code");
            form.add("code", code);
            form.add("redirect_uri", p.callbackUri().toString());
            if (pkce(provider)) form.add("code_verifier", verifier);
            if (provider != SocialProvider.X) {
                form.add(provider == SocialProvider.TIKTOK ? "client_key" : "client_id", p.clientId());
                form.add("client_secret", p.clientSecret());
            }
            var request = http.post().uri(switch (provider) {
                case YOUTUBE -> "https://oauth2.googleapis.com/token";
                case INSTAGRAM -> "https://api.instagram.com/oauth/access_token";
                case THREADS -> "https://graph.threads.net/oauth/access_token";
                case TIKTOK -> "https://open.tiktokapis.com/v2/oauth/token/";
                case X -> "https://api.x.com/2/oauth2/token";
            }).contentType(MediaType.APPLICATION_FORM_URLENCODED);
            if (provider == SocialProvider.X) request.headers(h -> h.setBasicAuth(p.clientId(), p.clientSecret()));
            JsonNode token = request.body(form).retrieve().body(JsonNode.class);
            if (token == null) throw failure();
            // Instagram may wrap the single authorization result in data[].
            if (provider == SocialProvider.INSTAGRAM && token.path("data").isArray()) {
                if (token.has("access_token") || token.path("data").size() != 1) throw failure();
                token = token.path("data").get(0);
            }
            String access = required(token, "access_token");
            String refresh = optional(token, "refresh_token");
            Instant expires = expiry(token, "expires_in");
            Instant refreshExpires = expiry(token, "refresh_expires_in");
            String granted = grants(token);
            if (!granted.isBlank() && !Arrays.asList(granted.split(" ")).containsAll(scopes(provider))) {
                throw new SocialOauthException("social_scope_missing");
            }
            if (provider == SocialProvider.INSTAGRAM || provider == SocialProvider.THREADS) {
                String host = provider == SocialProvider.INSTAGRAM ? "https://graph.instagram.com" : "https://graph.threads.net";
                String grant = provider == SocialProvider.INSTAGRAM ? "ig_exchange_token" : "th_exchange_token";
                JsonNode extended = get(uri(host + "/access_token", Map.of("grant_type", grant,
                        "client_secret", p.clientSecret(), "access_token", access)), null);
                access = required(extended, "access_token");
                expires = expiry(extended, "expires_in");
                if (expires == null) throw failure();
            }
            String account;
            String display;
            String image;
            switch (provider) {
                case YOUTUBE -> {
                    JsonNode channels = get(URI.create("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true"), access).path("items");
                    if (!channels.isArray() || channels.size() != 1) throw new SocialOauthException("youtube_channel_required");
                    account = required(channels.get(0), "id");
                    display = required(channels.get(0).path("snippet"), "title");
                    image = optional(channels.get(0).path("snippet").path("thumbnails").path("default"), "url");
                }
                case INSTAGRAM -> {
                    JsonNode profile = get(URI.create("https://graph.instagram.com/me?fields=user_id,username,profile_picture_url"), access);
                    account = required(profile, "user_id");
                    display = required(profile, "username");
                    image = optional(profile, "profile_picture_url");
                }
                case THREADS -> {
                    JsonNode profile = get(URI.create("https://graph.threads.net/me?fields=id,username,threads_profile_picture_url"), access);
                    account = required(profile, "id"); display = required(profile, "username");
                    image = optional(profile, "threads_profile_picture_url");
                }
                case TIKTOK -> {
                    JsonNode result = get(URI.create("https://open.tiktokapis.com/v2/user/info/?fields=open_id,display_name,avatar_url"), access);
                    if (!"ok".equals(result.path("error").path("code").asText())) throw failure();
                    JsonNode profile = result.path("data").path("user");
                    account = required(profile, "open_id"); display = required(profile, "display_name");
                    image = optional(profile, "avatar_url");
                    if (!account.equals(required(token, "open_id"))) throw failure();
                }
                case X -> {
                    JsonNode profile = get(URI.create("https://api.x.com/2/users/me?user.fields=profile_image_url"), access).path("data");
                    account = required(profile, "id"); display = required(profile, "username");
                    image = optional(profile, "profile_image_url");
                }
                default -> throw failure();
            }
            if (account.length() > 255 || display.length() > 255) throw failure();
            return new SocialAuthorization(account, display, profileImage(image), access, refresh, expires, refreshExpires, granted);
        } catch (RestClientException | IllegalArgumentException exception) {
            // Never include provider bodies, request URLs, codes, or tokens in errors/logs.
            throw failure();
        }
    }

    public SocialToken refresh(SocialProvider provider, String accessToken, String refreshToken) {
        var p = configuration(provider);
        try {
            JsonNode token;
            if (provider == SocialProvider.INSTAGRAM || provider == SocialProvider.THREADS) {
                // Meta long-lived tokens refresh themselves; there is no separate refresh token.
                String host = provider == SocialProvider.INSTAGRAM ? "https://graph.instagram.com" : "https://graph.threads.net";
                String grant = provider == SocialProvider.INSTAGRAM ? "ig_refresh_token" : "th_refresh_token";
                token = get(uri(host + "/refresh_access_token", Map.of("grant_type", grant, "access_token", accessToken)), null);
            } else {
                if (!nonblank(refreshToken)) throw new SocialOauthException("social_reauth_required");
                var form = new LinkedMultiValueMap<String, String>();
                form.add("grant_type", "refresh_token");
                form.add("refresh_token", refreshToken);
                if (provider != SocialProvider.X) {
                    form.add(provider == SocialProvider.TIKTOK ? "client_key" : "client_id", p.clientId());
                    form.add("client_secret", p.clientSecret());
                }
                var request = http.post().uri(switch (provider) {
                    case YOUTUBE -> "https://oauth2.googleapis.com/token";
                    case TIKTOK -> "https://open.tiktokapis.com/v2/oauth/token/";
                    case X -> "https://api.x.com/2/oauth2/token";
                    default -> throw failure();
                }).contentType(MediaType.APPLICATION_FORM_URLENCODED);
                if (provider == SocialProvider.X) request.headers(h -> h.setBasicAuth(p.clientId(), p.clientSecret()));
                token = request.body(form).retrieve().body(JsonNode.class);
                if (token == null) throw failure();
            }
            return new SocialToken(required(token, "access_token"), optional(token, "refresh_token"),
                    expiry(token, "expires_in"), expiry(token, "refresh_expires_in"));
        } catch (HttpClientErrorException exception) {
            int status = exception.getStatusCode().value();
            if (status == 400 || status == 401) {
                try {
                    var error = JsonMapper.builder().build().readTree(exception.getResponseBodyAsString());
                    if (error != null && "invalid_grant".equals(error.path("error").asText())) {
                        throw new SocialOauthException("social_reauth_required");
                    }
                } catch (tools.jackson.core.JacksonException ignored) {
                    // Provider response bodies and credentials must never reach logs.
                }
            }
            throw failure();
        } catch (RestClientException | IllegalArgumentException exception) {
            throw failure();
        }
    }

    private JsonNode get(URI uri, String token) {
        var request = http.get().uri(uri);
        if (token != null) request.headers(h -> h.setBearerAuth(token));
        JsonNode result = request.retrieve().body(JsonNode.class);
        if (result == null) throw failure();
        return result;
    }

    private String grants(JsonNode token) {
        var result = new TreeSet<String>();
        JsonNode value = token.has("scope") ? token.path("scope") : token.path("permissions");
        if (value.isArray()) {
            for (JsonNode entry : value) if (entry.isTextual()) result.add(entry.asText());
        } else if (value.isTextual()) {
            result.addAll(Arrays.asList(value.asText().split("[ ,]+")));
        }
        result.remove("");
        // An absent grant list remains unknown; never claim requested scopes were granted.
        return String.join(" ", result);
    }

    private Instant expiry(JsonNode node, String field) {
        long seconds = node.path(field).asLong(0);
        return seconds > 0 ? clock.instant().plusSeconds(seconds) : null;
    }

    private SocialProperties.Provider configuration(SocialProvider provider) {
        if (!configured(provider)) throw new SocialOauthException("social_provider_not_configured");
        return properties.providers().get(provider);
    }

    private boolean validCallback(URI callback, SocialProvider provider) {
        if (callback == null || callback.getHost() == null || callback.getFragment() != null
                || callback.getQuery() != null || callback.getUserInfo() != null) return false;
        if ("https".equals(callback.getScheme())) return true;
        return provider != SocialProvider.TIKTOK && "http".equals(callback.getScheme())
                && List.of("localhost", "127.0.0.1").contains(callback.getHost());
    }

    private static boolean pkce(SocialProvider provider) {
        return provider == SocialProvider.YOUTUBE || provider == SocialProvider.X;
    }
    // Profile images are cosmetic: drop anything that is not a plain https URL instead of failing.
    private static String profileImage(String value) {
        if (value == null || value.length() > 2048) return null;
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean nonblank(String s) { return s != null && !s.isBlank(); }
    private static String optional(JsonNode node, String field) {
        String s = node.path(field).asText(""); return nonblank(s) ? s : null;
    }
    private static String required(JsonNode node, String field) {
        String s = optional(node, field); if (s == null) throw failure(); return s;
    }
    private static SocialOauthException failure() { return new SocialOauthException("social_provider_error"); }

    static URI uri(String endpoint, Map<String, String> params) {
        var builder = UriComponentsBuilder.fromUriString(endpoint);
        params.forEach((k, v) -> builder.queryParam(k, "{" + k + "}"));
        return builder.encode().buildAndExpand(params).toUri();
    }

    private static RestClient createHttp() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5)); factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).build();
    }
}
