package com.captus.api.domain.user.service;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class OauthLoginConcurrencyIntegrationTest {

    @Autowired
    private OauthLoginService service;

    @Autowired
    private UserRepository userRepository;

    @MockitoSpyBean
    private OauthAccountRepository oauthAccountRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanDatabase() {
        oauthAccountRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void rollsBackLoserAndRecoversWinnerAfterOauthAccountConflict() throws Exception {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "concurrent-1", "동시 사용자");
        assertThat(
                        oauthAccountRepository.findByProviderAndProviderId(
                                OauthProvider.KAKAO, "concurrent-1"))
                .isEmpty();

        CountDownLatch provisioningLookupCompleted = new CountDownLatch(1);
        CountDownLatch winnerCommitted = new CountDownLatch(1);
        AtomicInteger provisioningEmptyLookupCount = new AtomicInteger();
        Answer<?> repositoryDelegate =
                mockingDetails(oauthAccountRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(
                        invocation -> {
                            @SuppressWarnings("unchecked")
                            Optional<OauthAccount> result =
                                    (Optional<OauthAccount>) repositoryDelegate.answer(invocation);
                            if (result.isEmpty()
                                    && TransactionSynchronizationManager
                                            .isActualTransactionActive()) {
                                provisioningEmptyLookupCount.incrementAndGet();
                                provisioningLookupCompleted.countDown();
                                awaitRelease(winnerCommitted);
                            }
                            return result;
                        })
                .when(oauthAccountRepository)
                .findByProviderAndProviderId(any(OauthProvider.class), any(String.class));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<User> login = executor.submit(() -> service.login(profile));
            assertThat(provisioningLookupCompleted.await(5, SECONDS)).isTrue();

            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            transaction.executeWithoutResult(
                    status -> {
                        User winner =
                                userRepository.save(
                                        User.builder()
                                                .email("manually-seeded-winner@example.com")
                                                .nickname("승자 사용자")
                                                .role(UserRole.USER)
                                                .build());
                        oauthAccountRepository.saveAndFlush(
                                OauthAccount.builder()
                                        .user(winner)
                                        .provider(OauthProvider.KAKAO)
                                        .providerId("concurrent-1")
                                        .build());
                    });
            winnerCommitted.countDown();

            User recoveredUser = login.get(10, SECONDS);

            assertThat(recoveredUser.getEmail()).isEqualTo("manually-seeded-winner@example.com");
            assertThat(recoveredUser.getNickname()).isEqualTo("승자 사용자");
            assertThat(recoveredUser.getPasswordHash()).isNull();
            assertThat(recoveredUser.getRole()).isEqualTo(UserRole.USER);
            assertThat(oauthAccountRepository.count()).isOne();
            assertThat(userRepository.count()).isOne();
            assertThat(userRepository.findAll())
                    .extracting(User::getEmail)
                    .containsExactly("manually-seeded-winner@example.com");

            OauthAccount account =
                    oauthAccountRepository
                            .findByProviderAndProviderId(OauthProvider.KAKAO, "concurrent-1")
                            .orElseThrow();
            assertThat(account.getProvider()).isEqualTo(OauthProvider.KAKAO);
            assertThat(account.getProviderId()).isEqualTo("concurrent-1");
            assertThat(account.getUser().getId()).isEqualTo(recoveredUser.getId());
            assertThat(provisioningEmptyLookupCount).hasValue(1);
        } finally {
            winnerCommitted.countDown();
            executor.shutdownNow();
        }
    }

    private void awaitRelease(CountDownLatch barrier) throws InterruptedException {
        assertThat(barrier.await(5, SECONDS)).isTrue();
    }
}
