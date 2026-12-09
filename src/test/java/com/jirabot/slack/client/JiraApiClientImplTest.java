package com.jirabot.slack.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jirabot.slack.client.dto.IssueClassification;
import com.jirabot.slack.client.dto.JiraCreateResponse;
import com.jirabot.slack.config.JiraProperties;
import java.io.IOException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

class JiraApiClientImplTest {

    private MockWebServer server;
    private JiraApiClientImpl client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        var props = new JiraProperties(server.url("/").toString(), "u@x.com", "t", "PROJ", null, null);
        WebClient webClient = WebClient.builder().baseUrl(server.url("/").toString()).build();
        client = new JiraApiClientImpl(webClient, props, new ObjectMapper());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    void createIssue_success_returnsKey() {
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"id\":\"10001\",\"key\":\"PROJ-1\",\"self\":\"https://j/r/PROJ-1\"}"));

        JiraCreateResponse resp = client.createIssue(
                new IssueClassification(IssueClassification.IssueType.BUG, 2, "t", "s"), "U1", null);

        assertThat(resp.key()).isEqualTo("PROJ-1");
    }

    @Test
    void createIssue_epic_usesEpicTypeAndOmitsStoryPoint() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"id\":\"10009\",\"key\":\"PROJ-9\",\"self\":\"https://j/r/PROJ-9\"}"));

        // props 기본값이므로 epic 타입명은 "Epic", SP 필드는 customfield_10036
        client.createIssue(
                new IssueClassification(IssueClassification.IssueType.EPIC, 0, "GCP 배포 확장", "summary"),
                "U1", null);

        String body = server.takeRequest().getBody().readUtf8();
        // 에픽 타입으로 생성 + SP 커스텀 필드/라벨 미포함 + claude-epic 라벨 포함
        assertThat(body).contains("\"name\":\"Epic\"");
        assertThat(body).doesNotContain("customfield_10036");
        assertThat(body).contains("claude-epic");
        assertThat(body).doesNotContain("sp-");
    }

    // STUDY: /rest/api/3/search/jql 응답 한 페이지(nextPageToken 없음)를 만든다.
    private static String searchResponse(String... summaries) {
        StringBuilder sb = new StringBuilder("{\"issues\":[");
        for (int i = 0; i < summaries.length; i++) {
            if (i > 0) sb.append(",");
            sb.append("{\"key\":\"PROJ-").append(100 + i)
              .append("\",\"fields\":{\"summary\":\"").append(summaries[i])
              .append("\",\"issuetype\":{\"name\":\"Story\",\"subtask\":false}}}");
        }
        sb.append("]}");
        return sb.toString();
    }

    @Test
    void findIssueKeyByName_exactMatchWins() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(searchResponse("결제 모듈 개선", "결제 모듈", "결제")));

        // 인덱스 1이 정확 일치 → PROJ-101
        assertThat(client.findIssueKeyByName("결제 모듈")).contains("PROJ-101");
    }

    @Test
    void findIssueKeyByName_partialMatchWhenNoExact() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(searchResponse("로그인 리팩토링", "결제 모듈 리스트")));

        // 정확 일치 없음 → 부분 일치(요약이 needle 포함) 첫 후보 PROJ-101
        assertThat(client.findIssueKeyByName("결제 모듈")).contains("PROJ-101");
    }

    @Test
    void findIssueKeyByName_noMatch_returnsEmpty() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(searchResponse("전혀 다른 이슈", "또 다른 것")));

        assertThat(client.findIssueKeyByName("결제 모듈")).isEmpty();
    }

    @Test
    void findIssueKeyByName_excludesEpicViaJql() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(searchResponse("결제 모듈")));

        client.findIssueKeyByName("결제 모듈");

        String path = server.takeRequest().getPath();
        // JQL 에 issuetype != Epic 이 포함되어야 함(에픽은 하위작업 부모가 될 수 없음)
        assertThat(java.net.URLDecoder.decode(path, java.nio.charset.StandardCharsets.UTF_8))
                .contains("issuetype != Epic");
    }

    // ==================== 이슈 링크 ====================

    @Test
    void getIssueLinkTypes_parsesNameInwardOutward() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"issueLinkTypes\":["
                        + "{\"id\":\"10000\",\"name\":\"Blocks\",\"inward\":\"is blocked by\",\"outward\":\"blocks\"},"
                        + "{\"id\":\"10003\",\"name\":\"Relates\",\"inward\":\"relates to\",\"outward\":\"relates to\"}]}"));

        var types = client.getIssueLinkTypes();
        assertThat(types).hasSize(2);
        assertThat(types.get(0).name()).isEqualTo("Blocks");
        assertThat(types.get(0).outward()).isEqualTo("blocks");
        assertThat(types.get(0).inward()).isEqualTo("is blocked by");
    }

    @Test
    void linkIssues_putsKeysInCorrectDirectionSlots() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        boolean ok = client.linkIssues("ES2-1352", "ES2-1532", "Blocks");

        assertThat(ok).isTrue();
        String body = server.takeRequest().getBody().readUtf8();
        // 방향 버그 트립와이어: inwardIssue=1352(막힌 쪽), outwardIssue=1532(막는 쪽)
        assertThat(body).contains("\"inwardIssue\":{\"key\":\"ES2-1352\"}");
        assertThat(body).contains("\"outwardIssue\":{\"key\":\"ES2-1532\"}");
        assertThat(body).contains("\"type\":{\"name\":\"Blocks\"}");
    }

    @Test
    void linkIssues_400_returnsFalse() {
        server.enqueue(new MockResponse().setResponseCode(400).setBody("bad link"));

        assertThat(client.linkIssues("ES2-1", "ES2-2", "Blocks")).isFalse();
    }

    // ==================== 필드 수정 / 우선순위 ====================

    @Test
    void getPriorities_parsesList() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("[{\"id\":\"1\",\"name\":\"Highest\"},{\"id\":\"3\",\"name\":\"Medium\"}]"));

        var ps = client.getPriorities();
        assertThat(ps).hasSize(2);
        assertThat(ps.get(0).name()).isEqualTo("Highest");
    }

    @Test
    void updateIssueFields_wrapsInFieldsObject() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204));

        boolean ok = client.updateIssueFields("PROJ-1", java.util.Map.of("summary", "새 제목"));

        assertThat(ok).isTrue();
        var req = server.takeRequest();
        assertThat(req.getMethod()).isEqualTo("PUT");
        assertThat(req.getPath()).contains("/rest/api/3/issue/PROJ-1");
        assertThat(req.getBody().readUtf8()).contains("\"fields\":{\"summary\":\"새 제목\"}");
    }

    @Test
    void updateIssueFields_400_returnsFalse() {
        server.enqueue(new MockResponse().setResponseCode(400).setBody("bad"));
        assertThat(client.updateIssueFields("PROJ-1", java.util.Map.of("duedate", "2026-07-10"))).isFalse();
    }

    // ==================== 링크 조회 / 해제 ====================

    @Test
    void getIssueLinks_rendersViewerRelativeDirection() {
        // outwardIssue 항목 → "this <outward> other" (여기선 this blocks ES2-2)
        // inwardIssue 항목 → "this <inward> other" (여기선 this is blocked by ES2-3)
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"fields\":{\"issuelinks\":["
                        + "{\"id\":\"5001\",\"type\":{\"inward\":\"is blocked by\",\"outward\":\"blocks\"},"
                        + "\"outwardIssue\":{\"key\":\"ES2-2\",\"fields\":{\"summary\":\"결제\"}}},"
                        + "{\"id\":\"5002\",\"type\":{\"inward\":\"is blocked by\",\"outward\":\"blocks\"},"
                        + "\"inwardIssue\":{\"key\":\"ES2-3\",\"fields\":{\"summary\":\"인증\"}}}]}}"));

        var links = client.getIssueLinks("ES2-1");
        assertThat(links).hasSize(2);
        assertThat(links.get(0).description()).isEqualTo("blocks");
        assertThat(links.get(0).otherKey()).isEqualTo("ES2-2");
        assertThat(links.get(1).description()).isEqualTo("is blocked by");
        assertThat(links.get(1).otherKey()).isEqualTo("ES2-3");
    }

    @Test
    void deleteIssueLink_success() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204));

        assertThat(client.deleteIssueLink("5001")).isTrue();
        var req = server.takeRequest();
        assertThat(req.getMethod()).isEqualTo("DELETE");
        assertThat(req.getPath()).contains("/rest/api/3/issueLink/5001");
    }

    @Test
    void deleteIssueLink_404_returnsFalse() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("gone"));
        assertThat(client.deleteIssueLink("9999")).isFalse();
    }

    @Test
    void createIssue_multilineTitle_isCollapsedToSingleLineSummary() throws Exception {
        // 마지막 방어선: 어떤 경로로 개행 제목이 와도 Jira summary 는 한 줄 (400 "개행 문자" 방지, v0.0.64)
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"id\":\"1\",\"key\":\"PROJ-2\",\"self\":\"s\"}"));

        client.createIssue(new IssueClassification(
                IssueClassification.IssueType.BUG, 2, "첫 줄\n둘째 줄", "요약"), "U1", null);

        String body = server.takeRequest().getBody().readUtf8();
        assertThat(body).contains("\"summary\":\"첫 줄 둘째 줄\"");
    }

    @Test
    void createIssue_400_throwsNonTransient() {
        server.enqueue(new MockResponse().setResponseCode(400).setBody("bad"));

        assertThatThrownBy(() -> client.createIssue(
                new IssueClassification(IssueClassification.IssueType.FEATURE, 3, "t", "s"), "U", null))
                .isInstanceOf(JiraApiException.class);
    }

    @Test
    void createIssue_500_mappedToTransient() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("boom"));

        assertThatThrownBy(() -> client.createIssue(
                new IssueClassification(IssueClassification.IssueType.OTHER, 1, "t", "s"), "U", null))
                .isInstanceOf(JiraTransientException.class);
    }

    @Test
    void issueExists_returnsTrueOn200() {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("{\"key\":\"PROJ-1\"}"));
        assertThat(client.issueExists("PROJ-1")).isTrue();
    }

    @Test
    void issueExists_returnsFalseOn404() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"errorMessages\":[\"not found\"]}"));
        assertThat(client.issueExists("PROJ-9")).isFalse();
    }

    @Test
    void issueExists_treatsServerErrorAsExists() {
        // 불확실(5xx)하면 오삭제 방지 위해 존재로 간주.
        server.enqueue(new MockResponse().setResponseCode(500).setBody("boom"));
        assertThat(client.issueExists("PROJ-2")).isTrue();
    }

    // --- getIssue (이슈 키 조회 카드의 라이브 폴백) ---

    @Test
    void getIssue_parsesFields() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("""
                        {"key":"PROJ-7","fields":{
                          "summary":"로그인 500 에러",
                          "status":{"name":"진행 중","statusCategory":{"name":"진행 중"}},
                          "assignee":{"displayName":"Alice"},
                          "reporter":{"displayName":"Bob"},
                          "issuetype":{"name":"버그","subtask":false},
                          "customfield_10036":3.0}}
                        """));

        var issue = client.getIssue("PROJ-7");

        assertThat(issue).isPresent();
        assertThat(issue.get().key()).isEqualTo("PROJ-7");
        assertThat(issue.get().summary()).isEqualTo("로그인 500 에러");
        assertThat(issue.get().status()).isEqualTo("진행 중");
        assertThat(issue.get().assignee()).isEqualTo("Alice");
        assertThat(issue.get().reporter()).isEqualTo("Bob");
        assertThat(issue.get().storyPoint()).isEqualTo(3.0);
        // sync 와 동일 필드 집합 요청 확인
        String path = server.takeRequest().getPath();
        assertThat(path).contains("/rest/api/3/issue/PROJ-7").contains("fields=");
    }

    @Test
    void getIssue_404_returnsEmpty() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"errorMessages\":[\"not found\"]}"));
        assertThat(client.getIssue("PROJ-404")).isEmpty();
    }

    // --- assignIssue (담당자 지정) ---

    @Test
    void assignIssue_204_returnsTrueAndSendsAccountId() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204));

        boolean ok = client.assignIssue("PROJ-7", "acc-123");

        assertThat(ok).isTrue();
        var req = server.takeRequest();
        assertThat(req.getMethod()).isEqualTo("PUT");
        assertThat(req.getPath()).isEqualTo("/rest/api/3/issue/PROJ-7/assignee");
        assertThat(req.getBody().readUtf8()).contains("\"accountId\":\"acc-123\"");
    }

    @Test
    void assignIssue_404_returnsFalse() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"errorMessages\":[\"not found\"]}"));
        assertThat(client.assignIssue("PROJ-404", "acc-123")).isFalse();
    }

    // ===== scrum 변경 리포트 (v0.0.109) — 가상 데이터 =====

    private static String sprintChangePage(int total, String... issues) {
        return "{\"startAt\":0,\"maxResults\":50,\"total\":" + total + ",\"issues\":[" + String.join(",", issues) + "]}";
    }

    private static String issueWithHistories(String key, String histories) {
        return "{\"key\":\"" + key + "\",\"fields\":{\"summary\":\"요약 " + key + "\","
                + "\"status\":{\"name\":\"In Progress\",\"statusCategory\":{\"name\":\"진행 중\"}},"
                + "\"assignee\":{\"displayName\":\"사람A\"},\"issuetype\":{\"name\":\"작업\",\"subtask\":false},"
                + "\"created\":\"2026-11-01T10:00:00.000+0900\",\"updated\":\"2026-12-08T09:00:00.000+0900\"},"
                + "\"changelog\":{\"startAt\":0,\"maxResults\":100,\"total\":1,\"histories\":[" + histories + "]}}";
    }

    @Test
    void getSprintIssueChanges_requestsChangelogWithRelativeJql_andKeepsOnlyReportFields() throws Exception {
        String history = "{\"created\":\"2026-12-08T09:00:00.000+0900\",\"items\":["
                + "{\"field\":\"status\",\"fieldId\":\"status\",\"from\":\"10047\",\"fromString\":\"To Do\",\"to\":\"3\",\"toString\":\"In Progress\"},"
                + "{\"field\":\"assignee\",\"fieldId\":\"assignee\",\"from\":\"acc-1\",\"fromString\":\"사람B\",\"to\":\"acc-2\",\"toString\":\"사람A\"},"
                + "{\"field\":\"Story Points\",\"fieldId\":\"customfield_10036\",\"from\":\"\",\"fromString\":\"2\",\"to\":\"\",\"toString\":\"3\"},"
                + "{\"field\":\"Sprint\",\"fieldId\":\"customfield_10020\",\"from\":\"41\",\"fromString\":\"S4\",\"to\":\"41, 42\",\"toString\":\"S4, S5\"},"
                + "{\"field\":\"description\",\"fieldId\":\"description\",\"fromString\":\"a\",\"toString\":\"b\"},"
                + "{\"field\":\"Comment\",\"fieldId\":\"comment\",\"toString\":\"hi\"}"
                + "]}";
        server.enqueue(new MockResponse().setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(sprintChangePage(1, issueWithHistories("PROJ-1", history))));

        var since = java.time.Instant.now().minus(java.time.Duration.ofHours(23));
        var result = client.getSprintIssueChanges(42, since);

        var req = server.takeRequest();
        assertThat(req.getRequestUrl().encodedPath()).isEqualTo("/rest/agile/1.0/sprint/42/issue");
        assertThat(req.getRequestUrl().queryParameter("expand")).isEqualTo("changelog");
        // 23h = 1380분 + 여유 5분 (상대 분이라 Jira 계정 시간대와 무관)
        assertThat(req.getRequestUrl().queryParameter("jql")).matches("updated >= -138[45]m");
        assertThat(req.getRequestUrl().queryParameter("fields")).contains("statuscategorychangedate");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).issue().key()).isEqualTo("PROJ-1");
        assertThat(result.get(0).changes()).extracting(
                        com.jirabot.slack.client.dto.IssueChange::field,
                        com.jirabot.slack.client.dto.IssueChange::from,
                        com.jirabot.slack.client.dto.IssueChange::to)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("status", "To Do", "In Progress"),
                        org.assertj.core.groups.Tuple.tuple("assignee", "사람B", "사람A"),
                        org.assertj.core.groups.Tuple.tuple("storyPoints", "2", "3"),
                        org.assertj.core.groups.Tuple.tuple("sprint", "S4", "S4, S5"));
        // 상태·스프린트 비교는 언어와 무관한 id 로 한다 (변경 기록 이름은 이슈 필드와 언어가 다를 수 있음)
        assertThat(result.get(0).changes()).extracting(
                        com.jirabot.slack.client.dto.IssueChange::fromId,
                        com.jirabot.slack.client.dto.IssueChange::toId)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("10047", "3"),
                        org.assertj.core.groups.Tuple.tuple("acc-1", "acc-2"),
                        org.assertj.core.groups.Tuple.tuple(null, null),
                        org.assertj.core.groups.Tuple.tuple("41", "41, 42"));
        assertThat(result.get(0).changes()).allMatch(c -> "2026-12-08T09:00:00.000+0900".equals(c.created()));
    }

    @Test
    void getSprintIssueChanges_followsPages() throws Exception {
        String empty = "";
        server.enqueue(new MockResponse().setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(sprintChangePage(3, issueWithHistories("PROJ-1", empty), issueWithHistories("PROJ-2", empty))));
        server.enqueue(new MockResponse().setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody(sprintChangePage(3, issueWithHistories("PROJ-3", empty))));

        var result = client.getSprintIssueChanges(42, java.time.Instant.now().minusSeconds(3600));

        assertThat(result).extracting(r -> r.issue().key()).containsExactly("PROJ-1", "PROJ-2", "PROJ-3");
        assertThat(server.takeRequest().getRequestUrl().queryParameter("startAt")).isEqualTo("0");
        assertThat(server.takeRequest().getRequestUrl().queryParameter("startAt")).isEqualTo("2");
    }

    @Test
    void getStatuses_parsesIdNameAndCategoryKey() throws Exception {
        server.enqueue(new MockResponse().setHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .setBody("[{\"id\":\"3\",\"name\":\"진행 중\",\"statusCategory\":{\"key\":\"indeterminate\",\"name\":\"진행 중\"}},"
                        + "{\"id\":\"10048\",\"name\":\"완료\",\"statusCategory\":{\"key\":\"done\",\"name\":\"완료\"}}]"));

        assertThat(client.getStatuses()).containsExactly(
                new com.jirabot.slack.client.dto.StatusInfo("3", "진행 중", "indeterminate"),
                new com.jirabot.slack.client.dto.StatusInfo("10048", "완료", "done"));
        assertThat(server.takeRequest().getPath()).isEqualTo("/rest/api/3/status");
    }

    @Test
    void getStatuses_httpError_throws() {
        // 빈 목록을 돌려주면 5분 캐시에 남는다 — 예외는 캐시되지 않는다
        server.enqueue(new MockResponse().setResponseCode(503));

        assertThatThrownBy(() -> client.getStatuses()).isInstanceOf(Exception.class);
    }

    @Test
    void getSprintIssueChanges_httpError_throwsInsteadOfEmpty() {
        // 빈 목록을 돌려주면 리포트가 "바뀐 게 없다"고 거짓 보고한다
        server.enqueue(new MockResponse().setResponseCode(500).setBody("{\"errorMessages\":[\"boom\"]}"));

        assertThatThrownBy(() -> client.getSprintIssueChanges(42, java.time.Instant.now().minusSeconds(3600)))
                .isInstanceOf(Exception.class);
    }
}
