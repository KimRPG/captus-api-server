package com.captus.api.domain.render.repository;

import com.captus.api.domain.render.entity.RenderJobDocument;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RenderJobDocumentRepository extends JpaRepository<RenderJobDocument, UUID> {}
