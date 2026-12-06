package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.ObjectStorageProperties;
import jakarta.persistence.EntityNotFoundException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.ObjectMapper;

class ClipEditSourceLoaderTest {
    private final ClipEditProjectSourceLoader projects = mock(ClipEditProjectSourceLoader.class);
    private final ObjectStorageClient storage = mock(ObjectStorageClient.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ClipEditSourceLoader loader = new ClipEditSourceLoader(projects, storage,
            new ObjectStorageProperties("captus", "us-east-1", null, null, null, false, Duration.ofHours(1)), mapper);

    private CollectionJobClip clip() {
        return clip("s3://captus/clips/job/spike_150.edit.json");
    }

    private CollectionJobClip clip(String editS3Uri) {
        CollectionJobClip clip = mock(CollectionJobClip.class);
        when(clip.getCollectionJob()).thenReturn(CollectionJob.builder()
                .type(CollectionType.VOD).platform(StreamingPlatform.SOOP).targetId("103199566").build());
        when(clip.getEditS3Uri()).thenReturn(editS3Uri);
        when(clip.getStartSec()).thenReturn(130.0);
        when(clip.getEndSec()).thenReturn(160.0);
        when(clip.getSpikeSec()).thenReturn(150.0);
        when(projects.load(clip.getEditS3Uri())).thenReturn(Map.of(
                "canvas", Map.of("fps", 30),
                "tracks", List.of(Map.of("kind", "video", "role", "main", "clips", List.of(
                        Map.of("assetId", "clip", "startMs", 0, "endMs", 30000, "sourceInMs", 30000)))),
                "assets", Map.of("clip", Map.of("durationMs", 120000))));
        return clip;
    }

    private void transcript(String json) {
        when(storage.read("captus", "transcript/103199566_soop/150.json")).thenReturn(json.getBytes(StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @CsvSource({
        "S3://captus/clips/job/spike_150.edit.json, transcript/103199566_soop/150.json",
        "s3://captus/spike_150.edit.json, transcript/103199566_soop/150.json",
        "S3://captus/spike_150.edit.json, transcript/103199566_soop/150.json"
    })
    void loadsCaptionsForAllAcceptedEditUriForms(String editS3Uri, String transcriptKey) {
        var clip = clip(editS3Uri);
        when(storage.read("captus", transcriptKey)).thenReturn(
                "{\"start_s\":100,\"lines\":[[100,102,\"speaker\",\"자막\",[]]],\"reactions\":[]}"
                        .getBytes(StandardCharsets.UTF_8));

        var source = loader.load(clip);

        assertThat(source.captions()).hasSize(1);
        assertThat(source.captions().getFirst().text()).isEqualTo("자막");
        assertThat(source.captions().getFirst().startMs()).isZero();
        assertThat(source.captions().getFirst().endMs()).isEqualTo(2000);
        verify(storage).read("captus", transcriptKey);
    }

    @Test void mapsProducerTranscriptFromBroadcastTimeToMasterTime() {
        CollectionJobClip clip = clip();
        transcript("""
                {"start_s":100,"lines":[
                  [98,102,"speaker","앞부분",[[98,102,"앞부분"]]],
                  [158,164,"speaker","뒷부분",[]],
                  [219,224,"speaker","끝부분",[]]
                ],"reactions":[]}
                """);
        var source = loader.load(clip);
        assertThat(source.sourceStartMs()).isEqualTo(100000);
        assertThat(source.durationMs()).isEqualTo(120000);
        assertThat(source.captions()).hasSize(3);
        assertThat(source.captions().getFirst().startMs()).isZero();
        assertThat(source.captions().getFirst().endMs()).isEqualTo(2000);
        assertThat(source.captions().get(1).startMs()).isEqualTo(58000);
        assertThat(source.captions().getLast().endMs()).isEqualTo(120000);
        verify(storage).read("captus", "transcript/103199566_soop/150.json");
    }

    @Test void ordersAndClampsOverlappingSttAndSplitsReadableCaptions() {
        var clip = clip();
        transcript("""
                {"start_s":100,"lines":[[112,115,"speaker","다음 자막",[]],[100,113,"speaker","아주 긴 자막이 계속 이어지는 경우에도 문장 전체를 한꺼번에 화면에 표시하지 않도록 나눕니다",[]]],"reactions":[]}
                """);
        var source = loader.load(clip);
        assertThat(source.captions().size()).isGreaterThan(2);
        long end = 0;
        for (var cue : source.captions()) {
            assertThat(cue.startMs()).isGreaterThanOrEqualTo(end);
            assertThat(cue.text().codePointCount(0, cue.text().length())).isLessThanOrEqualTo(24);
            end = cue.endMs();
        }
    }

    @Test void distinguishesAnEmptySpeechRecordFromMissingTranscript() {
        var clip = clip();
        transcript("{\"start_s\":100,\"lines\":[],\"reactions\":[]}");
        assertThat(loader.load(clip).captions()).isEmpty();
        transcript("{\"start_s\":100,\"reactions\":[]}");
        assertThatThrownBy(() -> loader.load(clip)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test void missingObjectIsUnavailableAndAccessErrorsAreNotMaskedAsMissingCaptions() {
        var clip = clip();
        when(storage.read(anyString(), anyString())).thenThrow(S3Exception.builder().statusCode(404).build());
        assertThatThrownBy(() -> loader.load(clip)).isInstanceOf(EntityNotFoundException.class);
        doThrow(S3Exception.builder().statusCode(403).build()).when(storage).read(anyString(), anyString());
        assertThatThrownBy(() -> loader.load(clip)).isInstanceOf(S3Exception.class);
    }

    @Test void rejectsUnknownOriginBeforeReadingTranscript() {
        var clip = clip();
        when(clip.getStartSec()).thenReturn(null);
        assertThatThrownBy(() -> loader.load(clip)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(storage);
    }

    @Test void usesChzzkJobCoordinatesInsteadOfTheEditDirectory() {
        var clip = clip("s3://captus/custom/edit.json");
        when(clip.getCollectionJob()).thenReturn(CollectionJob.builder()
                .type(CollectionType.VOD).platform(StreamingPlatform.CHZZK).targetId("123456").build());
        when(storage.read("captus", "transcript/123456_chzzk/150.json"))
                .thenReturn("{\"start_s\":100,\"lines\":[],\"reactions\":[]}".getBytes(StandardCharsets.UTF_8));
        assertThat(loader.load(clip).captions()).isEmpty();
        verify(storage).read("captus", "transcript/123456_chzzk/150.json");
    }

    @Test void rejectsFractionalSurgeWithoutReadingAnotherSpikesTranscript() {
        var clip = clip();
        when(clip.getSpikeSec()).thenReturn(150.5);
        assertThatThrownBy(() -> loader.load(clip)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(storage);
    }
}
