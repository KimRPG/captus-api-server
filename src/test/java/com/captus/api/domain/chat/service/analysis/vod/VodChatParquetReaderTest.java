package com.captus.api.domain.chat.service.analysis.vod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.apache.parquet.avro.AvroParquetWriter;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.io.LocalOutputFile;
import org.junit.jupiter.api.Test;

class VodChatParquetReaderTest {

    private static final Schema SCHEMA =
            new Schema.Parser()
                    .parse(
                            """
                            {
                              "type": "record",
                              "name": "VodChat",
                              "fields": [
                                {"name": "time_ms", "type": "long"},
                                {"name": "time_kst", "type": "string"},
                                {"name": "elapsed_sec", "type": "double"},
                                {"name": "message_type", "type": "string"},
                                {"name": "user_id", "type": "string"},
                                {"name": "nickname", "type": "string"},
                                {"name": "message", "type": "string"},
                                {"name": "donation_amount", "type": ["null", "long"], "default": null}
                              ]
                            }
                            """);

    private final VodChatParquetReader reader = new VodChatParquetReader();

    @Test
    void aggregatesCollectorSchemaIntoMinuteBuckets() throws Exception {
        Path parquet =
                writeParquet(
                        List.of(
                                row(1.0, "text", null),
                                row(59.9, "donation", 10_000L),
                                row(60.0, "subscription", null)));

        try {
            VodChatAnalysisResult result = reader.read(parquet, 60);

            assertThat(result.buckets())
                    .extracting(VodChatBucketResult::bucketOffsetSeconds)
                    .containsExactly(0, 60);
            assertThat(result.buckets())
                    .extracting(VodChatBucketResult::messageCount)
                    .containsExactly(2, 1);
            assertThat(result.buckets().getFirst().donationCount()).isEqualTo(1);
            assertThat(result.buckets().getFirst().donationAmountSum()).isEqualTo(10_000L);
            assertThat(result.buckets().getLast().subscriptionCount()).isEqualTo(1);
            assertThat(result.totalMessageCount()).isEqualTo(3);
            assertThat(result.totalDonationCount()).isEqualTo(1);
            assertThat(result.totalDonationAmount()).isEqualTo(10_000L);
            assertThat(result.totalSubscriptionCount()).isEqualTo(1);
            assertThat(result.lastProcessedOffsetSeconds()).isEqualTo(60);
        } finally {
            Files.deleteIfExists(parquet);
        }
    }

    @Test
    void rejectsNegativeElapsedSeconds() throws Exception {
        Path parquet = writeParquet(List.of(row(-0.1, "text", null)));

        try {
            assertThatThrownBy(() -> reader.read(parquet, 60))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("elapsed_sec");
        } finally {
            Files.deleteIfExists(parquet);
        }
    }

    private Path writeParquet(List<GenericRecord> records) throws IOException {
        Path path = Files.createTempFile("captus-vod-chat-reader-", ".parquet");
        try (ParquetWriter<GenericRecord> writer =
                AvroParquetWriter.<GenericRecord>builder(new LocalOutputFile(path))
                        .withSchema(SCHEMA)
                        .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
                        .build()) {
            for (GenericRecord record : records) {
                writer.write(record);
            }
        }
        return path;
    }

    private GenericRecord row(double elapsedSeconds, String messageType, Long donationAmount) {
        GenericRecord record = new GenericData.Record(SCHEMA);
        record.put("time_ms", 1_752_000_000_000L);
        record.put("time_kst", "2025-07-09T12:00:00+09:00");
        record.put("elapsed_sec", elapsedSeconds);
        record.put("message_type", messageType);
        record.put("user_id", "user-id");
        record.put("nickname", "nickname");
        record.put("message", "message");
        record.put("donation_amount", donationAmount);
        return record;
    }
}
