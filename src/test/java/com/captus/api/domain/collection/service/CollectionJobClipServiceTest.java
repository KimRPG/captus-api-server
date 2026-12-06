package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.dto.PipelineClipPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(CollectionJobClipService.class)
class CollectionJobClipServiceTest {

    @Autowired private CollectionJobClipService service;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobClipRepository clipRepository;
    @MockitoBean private CollectionJobStateService stateService;

    @Test
    void upsertsSamePipelineClipWithinCollectionJob() {
        CollectionJob job =
                jobRepository.saveAndFlush(
                        CollectionJob.builder()
                                .jobKind(CollectionJobKind.CLIP)
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId("14344493")
                                .targetUrl(
                                        "https://chzzk.naver.com/video/14344493")
                                .deduplicationKey("CLIP:VOD:CHZZK:14344493")
                                .build());

        service.upsert(
                job,
                List.of(
                        new PipelineClipPayload(
                                "spike_10",
                                10.0,
                                5.0,
                                30.0,
                                "이전 제목",
                                "이전 요약",
                                7,
                                null,
                                "s3://captus/clips/spike_10.edit.json",
                                null)));
        CollectionJobClip prepared = clipRepository
                .findByCollectionJobIdAndClipId(job.getId(), "spike_10").orElseThrow();
        prepared.completeEditProjectPreparation(2, Instant.parse("2026-11-03T12:00:00Z"));
        clipRepository.flush();
        service.upsert(
                job,
                List.of(
                        new PipelineClipPayload(
                                "spike_10",
                                10.0,
                                4.5,
                                31.0,
                                "늙어서 틀챔스에 눈물",
                                "직장에서 은어로 텃세를 겪은 이야기",
                                9,
                                "s3://captus/clips/spike_10.mp4",
                                "s3://captus/clips/spike_10.edit.json",
                                "s3://captus/clips/spike_10.jpg")));
        clipRepository.flush();

        List<CollectionJobClip> clips =
                clipRepository.findAllByCollectionJobIdOrderBySpikeSecAsc(
                        job.getId());
        assertThat(clips).hasSize(1);
        assertThat(clips.getFirst().getStartSec()).isEqualTo(4.5);
        assertThat(clips.getFirst().getTitle()).isEqualTo("늙어서 틀챔스에 눈물");
        assertThat(clips.getFirst().getSummary())
                .isEqualTo("직장에서 은어로 텃세를 겪은 이야기");
        assertThat(clips.getFirst().getScore()).isEqualTo(9);
        assertThat(clips.getFirst().getS3Uri())
                .isEqualTo("s3://captus/clips/spike_10.mp4");
        assertThat(clips.getFirst().getEditS3Uri())
                .isEqualTo("s3://captus/clips/spike_10.edit.json");
        assertThat(clips.getFirst().getThumbnailS3Uri())
                .isEqualTo("s3://captus/clips/spike_10.jpg");
        assertThat(clips.getFirst().getEditDocumentVersion()).isEqualTo(2);
        assertThat(clips.getFirst().getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
    }
}
