package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionType;
import org.junit.jupiter.api.Test;

class CollectionTargetParserTest {

    private final CollectionTargetParser parser = new CollectionTargetParser();

    @Test
    void parsesSupportedUrlsAndNormalizesChzzkUrl() {
        assertThat(parser.parse("https://chzzk.naver.com/video/14205098?from=30"))
                .isEqualTo(
                        new CollectionTarget(
                                CollectionType.VOD,
                                StreamingPlatform.CHZZK,
                                "14205098",
                                "https://chzzk.naver.com/video/14205098"));
        assertThat(
                        parser.parse(
                                "https://m.chzzk.naver.com/video/14205098?from=30"))
                .isEqualTo(
                        new CollectionTarget(
                                CollectionType.VOD,
                                StreamingPlatform.CHZZK,
                                "14205098",
                                "https://chzzk.naver.com/video/14205098"));
        assertThat(parser.parse("https://vod.sooplive.com/player/201307175"))
                .extracting(
                        CollectionTarget::type,
                        CollectionTarget::platform,
                        CollectionTarget::targetId)
                .containsExactly(
                        CollectionType.VOD,
                        StreamingPlatform.SOOP,
                        "201307175");
    }

    @Test
    void rejectsUnsupportedOrMalformedUrl() {
        assertThatThrownBy(
                        () -> parser.parse("https://example.com/video/14205098"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse("not-a-url"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                parser.parse(
                                        "https://chzzk.naver.com/live/"
                                                + "bc64d1142877738a7d31f584ae13ea79"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> parser.parse("https://play.sooplive.com/streamer_id/295744619"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
