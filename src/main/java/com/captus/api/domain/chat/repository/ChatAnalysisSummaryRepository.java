package com.captus.api.domain.chat.repository;

import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatAnalysisSummaryRepository extends JpaRepository<ChatAnalysisSummary, Long> {

    Optional<ChatAnalysisSummary> findByAnalysisJobId(UUID analysisJobId);
}
