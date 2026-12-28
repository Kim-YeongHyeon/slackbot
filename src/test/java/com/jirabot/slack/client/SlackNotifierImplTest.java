package com.jirabot.slack.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

class SlackNotifierImplTest {

    private static final String BLOCKS = "[{\"type\":\"table\",\"rows\":[[{\"type\":\"raw_text\",\"text\":\"a\"}]]}]";

    private MockWebServer server;
    private SlackNotifierImpl slack;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        slack = new SlackNotifierImpl(WebClient.builder().baseUrl(server.url("/").toString()).build());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    private void respond(int status, String body) {
        server.enqueue(new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                .setBody(body));
    }

    @Test
    void postNewSendsTopLevelMessageWithoutUnfurl() throws Exception {
        respond(200, "{\"ok\":true,\"channel\":\"DTEST\",\"ts\":\"1.0\"}");

        assertThat(slack.postNew("CTEST", "대체 글", BLOCKS))
                .contains(new SlackNotifier.PostedMessage("DTEST", "1.0"));

        RecordedRequest request = server.takeRequest();
        assertThat(request.getPath()).endsWith("/chat.postMessage");
        JsonNode body = new ObjectMapper().readTree(request.getBody().readUtf8());
        assertThat(body.path("channel").asText()).isEqualTo("CTEST");
        assertThat(body.path("text").asText()).isEqualTo("대체 글");
        assertThat(body.path("blocks").get(0).path("type").asText()).isEqualTo("table");
        assertThat(body.path("unfurl_links").asBoolean(true)).isFalse();
        assertThat(body.path("unfurl_media").asBoolean(true)).isFalse();
        assertThat(body.has("thread_ts")).isFalse();
    }

    @Test
    void postNewReportsRejection() {
        // Slack 은 형식 오류도 HTTP 200 으로 답한다
        respond(200, "{\"ok\":false,\"error\":\"invalid_blocks\",\"response_metadata\":{\"messages\":[\"bad\"]}}");
        assertThat(slack.postNew("CTEST", "t", BLOCKS)).isEmpty();
    }

    @Test
    void postNewReportsTransportFailureAndBrokenJson() {
        respond(500, "oops");
        assertThat(slack.postNew("CTEST", "t", BLOCKS)).isEmpty();
        assertThat(slack.postNew("CTEST", "t", "not json")).isEmpty();
    }

    @Test
    void postNewWithoutBlocksSendsTextOnly() throws Exception {
        respond(200, "{\"ok\":true,\"ts\":\"2.0\"}");
        // 응답에 채널이 없으면 보낸 채널을 그대로 쓴다
        assertThat(slack.postNew("CTEST", "글만", null)).contains(new SlackNotifier.PostedMessage("CTEST", "2.0"));
        JsonNode body = new ObjectMapper().readTree(server.takeRequest().getBody().readUtf8());
        assertThat(body.has("blocks")).isFalse();
    }
}
