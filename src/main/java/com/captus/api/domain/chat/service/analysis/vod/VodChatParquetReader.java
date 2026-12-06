package com.captus.api.domain.chat.service.analysis.vod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.avro.generic.GenericRecord;
import org.apache.parquet.avro.AvroParquetReader;
import org.apache.parquet.hadoop.ParquetReader;
import org.apache.parquet.io.LocalInputFile;
import org.springframework.stereotype.Component;

@Component
public class VodChatParquetReader {

    private static final List<String> REQUIRED_COLUMNS =
            List.of(
                    "time_ms",
                    "time_kst",
                    "elapsed_sec",
                    "message_type",
                    "user_id",
                    "nickname",
                    "message",
                    "donation_amount");

    public VodChatAnalysisResult read(Path parquetFile, int windowSeconds) {
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException("windowSeconds must be positive");
        }

        Map<Integer, BucketAccumulator> accumulators = new HashMap<>();
        try (ParquetReader<GenericRecord> reader =
                AvroParquetReader.<GenericRecord>builder(new LocalInputFile(parquetFile)).build()) {
            GenericRecord record;
            boolean schemaValidated = false;
            while ((record = reader.read()) != null) {
                if (!schemaValidated) {
                    validateSchema(record);
                    schemaValidated = true;
                }
                accumulate(record, windowSeconds, accumulators);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }

        return result(accumulators);
    }

    private void validateSchema(GenericRecord record) {
        for (String column : REQUIRED_COLUMNS) {
            if (record.getSchema().getField(column) == null) {
                throw new IllegalArgumentException("missing parquet column: " + column);
            }
        }
    }

    private void accumulate(
            GenericRecord record,
            int windowSeconds,
            Map<Integer, BucketAccumulator> accumulators) {
        double elapsedSeconds = requiredNumber(record, "elapsed_sec").doubleValue();
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < 0) {
            throw new IllegalArgumentException("elapsed_sec must be a non-negative number");
        }
        long elapsedWholeSeconds = (long) Math.floor(elapsedSeconds);
        int bucketOffsetSeconds =
                Math.toIntExact((elapsedWholeSeconds / windowSeconds) * windowSeconds);
        String messageType = requiredString(record, "message_type").toLowerCase(Locale.ROOT);

        BucketAccumulator accumulator =
                accumulators.computeIfAbsent(
                        bucketOffsetSeconds, ignored -> new BucketAccumulator());
        accumulator.messageCount++;
        if ("donation".equals(messageType)) {
            long donationAmount = requiredNumber(record, "donation_amount").longValue();
            if (donationAmount < 0) {
                throw new IllegalArgumentException("donation_amount must not be negative");
            }
            accumulator.donationCount++;
            accumulator.donationAmountSum =
                    Math.addExact(accumulator.donationAmountSum, donationAmount);
        } else if ("subscription".equals(messageType)) {
            accumulator.subscriptionCount++;
        }
    }

    private Number requiredNumber(GenericRecord record, String column) {
        Object value = record.get(column);
        if (value instanceof Number number) {
            return number;
        }
        throw new IllegalArgumentException(column + " must be a number");
    }

    private String requiredString(GenericRecord record, String column) {
        Object value = record.get(column);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(column + " must not be blank");
        }
        return value.toString();
    }

    private VodChatAnalysisResult result(Map<Integer, BucketAccumulator> accumulators) {
        List<VodChatBucketResult> buckets = new ArrayList<>();
        long totalMessageCount = 0;
        long totalDonationCount = 0;
        long totalDonationAmount = 0;
        long totalSubscriptionCount = 0;

        for (Map.Entry<Integer, BucketAccumulator> entry : accumulators.entrySet()) {
            BucketAccumulator accumulator = entry.getValue();
            buckets.add(
                    new VodChatBucketResult(
                            entry.getKey(),
                            accumulator.messageCount,
                            accumulator.donationCount,
                            accumulator.donationAmountSum,
                            accumulator.subscriptionCount));
            totalMessageCount = Math.addExact(totalMessageCount, accumulator.messageCount);
            totalDonationCount = Math.addExact(totalDonationCount, accumulator.donationCount);
            totalDonationAmount =
                    Math.addExact(totalDonationAmount, accumulator.donationAmountSum);
            totalSubscriptionCount =
                    Math.addExact(totalSubscriptionCount, accumulator.subscriptionCount);
        }
        buckets.sort(java.util.Comparator.comparingInt(VodChatBucketResult::bucketOffsetSeconds));
        int lastProcessedOffsetSeconds =
                buckets.isEmpty() ? 0 : buckets.getLast().bucketOffsetSeconds();
        return new VodChatAnalysisResult(
                buckets,
                totalMessageCount,
                totalDonationCount,
                totalDonationAmount,
                totalSubscriptionCount,
                lastProcessedOffsetSeconds);
    }

    private static final class BucketAccumulator {

        private int messageCount;
        private int donationCount;
        private long donationAmountSum;
        private int subscriptionCount;
    }
}
