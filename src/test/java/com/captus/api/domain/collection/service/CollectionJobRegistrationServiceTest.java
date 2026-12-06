package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.exception.CollectionActiveJobLimitExceededException;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.UserLockService;
import com.captus.api.domain.user.type.UserRole;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
    CollectionJobRegistrationService.class,
    CollectionJobRequesterRepository.class,
    UserLockService.class
})
class CollectionJobRegistrationServiceTest {

    @Autowired private CollectionJobRegistrationService service;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobRequesterRepository requesterRepository;
    @Autowired private UserRepository userRepository;

    @Test
    void reusesNonFailedJobForSameTarget() {
        Long userId = saveUser().getId();
        CollectionRequestResult created =
                service.register(vodTarget("14205098"), userId);

        CollectionRequestResult reused =
                service.register(vodTarget("14205098"), userId);

        assertThat(created.reused()).isFalse();
        assertThat(reused.reused()).isTrue();
        assertThat(reused.job().getId()).isEqualTo(created.job().getId());
        assertThat(jobRepository.count()).isEqualTo(1);
        assertThat(requesterRepository.exists(created.job().getId(), userId)).isTrue();
    }

    @Test
    void createsNewJobAfterPreviousJobFails() {
        Long userId = saveUser().getId();
        CollectionRequestResult failed =
                service.register(vodTarget("14205098"), userId);
        CollectionJob failedJob = failed.job();
        failedJob.fail("failed", Instant.parse("2026-07-22T05:00:00Z"));
        jobRepository.saveAndFlush(failedJob);

        CollectionRequestResult retried =
                service.register(vodTarget("14205098"), userId);

        assertThat(retried.reused()).isFalse();
        assertThat(retried.job().getId()).isNotEqualTo(failedJob.getId());
        assertThat(jobRepository.count()).isEqualTo(2);
    }

    @Test
    void separatesChatAndClipJobsForSameVod() {
        Long userId = saveUser().getId();
        CollectionTarget target = vodTarget("14205098");

        CollectionRequestResult chat =
                service.register(target, CollectionJobKind.CHAT, userId);
        CollectionRequestResult clip =
                service.register(target, CollectionJobKind.CLIP, userId);

        assertThat(chat.job().getId()).isNotEqualTo(clip.job().getId());
        assertThat(chat.job().getJobKind()).isEqualTo(CollectionJobKind.CHAT);
        assertThat(clip.job().getJobKind()).isEqualTo(CollectionJobKind.CLIP);
        assertThat(chat.job().getDeduplicationKey())
                .isEqualTo("CHAT:VOD:CHZZK:14205098");
        assertThat(clip.job().getDeduplicationKey())
                .isEqualTo("CLIP:VOD:CHZZK:14205098");
    }

    @Test
    void reusesSuccessfulClipJobInsteadOfStartingReanalysis() {
        Long userId = saveUser().getId();
        CollectionTarget target = vodTarget("14205098");
        CollectionRequestResult created =
                service.register(target, CollectionJobKind.CLIP, userId);
        created.job().succeed(Instant.parse("2026-08-06T01:02:03Z"));
        jobRepository.saveAndFlush(created.job());

        CollectionRequestResult reused =
                service.register(target, CollectionJobKind.CLIP, userId);

        assertThat(reused.reused()).isTrue();
        assertThat(reused.job().getId()).isEqualTo(created.job().getId());
        assertThat(jobRepository.count()).isEqualTo(1);
    }

    @Test
    void rejectsNewJobWhenUserAlreadyHasTwoActiveJobs() {
        Long userId = saveUser().getId();
        service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);

        assertThatThrownBy(() -> service.register(vodTarget("3"), userId))
                .isInstanceOf(CollectionActiveJobLimitExceededException.class);

        assertThat(jobRepository.count()).isEqualTo(2);
    }

    @Test
    void rejectsJoiningAnotherUsersActiveJobAtLimit() {
        Long userId = saveUser().getId();
        CollectionRequestResult others =
                service.register(vodTarget("3"), saveUser().getId());
        service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);

        assertThatThrownBy(() -> service.register(vodTarget("3"), userId))
                .isInstanceOf(CollectionActiveJobLimitExceededException.class);
        assertThatThrownBy(() -> service.findReusable(vodTarget("3"), userId))
                .isInstanceOf(CollectionActiveJobLimitExceededException.class);

        assertThat(requesterRepository.exists(others.job().getId(), userId)).isFalse();
    }

    @Test
    void reusesOwnActiveJobAtLimit() {
        Long userId = saveUser().getId();
        CollectionRequestResult first = service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);

        CollectionRequestResult reused = service.register(vodTarget("1"), userId);

        assertThat(reused.reused()).isTrue();
        assertThat(reused.job().getId()).isEqualTo(first.job().getId());
    }

    @Test
    void joinsFinishedJobAtLimit() {
        Long userId = saveUser().getId();
        CollectionRequestResult finished =
                service.register(vodTarget("3"), saveUser().getId());
        finished.job().succeed(Instant.parse("2026-08-06T01:02:03Z"));
        jobRepository.saveAndFlush(finished.job());
        service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);

        CollectionRequestResult joined = service.register(vodTarget("3"), userId);

        assertThat(joined.reused()).isTrue();
        assertThat(requesterRepository.exists(finished.job().getId(), userId)).isTrue();
    }

    @Test
    void acceptsNewJobAfterActiveJobFinishes() {
        Long userId = saveUser().getId();
        CollectionRequestResult first = service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);
        first.job().succeed(Instant.parse("2026-08-06T01:02:03Z"));
        jobRepository.saveAndFlush(first.job());

        CollectionRequestResult third = service.register(vodTarget("3"), userId);

        assertThat(third.reused()).isFalse();
    }

    private CollectionTarget vodTarget(String videoId) {
        return new CollectionTarget(
                CollectionType.VOD,
                StreamingPlatform.CHZZK,
                videoId,
                "https://chzzk.naver.com/video/" + videoId);
    }

    @Test
    void automaticRequestsBypassManualLimitWithoutRemovingIt() {
        Long userId = saveUser().getId();
        service.register(vodTarget("1"), userId);
        service.register(vodTarget("2"), userId);
        var automatic = service.registerAutomatic(vodTarget("3"), CollectionJobKind.CLIP, userId);
        assertThat(automatic.job().isAutomaticallyRequested()).isTrue();
        assertThat(requesterRepository.countActiveJobsByUserId(userId)).isEqualTo(2);
        assertThatThrownBy(() -> service.register(vodTarget("4"), userId))
                .isInstanceOf(CollectionActiveJobLimitExceededException.class);
        assertThatThrownBy(() -> service.register(vodTarget("3"), CollectionJobKind.CLIP, userId))
                .isInstanceOf(CollectionActiveJobLimitExceededException.class);
        assertThat(requesterRepository.isManuallyRequested(automatic.job().getId(), userId)).isFalse();
    }

    @Test
    void manualReuseOfAutomaticJobCountsOnceAndAutomaticReuseDoesNotEraseManualOrigin() {
        Long userId = saveUser().getId();
        var automatic = service.registerAutomatic(vodTarget("1"), CollectionJobKind.CLIP, userId);
        assertThat(requesterRepository.countActiveJobsByUserId(userId)).isZero();
        service.register(vodTarget("1"), CollectionJobKind.CLIP, userId);
        service.findReusableAutomatic(vodTarget("1"), CollectionJobKind.CLIP, userId);
        assertThat(requesterRepository.countActiveJobsByUserId(userId)).isOne();
        assertThat(requesterRepository.isManuallyRequested(automatic.job().getId(), userId)).isTrue();
        assertThat(jobRepository.count()).isOne();
    }

    private User saveUser() {
        String suffix = UUID.randomUUID().toString();
        return userRepository.saveAndFlush(
                User.builder()
                        .email(suffix + "@example.com")
                        .nickname(suffix)
                        .role(UserRole.USER)
                        .build());
    }
}
