package com.captus.api.domain.channelmonitor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.channel.type.StreamingPlatform;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ChannelVideoClientTest {

    private MockRestServiceServer server;
    private ChannelVideoClient client;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ChannelVideoClient(builder.build());
    }

    @Test
    void readsChzzkPaginationNumericIdsAndReadiness() {
        expectChzzk("""
                {"code":200,"content":{"page":0,"totalPages":2,"data":[
                  {"videoNo":123,"videoTitle":"VOD","videoId":"asset", "duration":10,
                   "publishDateAt":1793926800000,"channel":{"channelId":"owner"}},
                  {"videoNo":124,"videoTitle":"Processing","duration":0,
                   "publishDate":"2026-11-06 10:00:00","channel":{"channelId":"owner"}}
                ]}}
                """);
        var page = client.fetch(StreamingPlatform.CHZZK, "owner", 0);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.videos()).hasSize(2);
        assertThat(page.videos().getFirst().id()).isEqualTo("123");
        assertThat(page.videos().getFirst().url()).isEqualTo("https://chzzk.naver.com/video/123");
        assertThat(page.videos().getFirst().ready()).isTrue();
        assertThat(page.videos().get(1).ready()).isFalse();
        assertThat(page.videos().get(1).publishedAt()).isEqualTo(Instant.parse("2026-11-06T01:00:00Z"));
        server.verify();
    }

    @Test
    void rejectsWrongChannelInsteadOfGrantingAccessToItsVideos() {
        expectChzzk("""
                {"code":200,"content":{"page":0,"totalPages":1,"data":[
                  {"videoNo":123,"publishDate":"2026-11-06 10:00:00","channel":{"channelId":"other"}}
                ]}}
                """);
        assertThatThrownBy(() -> client.fetch(StreamingPlatform.CHZZK, "owner", 0))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("channel mismatch");
    }

    @Test
    void malformedResponseDoesNotBecomeAnEmptySuccessfulScan() {
        expectChzzk("{\"code\":200,\"content\":{}}");
        assertThatThrownBy(() -> client.fetch(StreamingPlatform.CHZZK, "owner", 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void filtersSoopFanClipsAndPaidVideosAndUsesSeoulPublicationTime() {
        server.expect(requestTo("https://chapi.sooplive.com/api/owner/vods/review?page=2&orderby=reg_date"))
                .andRespond(withSuccess("""
                        {"meta":{"current_page":2,"last_page":2},"data":[
                          {"title_no":123,"title_name":"Replay","user_id":"owner","auth_no":101,
                           "reg_date":"2026-11-06 10:00:00",
                           "ucc":{"flag":"SUCCEED","total_file_duration":10000,"file_type":"REVIEW"}},
                          {"title_no":124,"user_id":"fan","auth_no":101,"reg_date":"2026-11-06 11:00:00",
                           "ucc":{"flag":"SUCCEED","total_file_duration":5000}},
                          {"title_no":125,"user_id":"owner","auth_no":101,"reg_date":"2026-11-06 09:00:00",
                           "ucc":{"paid_ppv":true,"flag":"SUCCEED","total_file_duration":5000}},
                          {"title_no":126,"title_name":"Upload","user_id":"owner","auth_no":101,
                           "reg_date":"2026-11-06 08:00:00","ucc":{"flag":"PROCESSING","total_file_duration":0}}
                        ]}
                        """, MediaType.APPLICATION_JSON));
        var page = client.fetch(StreamingPlatform.SOOP, "owner", 1);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.videos()).extracting(ChannelVideoPage.Video::id).containsExactly("123", "126");
        assertThat(page.videos().getFirst().ready()).isTrue();
        assertThat(page.videos().get(1).ready()).isFalse();
        assertThat(page.videos().getFirst().publishedAt()).isEqualTo(Instant.parse("2026-11-06T01:00:00Z"));
        assertThat(page.newestPublishedAt()).isEqualTo(Instant.parse("2026-11-06T02:00:00Z"));
        server.verify();
    }

    @Test
    void rejectsUnexpectedPageNumber() {
        expectChzzk("{\"code\":200,\"content\":{\"page\":1,\"totalPages\":2,\"data\":[]}}");
        assertThatThrownBy(() -> client.fetch(StreamingPlatform.CHZZK, "owner", 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void readsRecentChzzkBroadcastMetadata() {
        server.expect(requestTo("https://api.chzzk.naver.com/service/v1/channels/owner/videos?sortType=LATEST&pagingType=PAGE&page=0&size=30&videoType=REPLAY"))
                .andRespond(withSuccess("""
                        {"code":200,"content":{"page":0,"totalPages":1,"data":[
                          {"videoNo":123,"videoTitle":"Replay","videoId":"asset","duration":831,
                           "thumbnailImageUrl":"https://example.com/thumb.jpg","readCount":3,
                           "publishDate":"2026-11-07 12:04:18",
                           "channel":{"channelId":"owner","channelName":"Owner"}}
                        ]}}
                        """, MediaType.APPLICATION_JSON));
        var video = client.fetchRecentBroadcasts(StreamingPlatform.CHZZK, "owner").videos().getFirst();
        assertThat(video.thumbnailUrl()).isEqualTo("https://example.com/thumb.jpg");
        assertThat(video.durationSeconds()).isEqualTo(831);
        assertThat(video.viewCount()).isEqualTo(3);
        assertThat(video.channelName()).isEqualTo("Owner");
        server.verify();
    }

    @Test
    void readsRecentSoopBroadcastMetadataAndNormalizesThumbnailAndDuration() {
        server.expect(requestTo("https://chapi.sooplive.com/api/owner/vods/review?page=1&orderby=reg_date"))
                .andRespond(withSuccess("""
                        {"meta":{"current_page":1,"last_page":2},"data":[
                          {"title_no":123,"title_name":"Replay","user_id":"owner","user_nick":"Owner",
                           "auth_no":101,"reg_date":"2026-11-06 14:03:11",
                           "ucc":{"flag":"SUCCEED","total_file_duration":10978861,
                                  "thumb":"//videoimg.sooplive.com/thumb.jpg"},
                           "count":{"read_cnt":49326}}
                        ]}
                        """, MediaType.APPLICATION_JSON));
        var video = client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "owner").videos().getFirst();
        assertThat(video.thumbnailUrl()).isEqualTo("https://videoimg.sooplive.com/thumb.jpg");
        assertThat(video.durationSeconds()).isEqualTo(10978);
        assertThat(video.viewCount()).isEqualTo(49326);
        assertThat(video.channelName()).isEqualTo("Owner");
        assertThat(video.url()).isEqualTo("https://vod.sooplive.com/player/123");
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"true,true", "false,false", "null,", "123,", "\"false\","})
    void readsChzzkAdultWithoutTreatingUnknownAsGeneralAudience(String value, Boolean expected) {
        expectChzzk("""
                {"code":200,"content":{"page":0,"totalPages":1,"data":[
                  {"videoNo":123,"publishDate":"2026-11-06 10:00:00",
                   "channel":{"channelId":"owner"},"adult":%s}
                ]}}
                """.formatted(value));
        assertThat(client.fetch(StreamingPlatform.CHZZK, "owner", 0).videos().getFirst().adult()).isEqualTo(expected);
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"0,false", "19,true", "\"19\",true", "null,", "99,", "false,"})
    void readsSoopAdultWithoutTreatingUnknownAsGeneralAudience(String value, Boolean expected) {
        server.expect(requestTo("https://chapi.sooplive.com/api/owner/vods/review?page=1&orderby=reg_date"))
                .andRespond(withSuccess("""
                        {"meta":{"current_page":1,"last_page":1},"data":[
                          {"title_no":123,"user_id":"owner","auth_no":101,
                           "reg_date":"2026-11-06 10:00:00","ucc":{"grade":%s}}
                        ]}
                        """.formatted(value), MediaType.APPLICATION_JSON));
        assertThat(client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "owner").videos().getFirst().adult())
                .isEqualTo(expected);
        server.verify();
    }

    private void expectChzzk(String body) {
        server.expect(requestTo("https://api.chzzk.naver.com/service/v1/channels/owner/videos?sortType=LATEST&pagingType=PAGE&page=0&size=30"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }
}
