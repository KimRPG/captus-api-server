package com.captus.api.domain.template.repository;

import com.captus.api.domain.template.entity.UserStyleTemplate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserStyleTemplateRepository extends JpaRepository<UserStyleTemplate, UUID> {

    List<UserStyleTemplate> findAllByUserIdOrderByCreatedAtAscIdAsc(Long userId);

    Optional<UserStyleTemplate> findByUserIdAndTemplateId(Long userId, String templateId);

    long countByUserId(Long userId);
}
