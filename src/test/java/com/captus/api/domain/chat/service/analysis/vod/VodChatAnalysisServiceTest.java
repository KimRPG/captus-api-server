package com.captus.api.domain.chat.service.analysis.vod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.service.ChannelProvisioner;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.service.analysis.ChatAnalysisContextProvisioner;
import com.captus.api.domain.chat.dto.ChatBroadcastPayload;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisSummaryRepository;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.service.StreamQueryService;
import com.captus.api.domain.stream.service.VodStreamProvisioner;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.apache.parquet.avro.AvroParquetWriter;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.io.LocalOutputFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
    ChatAnalysisContextProvisioner.class,
    StreamQueryService.class,
    ChannelProvisioner.class,
    VodStreamProvisioner.class,
    VodChatParquetReader.class,
    VodChatAnalysisResultService.class,
    VodChatAnalysisService.class,
    VodChatAnalysisServiceTest.TestConfig.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class VodChatAnalysisServiceTest {

    private static final String BUCKET = "captus-collector";
    private static final String KEY = "201585679_chzzk.parquet";
    private static final Instant NOW = Instant.parse("2026-07-16T04:00:00Z");
    private static final Schema SCHEMA =
            new Schema.Parser()
                    .parse(
                            """
                            {
                              "type": "record",
                              "name": "VodChatServiceRow",
                              "fields": [
                                {"name": "time_ms", "type": "long"},
                                {"name": "time_kst", "type": "string"},
                                {"name": "elapsed_sec", "type": "long"},
                                {"name": "message_type", "type": "string"},
                                {"name": "user_id", "type": "string"},
                                {"name": "nickname", "type": "string"},
                                {"name": "message", "type": "string"},
                                {"name": "donation_amount", "type": ["null", "long"], "default": null}
                              ]
                            }
                            """);

    @Autowired private VodChatAnalysisService service;
    @Autowired private ChatAnalysisJobRepository jobRepository;
    @Autowired private ChatMetricBucketRepository bucketRepository;
    @Autowired private ChatAnalysisSummaryRepository summaryRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private ChannelRepository channelRepository;
    @MockitoBean private ObjectStorageClient objectStorageClient;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        summaryRepository.deleteAll();
        bucketRepository.deleteAll();
        jobRepository.deleteAll();
        streamRepository.deleteAll();
        channelRepository.deleteAll();
    }

    @Test
    void downloadsOneParquetAndPersistsCompletedVodAnalysisIdempotently() throws Exception {
        Path source = writeParquet();
        doAnswer(
                        invocation -> {
                            Path destination = invocation.getArgument(2);
                            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
                            return null;
                        })
                .when(objectStorageClient)
                .download(eq(BUCKET), eq(KEY), any(Path.class));

        try {
            UUID analysisJobId = service.prepare(event());
            service.analyze(analysisJobId, event());
            UUID reusedAnalysisJobId = service.prepare(event());
            service.analyze(reusedAnalysisJobId, event());

            ChatAnalysisJob job = jobRepository.findAll().getFirst();
            List<ChatMetricBucket> buckets =
                    bucketRepository.findByAnalysisJobIdOrderByBucketOffsetSeconds(job.getId());
            ChatAnalysisSummary summary =
                    summaryRepository.findByAnalysisJobId(job.getId()).orElseThrow();

            assertThat(channelRepository.findAll())
                    .singleElement()
                    .satisfies(
                            channel -> {
                                assertThat(channel.getPlatformChannelId())
                                        .isEqualTo("channel-id");
                                assertThat(channel.getChannelName()).isEqualTo("채널");
                            });
            assertThat(streamRepository.findAll())
                    .singleElement()
                    .satisfies(
                            stream -> {
                                assertThat(stream.getPlatformStreamId())
                                        .isEqualTo("201585679");
                            });
            assertThat(job.getSource()).isEqualTo(ChatAnalysisSource.VOD);
            assertThat(reusedAnalysisJobId).isEqualTo(analysisJobId);
            assertThat(job.getStatus()).isEqualTo(ChatAnalysisStatus.SUCCESS);
            assertThat(job.getProcessedMessageCount()).isEqualTo(3);
            assertThat(buckets).extracting(ChatMetricBucket::getMessageCount).containsExactly(2, 1);
            assertThat(summary.getTotalDonationCount()).isEqualTo(1);
            assertThat(summary.getTotalDonationAmount()).isEqualTo(5_000L);
            assertThat(summary.getTotalSubscriptionCount()).isEqualTo(1);
            assertThat(summary.isCompleted()).isTrue();
            verify(objectStorageClient, times(1))
                    .download(eq(BUCKET), eq(KEY), any(Path.class));
        } finally {
            Files.deleteIfExists(source);
        }
    }

    private VodChatAnalysisRequest event() {
        return new VodChatAnalysisRequest(
                StreamingPlatform.CHZZK,
                new ChatBroadcastPayload(
                        "방송 제목",
                        "채널",
                        "channel-id",
                        201585679L,
                        "게임",
                        null,
                        NOW.minusSeconds(120).toEpochMilli(),
                        120L),
                "s3://" + BUCKET + "/" + KEY);
    }

    private Path writeParquet() throws IOException {
        Path path = Files.createTempFile("captus-vod-chat-service-", ".parquet");
        try (ParquetWriter<GenericRecord> writer =
                AvroParquetWriter.<GenericRecord>builder(new LocalOutputFile(path))
                        .withSchema(SCHEMA)
                        .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
                        .build()) {
            writer.write(row(1, "text", null));
            writer.write(row(59, "donation", 5_000L));
            writer.write(row(60, "subscription", null));
        }
        return path;
    }

    private GenericRecord row(long elapsedSeconds, String type, Long donationAmount) {
        GenericRecord record = new GenericData.Record(SCHEMA);
        record.put("time_ms", NOW.toEpochMilli());
        record.put("time_kst", "2026-07-16T13:00:00+09:00");
        record.put("elapsed_sec", elapsedSeconds);
        record.put("message_type", type);
        record.put("user_id", "user-id");
        record.put("nickname", "nickname");
        record.put("message", "message");
        record.put("donation_amount", donationAmount);
        return record;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestConfig {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

    }
}
