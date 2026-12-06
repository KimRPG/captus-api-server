package com.captus.api.domain.render.service;

import com.captus.api.domain.render.config.RenderProperties;
import com.captus.api.domain.render.config.RenderSecurityConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class RenderJobReconciler {

    private final RenderJobService service;
    private final RenderProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient client;

    @org.springframework.beans.factory.annotation.Autowired
    public RenderJobReconciler(
            RenderJobService service, RenderProperties properties, ObjectMapper objectMapper) {
        this(
                service,
                properties,
                objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build());
    }

    RenderJobReconciler(
            RenderJobService service,
            RenderProperties properties,
            ObjectMapper objectMapper,
            HttpClient client) {
        this.service = service;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.client = client;
    }

    @Scheduled(
            fixedDelayString = "${app.render.reconcile-interval:30s}",
            initialDelayString = "${app.render.reconcile-interval:30s}",
            scheduler = "renderJobScheduler")
    public void reconcile() {
        if (properties.rendererOrigin().isEmpty()) {
            return;
        }
        for (RenderJobService.Pending pending : service.pending()) {
            try {
                // Failed requests must not starve later jobs in the bounded batch.
                service.markChecked(pending.jobId());
                HttpRequest request =
                        HttpRequest.newBuilder()
                                .uri(
                                        URI.create(properties.rendererOrigin())
                                                .resolve("/render-api/internal/reconcile"))
                                .timeout(Duration.ofSeconds(15))
                                .header(
                                        RenderSecurityConfig.TOKEN_HEADER,
                                        properties.internalToken())
                                .header("Content-Type", "application/json")
                                .POST(
                                        HttpRequest.BodyPublishers.ofString(
                                                objectMapper.writeValueAsString(pending)))
                                .build();
                var response = client.send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() != 200) {
                    log.warn(
                            "Render reconciliation deferred: jobId={}, status={}",
                            pending.jobId(),
                            response.statusCode());
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                // Transport errors may contain internal URLs; only log the opaque job identifier.
                log.warn("Render reconciliation deferred: jobId={}", pending.jobId());
            }
        }
    }
}
