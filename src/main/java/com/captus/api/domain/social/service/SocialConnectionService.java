package com.captus.api.domain.social.service;

import com.captus.api.domain.social.dto.SocialConnectionResponse;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SocialConnectionService {
    private final SocialConnectionRepository repository;

    public List<SocialConnectionResponse> list(Long userId) {
        return repository.findSummariesByUserId(userId);
    }

    public SocialConnectionResponse get(Long userId, Long id) {
        return repository.findSummary(userId, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "social_connection_not_found"));
    }

    @Transactional
    public void disconnect(Long userId, Long id) {
        if (repository.deleteOwnedConnection(userId, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "social_connection_not_found");
        }
    }
}
