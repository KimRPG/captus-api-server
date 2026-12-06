package com.captus.api.domain.chat.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisSummaryRepository;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.stream.type.StreamStatus;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(
        classes = CaptusApiServerApplication.class,
        properties = "spring.rabbitmq.listener.simple.auto-startup=false")
@AutoConfigureMockMvc
@Transactional
class ChatDashboardControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private ChatAnalysisJobRepository jobRepository;
    @Autowired private ChatAnalysisSummaryRepository summaryRepository;
    @Autowired private ChatMetricBucketRepository metricRepository;
    @Autowired private CollectionJobRepository collectionJobRepository;
    @Autowired private CollectionJobRequesterRepository requesterRepository;

    @Test
    void returnsDashboardSummaryWithoutTimeSeries() throws Exception {
        Stream stream = saveStream("dashboard", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveSummary(job, true);

        mockMvc.perform(
                        get("/api/streams/{streamId}/dashboard", stream.getId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.broadcastInfo.platform").value("CHZZK"))
                .andExpect(jsonPath("$.broadcastInfo.videoId").value("stream-dashboard"))
                .andExpect(jsonPath("$.broadcastInfo.title").value("stream"))
                .andExpect(jsonPath("$.broadcastInfo.channelId").value("channel-dashboard"))
                .andExpect(jsonPath("$.broadcastInfo.channelName").value("channel"))
                .andExpect(jsonPath("$.broadcastInfo.category").value("category"))
                .andExpect(
                        jsonPath("$.broadcastInfo.thumbnailUrl")
                                .value("https://example.com/thumbnail.jpg"))
                .andExpect(
                        jsonPath("$.broadcastInfo.vodUrl")
                                .value("https://chzzk.naver.com/video/stream-dashboard"))
                .andExpect(jsonPath("$.analysisRunId").value(job.getId().toString()))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.completed").value(true))
                .andExpect(jsonPath("$.totalMessageCount").value(120))
                .andExpect(jsonPath("$.totalSubscriptionCount").value(2))
                .andExpect(jsonPath("$.chatMetrics").doesNotExist())
                .andExpect(jsonPath("$.viewerCounts").doesNotExist());
    }

    @Test
    void hidesAllStreamDataFromUserWhoDidNotRequestCollection() throws Exception {
        Stream stream = saveStream("shared-dashboard", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveSummary(job, true);
        grantAccess(stream, saveUser("dashboard-requester"));
        User differentUser = saveUser("different-dashboard-reader");

        List<String> paths =
                List.of(
                        "/api/streams/" + stream.getId() + "/dashboard",
                        "/api/streams/" + stream.getId() + "/chat-metrics",
                        "/api/streams/chzzk/" + stream.getPlatformStreamId() + "/dashboard",
                        "/api/streams/chzzk/" + stream.getPlatformStreamId() + "/chat-metrics");

        for (String path : paths) {
            mockMvc.perform(get(path).with(authenticated(differentUser)))
                    .andExpect(status().isNotFound())
                    .andExpect(content().json("{\"code\":\"not_found\"}"));
        }
    }

    @Test
    void selectsConfiguredVersionInsteadOfStaleSuccessfulVersion() throws Exception {
        Stream stream = saveStream("configured-version", StreamStatus.ENDED);
        saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS, "v0");
        ChatAnalysisJob current =
                saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.RUNNING, "v1");

        mockMvc.perform(
                        get("/api/streams/{streamId}/dashboard", stream.getId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisRunId").value(current.getId().toString()))
                .andExpect(jsonPath("$.status").value("RUNNING"));
    }

    @Test
    void selectsNewestConfiguredSuccessBeforeNewerRunningJob() throws Exception {
        Stream stream = saveStream("success-priority", StreamStatus.ENDED);
        ChatAnalysisJob olderSuccess =
                saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveSummary(olderSuccess, true);
        ChatAnalysisJob newestSuccess =
                saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveSummary(newestSuccess, true);
        saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.RUNNING);

        mockMvc.perform(
                        get("/api/streams/{streamId}/dashboard", stream.getId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisRunId").value(newestSuccess.getId().toString()))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.completed").value(true));
    }

    @Test
    void returnsOrderedChatMetricBuckets() throws Exception {
        Stream stream = saveStream("metrics", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveMetric(stream, job, 120, 12);
        saveMetric(stream, job, 60, 6);

        mockMvc.perform(
                        get("/api/streams/{streamId}/chat-metrics", stream.getId())
                                .param("from", "0")
                                .param("to", "3600")
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bucketOffsetSeconds").value(60))
                .andExpect(jsonPath("$[0].messageCount").value(6))
                .andExpect(jsonPath("$[0].subscriptionCount").value(1))
                .andExpect(jsonPath("$[1].bucketOffsetSeconds").value(120))
                .andExpect(jsonPath("$[1].messageCount").value(12));
    }

    @Test
    void returnsAllChatMetricBucketsWhenRangeIsOmitted() throws Exception {
        Stream stream = saveStream("all-metrics", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveMetric(stream, job, 120, 12);
        saveMetric(stream, job, 60, 6);

        mockMvc.perform(
                        get("/api/streams/chzzk/{videoId}/chat-metrics", stream.getPlatformStreamId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bucketOffsetSeconds").value(60))
                .andExpect(jsonPath("$[1].bucketOffsetSeconds").value(120));
    }

    @Test
    void returnsDashboardUsingPlatformAndVideoId() throws Exception {
        Stream stream = saveStream("external-id", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveSummary(job, true);

        mockMvc.perform(
                        get("/api/streams/chzzk/{videoId}/dashboard", stream.getPlatformStreamId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisRunId").value(job.getId().toString()))
                .andExpect(jsonPath("$.totalMessageCount").value(120));
    }

    @Test
    void hidesIncompleteVodSummaryAndMetrics() throws Exception {
        Stream stream = saveStream("incomplete-vod", StreamStatus.ENDED);
        saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.QUEUED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.RUNNING);
        saveSummary(job, false);
        saveMetric(stream, job, 60, 6);

        mockMvc.perform(
                        get("/api/streams/{streamId}/dashboard", stream.getId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisRunId").value(job.getId().toString()))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.completed").value(false))
                .andExpect(jsonPath("$.totalMessageCount").doesNotExist());
        mockMvc.perform(
                        get("/api/streams/{streamId}/chat-metrics", stream.getId())
                                .param("from", "0")
                                .param("to", "60")
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void acceptsMaximumChatMetricRange() throws Exception {
        Stream stream = saveStream("maximum-range", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);
        saveMetric(stream, job, 86_400, 6);

        mockMvc.perform(
                        get("/api/streams/{streamId}/chat-metrics", stream.getId())
                                .param("from", "0")
                                .param("to", "86400")
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bucketOffsetSeconds").value(86_400));
    }

    @Test
    void returnsJsonNotFoundForMissingStreamDashboard() throws Exception {
        User user = saveUser("missing-dashboard");

        mockMvc.perform(
                        get("/api/streams/{streamId}/dashboard", 999_999L)
                                .with(authenticated(user)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("not_found"))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.stackTrace").doesNotExist());
    }

    @ParameterizedTest
    @MethodSource("invalidRanges")
    void rejectsInvalidMetricRange(String from, String to) throws Exception {
        Stream stream = saveStream("range-" + from + "-" + to, StreamStatus.ENDED);
        saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.SUCCESS);

        mockMvc.perform(
                        get("/api/streams/{streamId}/chat-metrics", stream.getId())
                                .param("from", from)
                                .param("to", to)
                                .with(authenticated(stream)))
                .andExpect(status().isBadRequest());
    }

    private static java.util.stream.Stream<Arguments> invalidRanges() {
        return java.util.stream.Stream.of(
                Arguments.of("-1", "10"),
                Arguments.of("10", "9"),
                Arguments.of("0", "86401"),
                Arguments.of(Integer.toString(Integer.MIN_VALUE), "0"),
                Arguments.of("0", Integer.toString(Integer.MAX_VALUE)));
    }

    private Stream saveStream(String suffix, StreamStatus status) {
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("channel-" + suffix)
                                .channelName("channel")
                                .build());
        return streamRepository.save(
                Stream.builder()
                        .channel(channel)
                        .platformStreamId("stream-" + suffix)
                        .title("stream")
                        .category("category")
                        .thumbnailUrl("https://example.com/thumbnail.jpg")
                        .vodUrl("https://chzzk.naver.com/video/stream-" + suffix)
                        .status(status)
                        .startedAt(Instant.parse("2026-07-12T00:00:00Z"))
                        .build());
    }

    private ChatAnalysisJob saveJob(
            Stream stream,
            ChatAnalysisSource source,
            ChatAnalysisStatus status) {
        return saveJob(stream, source, status, "v1");
    }

    private ChatAnalysisJob saveJob(
            Stream stream,
            ChatAnalysisSource source,
            ChatAnalysisStatus status,
            String analysisVersion) {
        return jobRepository.save(
                ChatAnalysisJob.builder()
                        .stream(stream)
                        .source(source)
                        .analysisVersion(analysisVersion)
                        .status(status)
                        .build());
    }

    private User saveUser(String suffix) {
        return userRepository.save(
                User.builder()
                        .email(suffix + "@example.com")
                        .nickname(suffix)
                        .role(UserRole.USER)
                        .build());
    }

    private void saveSummary(ChatAnalysisJob job, boolean completed) {
        summaryRepository.save(
                ChatAnalysisSummary.builder()
                        .analysisJob(job)
                        .totalMessageCount(120L)
                        .peakMessageCount(12)
                        .peakOffsetSeconds(60)
                        .totalDonationCount(3L)
                        .totalDonationAmount(15000L)
                        .totalSubscriptionCount(2L)
                        .averageMessageCount(6.0)
                        .completed(completed)
                        .build());
    }

    private void saveMetric(
            Stream stream,
            ChatAnalysisJob job,
            int offset,
            int messageCount) {
        metricRepository.save(
                ChatMetricBucket.builder()
                        .stream(stream)
                        .analysisJob(job)
                        .bucketOffsetSeconds(offset)
                        .windowSeconds(60)
                        .messageCount(messageCount)
                        .donationCount(1)
                        .donationAmountSum(1000L)
                        .subscriptionCount(1)
                        .build());
    }

    private RequestPostProcessor authenticated(Stream stream) {
        User user = saveUser("requester-" + UUID.randomUUID());
        grantAccess(stream, user);
        return authenticated(user);
    }

    private RequestPostProcessor authenticated(User user) {
        AuthenticatedUser principal = AuthenticatedUser.from(user);
        return authentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    private void grantAccess(Stream stream, User user) {
        ChatAnalysisJob analysisJob =
                jobRepository
                        .findFirstByStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                                stream.getId(), "v1")
                        .orElseThrow();
        userRepository.flush();
        CollectionJob collectionJob =
                collectionJobRepository.saveAndFlush(
                        CollectionJob.builder()
                                .type(CollectionType.VOD)
                                .platform(stream.getChannel().getPlatform())
                                .targetId(stream.getPlatformStreamId())
                                .targetUrl("https://example.com/" + stream.getPlatformStreamId())
                                .analysisJobId(analysisJob.getId())
                                .build());
        requesterRepository.add(collectionJob.getId(), user.getId());
    }

}
