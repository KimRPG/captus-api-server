package com.captus.api.domain.user.service;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OauthLoginService {

    private final OauthUserProvisioningService provisioningService;
    private final OauthAccountRepository oauthAccountRepository;

    public User login(OauthProfile profile) {
        try {
            return provisioningService.findOrCreate(profile);
        } catch (ConcurrentOauthSignupException exception) {
            return oauthAccountRepository
                    .findByProviderAndProviderId(profile.provider(), profile.providerId())
                    .map(OauthAccount::getUser)
                    .orElseThrow(() -> exception);
        }
    }
}
