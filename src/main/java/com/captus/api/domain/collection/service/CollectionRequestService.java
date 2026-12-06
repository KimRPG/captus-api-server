package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CollectionRequestService {

    private final CollectionJobRegistrationService registrationService;
    private final CollectionJobRequestDispatcher requestDispatcher;
    private final CollectionTargetParser targetParser;
    private final CollectionMetrics collectionMetrics;

    public CollectionRequestResult request(String url, Long userId) {
        return request(url, CollectionJobKind.CHAT, userId);
    }

    public CollectionRequestResult request(
            String url, CollectionJobKind jobKind, Long userId) {
        CollectionJobKind resolvedJobKind =
                jobKind == null ? CollectionJobKind.CHAT : jobKind;
        CollectionTarget target = targetParser.parse(url);
        if (target.type() != CollectionType.VOD) {
            throw new IllegalArgumentException("collection supports VOD only");
        }
        CollectionRequestResult result;
        try {
            result = registrationService.register(target, resolvedJobKind, userId);
        } catch (DataIntegrityViolationException exception) {
            result =
                    registrationService
                            .findReusable(target, resolvedJobKind, userId)
                            .orElseThrow(() -> exception);
        }
        collectionMetrics.recordRequest(resolvedJobKind);
        if (!result.reused()) {
            requestDispatcher.dispatch(result.job());
        }
        return result;
    }
}
