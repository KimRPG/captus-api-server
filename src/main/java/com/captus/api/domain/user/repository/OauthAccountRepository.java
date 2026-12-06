package com.captus.api.domain.user.repository;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.type.OauthProvider;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OauthAccountRepository extends JpaRepository<OauthAccount, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<OauthAccount> findByProviderAndProviderId(OauthProvider provider, String providerId);

    @EntityGraph(attributePaths = "user")
    List<OauthAccount> findByUserIdAndProvider(Long userId, OauthProvider provider);
}
