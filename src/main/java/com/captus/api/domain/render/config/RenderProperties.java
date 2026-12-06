package com.captus.api.domain.render.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.render")
public record RenderProperties(String internalToken, String rendererOrigin) {

    public RenderProperties {
        internalToken = internalToken == null ? "" : internalToken;
        rendererOrigin = rendererOrigin == null ? "" : rendererOrigin;
        if (!internalToken.isEmpty() && !internalToken.matches("[A-Za-z0-9_-]{32,256}")) {
            throw new IllegalArgumentException(
                    "Render internal token must be 32-256 URL-safe characters");
        }
        if (!rendererOrigin.isEmpty()) {
            URI origin = URI.create(rendererOrigin);
            if (internalToken.isEmpty()
                    || origin.getHost() == null
                    || !("https".equals(origin.getScheme()) || "http".equals(origin.getScheme()))
                    || origin.getUserInfo() != null
                    || origin.getQuery() != null
                    || origin.getFragment() != null
                    || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
                throw new IllegalArgumentException(
                        "Render reconciliation requires a token and trusted renderer origin");
            }
        }
    }

    @Override
    public String toString() {
        return "RenderProperties[internalToken=REDACTED, rendererOrigin=" + rendererOrigin + "]";
    }
}
