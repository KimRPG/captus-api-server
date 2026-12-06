package com.captus.api.domain.user.service;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.OauthProvider;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserQueryService {

    private final UserRepository userRepository;
    private final OauthAccountRepository oauthAccountRepository;

    @Transactional(readOnly = true)
    public Optional<String> findNickname(Long userId) {
        return userRepository.findById(userId).map(User::getNickname);
    }

    @Transactional(readOnly = true)
    public List<OauthAccount> findOauthAccounts(Long userId, OauthProvider provider) {
        return oauthAccountRepository.findByUserIdAndProvider(userId, provider);
    }
}
