package com.captus.api.domain.user.service;

import com.captus.api.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserWithdrawalService {

    private final UserRepository userRepository;

    @Transactional
    public void withdraw(Long userId) {
        userRepository.deleteById(userId);
    }
}
