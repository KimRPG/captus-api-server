package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.ClipEditSourceResponse;
import com.captus.api.domain.collection.dto.ClipEditSourceResponse.Caption;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.ObjectStorageProperties;
import jakarta.persistence.EntityNotFoundException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.ObjectMapper;

/** Resolves STT against the immutable, original edit document, never a user-edited range. */
@Component
@RequiredArgsConstructor
public class ClipEditSourceLoader {
    private final ClipEditProjectSourceLoader projectLoader;
    private final ObjectStorageClient storage;
    private final ObjectStorageProperties properties;
    private final ObjectMapper mapper;

    public ClipEditSourceResponse load(CollectionJobClip clip) {
        Map<String, Object> original = projectLoader.load(clip.getEditS3Uri());
        List<?> tracks = (List<?>) original.get("tracks");
        List<Map<?, ?>> mainClips = new ArrayList<>();
        for (Object value : tracks) {
            Map<?, ?> track = (Map<?, ?>) value;
            if ("main".equals(track.get("role")) && "video".equals(track.get("kind"))) {
                for (Object item : (List<?>) track.get("clips")) mainClips.add((Map<?, ?>) item);
            }
        }
        if (mainClips.size() != 1 || clip.getStartSec() == null || clip.getEndSec() == null || clip.getSpikeSec() == null) throw unavailable();
        Map<?, ?> main = mainClips.getFirst();
        String assetId = (String) main.get("assetId");
        Map<?, ?> asset = (Map<?, ?>) ((Map<?, ?>) original.get("assets")).get(assetId);
        long duration = milliseconds(asset.get("durationMs"));
        long sourceIn = milliseconds(main.get("sourceInMs"));
        if (milliseconds(main.get("startMs")) != 0 ||
                Math.abs(milliseconds(main.get("endMs")) - (seconds(clip.getEndSec()) - seconds(clip.getStartSec()))) > 2) throw unavailable();
        long sourceStart = seconds(clip.getStartSec()) - sourceIn;
        if (sourceStart < 0 || duration <= 0) throw unavailable();

        // captus-clip keys.transcript: one JSON object per VOD/spike, independent of edit URI.
        URI uri = URI.create(clip.getEditS3Uri());
        if (!"s3".equalsIgnoreCase(uri.getScheme()) || !properties.bucket().equals(uri.getHost())) throw unavailable();
        CollectionJob job = clip.getCollectionJob();
        if (job == null || job.getType() != CollectionType.VOD || job.getPlatform() == null
                || job.getTargetId() == null || !job.getTargetId().matches("[0-9]+")) throw unavailable();
        long surge = milliseconds(clip.getSpikeSec());
        String transcriptKey = "transcript/" + job.getTargetId() + "_"
                + job.getPlatform().name().toLowerCase(Locale.ROOT) + "/" + surge + ".json";
        byte[] bytes;
        try {
            bytes = storage.read(uri.getHost(), transcriptKey);
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) throw unavailable();
            throw exception;
        }
        if (bytes.length > 16 * 1024 * 1024) throw unavailable();
        Map<?, ?> record = mapper.readValue(bytes, Map.class);
        if (record == null || !(record.get("lines") instanceof List<?> lines)) throw unavailable();
        // transcriptfile stores VOD-absolute seconds, not offsets from start_s.
        seconds(record.get("start_s"));
        List<Caption> cues = new ArrayList<>();
        int index = 0;
        for (Object value : lines) {
            if (!(value instanceof List<?> line) || line.size() != 5
                    || !(line.get(2) instanceof String) || !(line.get(3) instanceof String text)
                    || !(line.get(4) instanceof List<?>)) throw unavailable();
            long start = Math.max(0, seconds(line.get(0)) - sourceStart);
            long end = Math.min(duration, seconds(line.get(1)) - sourceStart);
            String id = "stt-" + index++;
            if (start < end && !text.isBlank()) cues.add(new Caption(id, start, end, text.strip()));
        }
        cues.sort(Comparator.comparingLong(Caption::startMs).thenComparingLong(Caption::endMs));
        long minimumMs = Math.max(1, 1000 / milliseconds(((Map<?, ?>) original.get("canvas")).get("fps")));
        List<Caption> result = new ArrayList<>();
        for (int i = 0; i < cues.size(); i++) {
            Caption cue = cues.get(i);
            long end = i + 1 < cues.size() ? Math.min(cue.endMs(), cues.get(i + 1).startMs()) : cue.endMs();
            if (end - cue.startMs() < minimumMs) continue;
            appendReadableCues(result, cue, end, minimumMs);
        }
        if (result.size() > 5000) throw unavailable();
        return new ClipEditSourceResponse(assetId, sourceStart, duration, List.copyOf(result));
    }

    // Preserve words where possible, with a 24-codepoint safety net for a long STT segment.
    private void appendReadableCues(List<Caption> result, Caption cue, long end, long minimumMs) {
        List<String> pieces = new ArrayList<>();
        String remaining = cue.text();
        while (remaining.codePointCount(0, remaining.length()) > 24) {
            int limit = remaining.offsetByCodePoints(0, 24);
            int space = remaining.lastIndexOf(' ', limit);
            int boundary = space > 0 ? space : limit;
            pieces.add(remaining.substring(0, boundary).strip());
            remaining = remaining.substring(boundary).strip();
        }
        if (!remaining.isBlank()) pieces.add(remaining);
        if ((end - cue.startMs()) / pieces.size() < minimumMs) {
            result.add(new Caption(cue.id(), cue.startMs(), end, cue.text()));
            return;
        }
        for (int i = 0; i < pieces.size(); i++) {
            long start = cue.startMs() + (end - cue.startMs()) * i / pieces.size();
            long finish = cue.startMs() + (end - cue.startMs()) * (i + 1) / pieces.size();
            result.add(new Caption(cue.id() + "-" + i, start, finish, pieces.get(i)));
        }
    }

    private long seconds(Object value) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0 || number.doubleValue() > 9_007_199_254_740d) throw unavailable();
        return Math.round(number.doubleValue() * 1000);
    }

    private long milliseconds(Object value) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0 || number.doubleValue() != Math.rint(number.doubleValue())) throw unavailable();
        return number.longValue();
    }

    private EntityNotFoundException unavailable() {
        return new EntityNotFoundException("Clip source captions are unavailable");
    }
}
