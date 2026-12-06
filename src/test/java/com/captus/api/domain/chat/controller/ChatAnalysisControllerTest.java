package com.captus.api.domain.chat.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(
        classes = CaptusApiServerApplication.class,
        properties = {
            "spring.rabbitmq.listener.simple.auto-startup=false"
        })
@AutoConfigureMockMvc
@Transactional
class ChatAnalysisControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private ChatAnalysisJobRepository jobRepository;
    @Autowired private CollectionJobRepository collectionJobRepository;
    @Autowired private CollectionJobRequesterRepository requesterRepository;

    @Test
    void rejectsRemovedChatAnalysisRequestEndpoint() throws Exception {
        mockMvc.perform(
                        post("/api/streams/1/chat-analysis")
                                .with(authenticated(saveUser("removed-request")))
                                .with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void returnsJobProgressWithoutFailureDetailsOrSecrets() throws Exception {
        Stream stream = saveStream("job", StreamStatus.ENDED);
        ChatAnalysisJob job =
                ChatAnalysisJob.builder()
                        .stream(stream)
                        .source(ChatAnalysisSource.VOD)
                        .analysisVersion("v1")
                        .status(ChatAnalysisStatus.FAILED)
                        .processedMessageCount(120L)
                        .lastProcessedOffsetSeconds(360)
                        .errorMessage("stack trace secret-token")
                        .build();
        jobRepository.save(job);

        mockMvc.perform(
                        get("/api/chat-analysis/{analysisRunId}", job.getId())
                                .with(authenticated(stream)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisRunId").value(job.getId().toString()))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.processedMessageCount").value(120))
                .andExpect(jsonPath("$.lastProcessedOffsetSeconds").value(360))
                .andExpect(jsonPath("$.errorMessage").doesNotExist())
                .andExpect(jsonPath("$.stackTrace").doesNotExist())
                .andExpect(jsonPath("$.userHashSecret").doesNotExist());
    }

    @Test
    void rejectsUnauthenticatedRequestWithJson() throws Exception {
        Stream stream = saveStream("unauthenticated", StreamStatus.ENDED);

        ChatAnalysisJob job =
                saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.QUEUED);

        mockMvc.perform(get("/api/chat-analysis/{analysisRunId}", job.getId()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"code\":\"unauthorized\"}"));
    }

    @Test
    void hidesAnalysisJobFromUserWhoDidNotRequestCollection() throws Exception {
        Stream stream = saveStream("shared", StreamStatus.ENDED);
        ChatAnalysisJob job = saveJob(stream, ChatAnalysisSource.VOD, ChatAnalysisStatus.QUEUED);
        grantAccess(stream, saveUser("job-requester"));
        User differentUser = saveUser("different");

        mockMvc.perform(
                        get("/api/chat-analysis/{analysisRunId}", job.getId())
                                .with(authenticated(differentUser)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"code\":\"not_found\"}"));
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
                        .status(status)
                        .startedAt(Instant.parse("2026-07-12T00:00:00Z"))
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

    private ChatAnalysisJob saveJob(
            Stream stream, ChatAnalysisSource source, ChatAnalysisStatus status) {
        return jobRepository.save(
                ChatAnalysisJob.builder()
                        .stream(stream)
                        .source(source)
                        .analysisVersion("v1")
                        .status(status)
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
                        .orElseGet(
                                () ->
                                        saveJob(
                                                stream,
                                                ChatAnalysisSource.VOD,
                                                ChatAnalysisStatus.FAILED));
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
