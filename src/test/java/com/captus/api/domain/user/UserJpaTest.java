package com.captus.api.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.UserWithdrawalService;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(UserWithdrawalService.class)
class UserJpaTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OauthAccountRepository oauthAccountRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CollectionJobRepository collectionJobRepository;

    @Autowired
    private UserWithdrawalService userWithdrawalService;

    @Test
    void savesUserAndOauthAccount() {
        User user = userRepository.save(user("captus@example.com"));

        OauthAccount oauthAccount =
                oauthAccountRepository.save(
                        OauthAccount.builder()
                                .user(user)
                                .provider(OauthProvider.CHZZK)
                                .providerId("google-sub-1")
                                .build());

        assertThat(oauthAccount.getId()).isNotNull();
        assertThat(oauthAccount.getUser().getId()).isEqualTo(user.getId());
    }

    @Test
    void rejectsDuplicatedOauthProviderId() {
        User user = userRepository.save(user("oauth@example.com"));
        oauthAccountRepository.saveAndFlush(oauthAccount(user, "same-provider-id"));

        assertThatThrownBy(
                        () -> oauthAccountRepository.saveAndFlush(oauthAccount(user, "same-provider-id")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void savesSocialOnlyUserWithoutPasswordHash() {
        User user =
                userRepository.saveAndFlush(
                        User.builder()
                                .email("social@example.com")
                                .nickname("social-user")
                                .role(UserRole.USER)
                                .build());

        entityManager.clear();

        User foundUser = userRepository.findById(user.getId()).orElseThrow();

        assertThat(foundUser.getPasswordHash()).isNull();
    }

    @Test
    void findsOauthAccountByProviderAndProviderId() {
        User user = userRepository.save(user("chzzk@example.com"));
        oauthAccountRepository.saveAndFlush(
                OauthAccount.builder()
                        .user(user)
                        .provider(OauthProvider.CHZZK)
                        .providerId("channel-1")
                        .build());

        OauthAccount found =
                oauthAccountRepository
                        .findByProviderAndProviderId(OauthProvider.CHZZK, "channel-1")
                        .orElseThrow();

        assertThat(found.getUser().getId()).isEqualTo(user.getId());
    }

    @Test
    void updatesOauthUserNickname() {
        User user = userRepository.save(user("nickname@example.com"));

        user.updateNickname("변경된 닉네임");
        userRepository.flush();
        entityManager.clear();

        assertThat(userRepository.findById(user.getId()).orElseThrow().getNickname())
                .isEqualTo("변경된 닉네임");
    }

    @Test
    void rejectsInvalidUserRoleFromRawSql() {
        assertThatThrownBy(
                        () ->
                                entityManager
                                        .createNativeQuery(
                                                """
                                                insert into users (email, nickname, role)
                                                values ('invalid-role@example.com', 'invalid', 'ROOT')
                                                """)
                                        .executeUpdate())
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("ck_users_role");
    }

    @Test
    void deletingUserRemovesIdentityAndAccessButKeepsSharedCollectionJob() {
        User withdrawnUser = userRepository.save(user("withdraw@example.com"));
        User remainingUser = userRepository.save(user("remaining@example.com"));
        oauthAccountRepository.saveAndFlush(
                oauthAccount(withdrawnUser, "withdraw-provider-id"));
        CollectionJob sharedJob =
                collectionJobRepository.saveAndFlush(
                        CollectionJob.builder()
                                .jobKind(CollectionJobKind.CHAT)
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId("shared-video")
                                .targetUrl("https://chzzk.naver.com/video/shared-video")
                                .deduplicationKey("CHAT:VOD:CHZZK:shared-video")
                                .build());
        addRequester(sharedJob.getId(), withdrawnUser.getId());
        addRequester(sharedJob.getId(), remainingUser.getId());
        entityManager.clear();

        userWithdrawalService.withdraw(withdrawnUser.getId());
        userRepository.flush();
        entityManager.clear();

        assertThat(userRepository.findById(withdrawnUser.getId())).isEmpty();
        assertThat(
                        oauthAccountRepository.findByProviderAndProviderId(
                                OauthProvider.CHZZK, "withdraw-provider-id"))
                .isEmpty();
        assertThat(collectionJobRepository.findById(sharedJob.getId())).isPresent();
        assertThat(requesterCount(sharedJob.getId(), withdrawnUser.getId())).isZero();
        assertThat(requesterCount(sharedJob.getId(), remainingUser.getId())).isOne();
    }

    private User user(String email) {
        return User.builder()
                .email(email)
                .passwordHash("hashed-password")
                .nickname("captus")
                .role(UserRole.USER)
                .build();
    }

    private OauthAccount oauthAccount(User user, String providerId) {
        return OauthAccount.builder()
                .user(user)
                .provider(OauthProvider.CHZZK)
                .providerId(providerId)
                .build();
    }

    private void addRequester(UUID collectionJobId, Long userId) {
        entityManager
                .createNativeQuery(
                        """
                        insert into collection_job_requesters (collection_job_id, user_id)
                        values (:collectionJobId, :userId)
                        """)
                .setParameter("collectionJobId", collectionJobId)
                .setParameter("userId", userId)
                .executeUpdate();
    }

    private long requesterCount(UUID collectionJobId, Long userId) {
        return ((Number)
                        entityManager
                                .createNativeQuery(
                                        """
                                        select count(*)
                                        from collection_job_requesters
                                        where collection_job_id = :collectionJobId
                                          and user_id = :userId
                                        """)
                                .setParameter("collectionJobId", collectionJobId)
                                .setParameter("userId", userId)
                                .getSingleResult())
                .longValue();
    }
}
