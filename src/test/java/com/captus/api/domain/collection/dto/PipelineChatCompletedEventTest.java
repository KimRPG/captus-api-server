package com.captus.api.domain.collection.dto;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PipelineChatCompletedEventTest {

    @Test
    void acceptsNullableS3UriAndBroadcastFromPipelineContract() {
        PipelineBroadcastPayload broadcast =
                new PipelineBroadcastPayload(
                        null, null, null, null, null, null, null, null, null);

        assertThatCode(() -> completed(null, broadcast)).doesNotThrowAnyException();
        assertThatCode(() -> completed("s3://captus/chat/video.parquet", null))
                .doesNotThrowAnyException();
    }

    private PipelineChatCompletedEvent completed(
            String s3Uri, PipelineBroadcastPayload broadcast) {
        return new PipelineChatCompletedEvent(
                UUID.randomUUID(),
                "chat.job.completed",
                1,
                "2026-08-06T01:02:03Z",
                UUID.randomUUID(),
                "VOD",
                "https://chzzk.naver.com/video/14344493",
                null,
                s3Uri,
                "chzzk",
                "2026-08-06T01:02:00Z",
                broadcast);
    }
}
