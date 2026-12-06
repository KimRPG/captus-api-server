package com.captus.api.domain.render.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.render.config.RenderProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class RenderJobReconcilerTest {

    private static final String TOKEN = "render-reconcile-test-token-000000000";

    @Test
    void disabledRendererDoesNotReadJobsOrUseTheNetwork() {
        var service = mock(RenderJobService.class);
        var client = mock(HttpClient.class);
        new RenderJobReconciler(
                        service, new RenderProperties("", ""), JsonMapper.builder().build(), client)
                .reconcile();
        verifyNoInteractions(service, client);
    }

    @Test
    void checksPendingJobsWithoutUserCookiesAndContinuesAfterAnUnavailableRenderer()
            throws Exception {
        var service = mock(RenderJobService.class);
        var client = mock(HttpClient.class);
        var first = new RenderJobService.Pending(UUID.randomUUID(), 1L);
        var second = new RenderJobService.Pending(UUID.randomUUID(), 2L);
        when(service.pending()).thenReturn(List.of(first, second));
        @SuppressWarnings("unchecked")
        HttpResponse<Object> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("private-url-must-not-be-logged"))
                .thenReturn(response);
        var reconciler =
                new RenderJobReconciler(
                        service,
                        new RenderProperties(TOKEN, "https://renderer.example.com"),
                        JsonMapper.builder().build(),
                        client);

        reconciler.reconcile();

        verify(service).markChecked(first.jobId());
        verify(service).markChecked(second.jobId());
        var requests = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, org.mockito.Mockito.times(2))
                .send(requests.capture(), any(HttpResponse.BodyHandler.class));
        for (var request : requests.getAllValues()) {
            assertThat(request.uri().toString())
                    .isEqualTo("https://renderer.example.com/render-api/internal/reconcile");
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.headers().firstValue("X-Captus-Render-Token")).contains(TOKEN);
            assertThat(request.headers().firstValue("Cookie")).isEmpty();
            assertThat(request.timeout()).contains(java.time.Duration.ofSeconds(15));
        }
    }
}
