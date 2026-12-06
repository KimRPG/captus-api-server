package com.captus.api.domain.chat.service.analysis;

import com.captus.api.domain.chat.config.ChatAnalysisProperties;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.service.StreamQueryService;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ChatAnalysisContextProvisioner {

    private final StreamQueryService streamQueryService;
    private final ChatAnalysisJobRepository jobRepository;
    private final ChatAnalysisProperties properties;
    private final TransactionTemplate transactionTemplate;

    public ChatAnalysisContextProvisioner(
            StreamQueryService streamQueryService,
            ChatAnalysisJobRepository jobRepository,
            ChatAnalysisProperties properties,
            PlatformTransactionManager transactionManager) {
        this.streamQueryService = streamQueryService;
        this.jobRepository = jobRepository;
        this.properties = properties;
        transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public UUID provision(Long streamId) {
        if (streamId == null) {
            throw new IllegalArgumentException("streamId must not be null");
        }
        try {
            return transactionTemplate.execute(status -> createOrReuse(streamId));
        } catch (DataIntegrityViolationException exception) {
            UUID existing = transactionTemplate.execute(status -> findExisting(streamId));
            if (existing != null) {
                return existing;
            }
            throw exception;
        }
    }

    private UUID createOrReuse(Long streamId) {
        Stream stream = streamQueryService.findForUpdate(streamId);
        return jobRepository
                .findFirstByStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                        streamId, properties.analysisVersion())
                .map(ChatAnalysisJob::getId)
                .orElseGet(
                        () ->
                                jobRepository
                                        .saveAndFlush(
                                                ChatAnalysisJob.builder()
                                                        .stream(stream)
                                                        .source(ChatAnalysisSource.VOD)
                                                        .analysisVersion(
                                                                properties.analysisVersion())
                                                        .build())
                                        .getId());
    }

    private UUID findExisting(Long streamId) {
        return jobRepository
                .findFirstByStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                        streamId, properties.analysisVersion())
                .map(ChatAnalysisJob::getId)
                .orElse(null);
    }
}
