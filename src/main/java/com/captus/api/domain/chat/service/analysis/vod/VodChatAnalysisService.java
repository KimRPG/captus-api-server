package com.captus.api.domain.chat.service.analysis.vod;

import com.captus.api.domain.chat.config.ChatAnalysisProperties;
import com.captus.api.domain.chat.dto.ChatBroadcastPayload;
import com.captus.api.domain.chat.service.analysis.ChatAnalysisContextProvisioner;
import com.captus.api.domain.stream.service.VodStreamMetadata;
import com.captus.api.domain.stream.service.VodStreamProvisioner;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VodChatAnalysisService {

    private final ChatAnalysisContextProvisioner contextProvisioner;
    private final VodStreamProvisioner streamProvisioner;
    private final ObjectStorageClient objectStorageClient;
    private final VodChatParquetReader parquetReader;
    private final VodChatAnalysisResultService resultService;
    private final ChatAnalysisProperties analysisProperties;

    public UUID prepare(VodChatAnalysisRequest request) {
        Long streamId =
                streamProvisioner.provision(
                        request.platform(),
                        request.videoId(),
                        streamMetadata(request.broadcast()));
        return contextProvisioner.provision(streamId);
    }

    public void analyze(UUID analysisJobId, VodChatAnalysisRequest request) {
        analyze(analysisJobId, request, Runnable::run);
    }

    public void analyze(
            UUID analysisJobId, VodChatAnalysisRequest request, Consumer<Runnable> saveResult) {
        if (resultService.isCompleted(analysisJobId)) {
            return;
        }

        Path parquetFile = createTempFile();
        try {
            objectStorageClient.download(request.bucket(), request.key(), parquetFile);
            VodChatAnalysisResult result =
                    parquetReader.read(parquetFile, analysisProperties.windowSeconds());
            saveResult.accept(() -> resultService.save(analysisJobId, result, analysisProperties.windowSeconds()));
        } finally {
            deleteTempFile(parquetFile);
        }
    }

    private VodStreamMetadata streamMetadata(ChatBroadcastPayload broadcast) {
        return new VodStreamMetadata(
                broadcast.title(),
                broadcast.channelName(),
                broadcast.channelId(),
                broadcast.category(),
                broadcast.openDateMs(),
                broadcast.duration(),
                broadcast.thumbnailUrl());
    }

    private Path createTempFile() {
        try {
            return Files.createTempFile("captus-vod-chat-", ".parquet");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private void deleteTempFile(Path parquetFile) {
        try {
            Files.deleteIfExists(parquetFile);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
