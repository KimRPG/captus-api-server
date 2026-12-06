package com.captus.api.domain.collection.service;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.collection.exception.CollectionActiveJobLimitExceededException;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
        properties = {
                "spring.datasource.url="
                        + "jdbc:tc:postgresql:17-alpine:///collection_request_concurrency"
                        + "?TC_DAEMON=true",
            "spring.rabbitmq.listener.simple.auto-startup=false"
        })
class CollectionRequestConcurrencyIntegrationTest {

    @Autowired private CollectionRequestService service;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobRequesterRepository requesterRepository;
    @Autowired private UserRepository userRepository;
    @MockitoBean private CollectionJobRequestDispatcher requestDispatcher;

    @Test
    void createsOnlyOneJobForConcurrentDuplicateRequests() throws Exception {
        Long userId = saveUser().getId();
        CyclicBarrier requestStart = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<CollectionRequestResult> first =
                    executor.submit(
                            () -> {
                                awaitBarrier(requestStart);
                                return service.request(
                                        "https://chzzk.naver.com/video/14205098", userId);
                            });
            Future<CollectionRequestResult> second =
                    executor.submit(
                            () -> {
                                awaitBarrier(requestStart);
                                return service.request(
                                        "https://chzzk.naver.com/video/14205098", userId);
                            });

            CollectionRequestResult firstResult = first.get(10, SECONDS);
            CollectionRequestResult secondResult = second.get(10, SECONDS);

            assertThat(firstResult.job().getId()).isEqualTo(secondResult.job().getId());
            assertThat(firstResult.reused() || secondResult.reused()).isTrue();
            assertThat(jobRepository.count()).isOne();
            verify(requestDispatcher, times(1))
                    .dispatch(
                            argThat(
                                    job ->
                                            job.getId()
                                                    .equals(
                                                            firstResult
                                                                    .job()
                                                                    .getId())));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void acceptsOnlyTwoActiveJobsForConcurrentRequests() throws Exception {
        Long userId = saveUser().getId();
        // 테스트 커넥션 풀이 2개라, 활성 작업 1개를 먼저 만들어야 락 없이는 한도를 넘는다.
        service.request("https://chzzk.naver.com/video/15205090", userId);
        int requestCount = 4;
        CyclicBarrier requestStart = new CyclicBarrier(requestCount);
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        try {
            List<Future<CollectionRequestResult>> requests = new ArrayList<>();
            for (int index = 0; index < requestCount; index++) {
                String url = "https://chzzk.naver.com/video/1520510" + index;
                requests.add(
                        executor.submit(
                                () -> {
                                    requestStart.await(5, SECONDS);
                                    return service.request(url, userId);
                                }));
            }

            int rejected = 0;
            for (Future<CollectionRequestResult> request : requests) {
                try {
                    request.get(10, SECONDS);
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause())
                            .isInstanceOf(
                                    CollectionActiveJobLimitExceededException.class);
                    rejected++;
                }
            }

            assertThat(rejected).isEqualTo(3);
            assertThat(requesterRepository.countActiveJobsByUserId(userId)).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    private void awaitBarrier(CyclicBarrier barrier) throws Exception {
        assertThat(barrier.await(5, SECONDS)).isBetween(0, 1);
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
