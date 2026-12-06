package com.captus.api.domain.collection.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PipelineClipChatReadyEventTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void convertsPipelineChatReadyEvent() throws Exception {
        PipelineClipChatReadyEvent event =
                objectMapper.readValue(
                        """
                        {
                          "event_id":"6842fb91-1705-4369-ae99-9da6d0555699",
                          "event_type":"clip.job.chat-ready",
                          "schema_version":1,
                          "occurred_at":"2026-08-07T12:21:03Z",
                          "job_id":"5a495d4e-7617-4cce-9bb2-2313b125951d",
                          "content_mode":"VOD",
                          "video_url":"https://chzzk.naver.com/video/14468386",
                          "platform":"chzzk",
                          "collected_at":"2026-08-07T12:21:03.561Z",
                          "broadcast":{
                            "title":"방송 제목",
                            "channel_name":"아호밍 AHOMING",
                            "channel_id":"df0553bcb31247eaad8292166d0e421b",
                            "video_id":14468386,
                            "category":"음악/노래",
                            "concurrent_user_count":null,
                            "open_date_ms":1785508708861,
                            "duration":17082,
                            "thumbnail_url":"https://example.com/thumbnail.jpg"
                          },
                          "message_count":1310,
                          "s3_uri":"s3://captus/chat/14468386_chzzk.parquet"
                        }
                        """,
                        PipelineClipChatReadyEvent.class);

        assertThat(event.eventType()).isEqualTo("clip.job.chat-ready");
        assertThat(event.broadcast().channelName()).isEqualTo("아호밍 AHOMING");
        assertThat(event.broadcast().videoId().asLong()).isEqualTo(14468386L);
        assertThat(event.messageCount()).isEqualTo(1310L);
        assertThat(event.s3Uri())
                .isEqualTo("s3://captus/chat/14468386_chzzk.parquet");
    }
}
