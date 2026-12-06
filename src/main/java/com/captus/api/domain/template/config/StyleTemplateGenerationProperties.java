package com.captus.api.domain.template.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.style-template.generation")
public record StyleTemplateGenerationProperties(String apiKey) {}
