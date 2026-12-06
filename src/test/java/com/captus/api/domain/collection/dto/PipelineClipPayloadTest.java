package com.captus.api.domain.collection.dto;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;

class PipelineClipPayloadTest {

    @Test
    void acceptsEditingRangeThatDoesNotContainSpike() {
        assertThatCode(
                        () ->
                                new PipelineClipPayload(
                                        "spike_29719",
                                        29719.0,
                                        29707.0,
                                        29709.0,
                                        "첫 번째 클립",
                                        "첫 번째 클립 요약",
                                        8,
                                        "s3://captus/clips/spike_29719.mp4",
                                        "s3://captus/clips/spike_29719.edit.json",
                                        "s3://captus/clips/spike_29719.jpg"))
                .doesNotThrowAnyException();
        assertThatCode(
                        () ->
                                new PipelineClipPayload(
                                        "spike_15534",
                                        15534.0,
                                        15552.0,
                                        15566.0,
                                        "두 번째 클립",
                                        null,
                                        8,
                                        "s3://captus/clips/spike_15534.mp4",
                                        null,
                                        null))
                .doesNotThrowAnyException();
    }
}
