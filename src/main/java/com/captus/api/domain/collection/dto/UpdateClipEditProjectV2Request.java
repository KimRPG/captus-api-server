package com.captus.api.domain.collection.dto;

import java.util.Map;

public record UpdateClipEditProjectV2Request(
        Map<String, Object> project, Long expectedRevision) {}
