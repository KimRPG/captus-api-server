package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import com.captus.api.global.objectstorage.PresignedObjectUrl;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClipEditProjectV2MediaService {

    private static final Set<String> PLATFORM_ICONS = Set.of(
            "/platform/chzzk.svg", "/platform/soop.svg", "/platform/youtube.svg");

    private final ObjectDownloadUrlSigner urlSigner;

    public void requireOwnedSources(Map<String, Object> project, Map<String, Object> original) {
        Map<?, ?> sources = (Map<?, ?>) project.get("mediaSources");
        Map<?, ?> originalSources = (Map<?, ?>) original.get("mediaSources");
        Map<?, ?> assets = (Map<?, ?>) ((Map<?, ?>) project.get("document")).get("assets");
        Map<?, ?> originalAssets =
                (Map<?, ?>) ((Map<?, ?>) original.get("document")).get("assets");
        for (Map.Entry<?, ?> entry : sources.entrySet()) {
            Map<?, ?> asset = (Map<?, ?>) assets.get(entry.getKey());
            Map<?, ?> originalAsset = (Map<?, ?>) originalAssets.get(entry.getKey());
            if (originalAsset == null) {
                require(PLATFORM_ICONS.contains(entry.getValue())
                        && "image".equals(asset.get("kind"))
                        && sameNumber(asset.get("width"), 24)
                        && sameNumber(asset.get("height"), 24));
            } else {
                require(entry.getValue().equals(originalSources.get(entry.getKey())));
                require(asset.get("kind").equals(originalAsset.get("kind")));
                for (String field : List.of("durationMs", "width", "height")) {
                    require(sameNumber(asset.get(field), originalAsset.get(field)));
                }
            }
        }
    }

    public ResolvedMedia resolve(Map<String, Object> project, String sourceS3Uri) {
        URI base = URI.create(sourceS3Uri);
        String parentPath = base.getPath().substring(0, base.getPath().lastIndexOf('/') + 1);
        Map<String, String> urls = new LinkedHashMap<>();
        Instant expiresAt = null;
        Map<?, ?> sources = (Map<?, ?>) project.get("mediaSources");
        for (Map.Entry<?, ?> entry : sources.entrySet()) {
            String assetId = (String) entry.getKey();
            String source = (String) entry.getValue();
            if (PLATFORM_ICONS.contains(source)) {
                urls.put(assetId, source);
                continue;
            }
            URI resolved = base.resolve(source).normalize();
            require("s3".equals(resolved.getScheme())
                    && base.getHost().equals(resolved.getHost())
                    && resolved.getPath().startsWith(parentPath)
                    && resolved.getQuery() == null && resolved.getFragment() == null);
            PresignedObjectUrl signed = urlSigner.sign(resolved.toString());
            urls.put(assetId, signed.url());
            if (expiresAt == null || signed.expiresAt().isBefore(expiresAt)) {
                expiresAt = signed.expiresAt();
            }
        }
        return new ResolvedMedia(Map.copyOf(urls), expiresAt);
    }

    private boolean sameNumber(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left instanceof Number a && right instanceof Number b
                && Double.compare(a.doubleValue(), b.doubleValue()) == 0;
    }

    private void require(boolean valid) {
        if (!valid) {
            throw new InvalidClipEditProjectException();
        }
    }

    public record ResolvedMedia(Map<String, String> urls, Instant expiresAt) {}
}
