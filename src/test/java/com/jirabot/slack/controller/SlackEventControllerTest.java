package com.jirabot.slack.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.jirabot.slack.client.IntentClassifier;
import com.jirabot.slack.client.JiraApiClient;
import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.client.ThreadActionClassifier;
import com.jirabot.slack.client.dto.IntentResult;
import com.jirabot.slack.client.dto.ThreadActionResult;
import com.jirabot.slack.config.JiraProperties;
import com.jirabot.slack.entity.IntentFailureEntity;
import com.jirabot.slack.entity.IssueEntity;
import com.jirabot.slack.repository.IntentFailureRepository;
import com.jirabot.slack.repository.IssueRepository;
import com.jirabot.slack.repository.UserMappingRepository;
import com.jirabot.slack.service.BugQueryService;
import com.jirabot.slack.service.IssueCreateResult;
import com.jirabot.slack.service.IssueCreateService;
import com.jirabot.slack.service.IssueSearchService;
import com.jirabot.slack.service.JiraSyncService;
import com.jirabot.slack.service.ScrumReportService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

// STUDY: standaloneSetup은 Spring 컨텍스트 없이 컨트롤러만 MockMvc로 래핑 — 다른 팀원 필터/빈의 영향을 받지 않음.
class SlackEventControllerTest {

    private IssueCreateService issueCreateService;
    private IssueSearchService issueSearchService;
    private ScrumReportService scrumReportService;
    private BugQueryService bugQueryService;
    private JiraSyncService jiraSyncService;
    private JiraApiClient jiraApiClient;
    private com.jirabot.slack.client.ClaudeApiClient claudeApiClient;
    private JiraProperties jiraProps;
    private IssueRepository issueRepository;
    private IntentClassifier intentClassifier;
    private ThreadActionClassifier threadActionClassifier;
    private IntentFailureRepository intentFailureRepository;
    private UserMappingRepository userMappingRepository;
    private SlackNotifier slackNotifier;
    private com.jirabot.slack.service.ReminderSubscriptionService reminderSubscriptionService;
    private com.jirabot.slack.service.BugNotionService bugNotionService;
    private com.jirabot.slack.service.PrImportService prImportService;
    private com.jirabot.slack.cialert.CiAlertService ciAlertService;
    private com.jirabot.slack.rag.DocQaService docQaService;
    private SlackEventController controller;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        issueCreateService = mock(IssueCreateService.class);
        issueSearchService = mock(IssueSearchService.class);
        scrumReportService = mock(ScrumReportService.class);
        bugQueryService = mock(BugQueryService.class);
        jiraSyncService = mock(JiraSyncService.class);
        jiraApiClient = mock(JiraApiClient.class);
        claudeApiClient = mock(com.jirabot.slack.client.ClaudeApiClient.class);
        jiraProps = new JiraProperties("https://test.atlassian.net", "test@test.com", "token", "SLAC", null, null);
        issueRepository = mock(IssueRepository.class);
        intentClassifier = mock(IntentClassifier.class);
        threadActionClassifier = mock(ThreadActionClassifier.class);
        intentFailureRepository = mock(IntentFailureRepository.class);
        userMappingRepository = mock(UserMappingRepository.class);
        slackNotifier = mock(SlackNotifier.class);
        reminderSubscriptionService = mock(com.jirabot.slack.service.ReminderSubscriptionService.class);
        bugNotionService = mock(com.jirabot.slack.service.BugNotionService.class);
        prImportService = mock(com.jirabot.slack.service.PrImportService.class);
        ciAlertService = mock(com.jirabot.slack.cialert.CiAlertService.class);
        docQaService = mock(com.jirabot.slack.rag.DocQaService.class);
        Executor directExecutor = Runnable::run;
        SlackEventDeduplicator deduplicator = new SlackEventDeduplicator();
        controller = new SlackEventController(
                issueCreateService, issueSearchService, scrumReportService, bugQueryService,
                jiraSyncService, jiraApiClient, claudeApiClient, jiraProps, issueRepository, intentClassifier,
                threadActionClassifier, intentFailureRepository,
                userMappingRepository, slackNotifier,
                directExecutor, deduplicator, reminderSubscriptionService, bugNotionService,
                prImportService, ciAlertService, docQaService, "C1,C2", "UOPS");
        mockMvc = standaloneSetup(controller).build();
    }

    // STUDY: 컨트롤러의 stale 가드(now - ts > 180s)를 통과하려면 이벤트 ts가 "현재"여야 한다.
    //        과거 고정값(예: "1.0" = 1970년)을 쓰면 모든 라우팅이 stale로 차단된다.
    private static String freshTs() {
        return java.time.Instant.now().getEpochSecond() + ".000000";
    }

    // STUDY: v0.0.65 — NL 조작은 Haiku(issue_action)→skill-issue-action 경로. 라우팅 테스트는
    //        두 분류기를 스텁하고 "추출된 spec → 올바른 실행부 호출"을 검증한다(추출 정확도는 eval 담당).
    private static com.jirabot.slack.client.dto.IssueActionSpec spec(
            String action, String issueKey, String otherKey, String assignee, String value,
            String linkType, String inwardKey, String outwardKey, boolean directionConfident,
            String parentName, String content) {
        return new com.jirabot.slack.client.dto.IssueActionSpec(action, issueKey, otherKey, assignee,
                value, linkType, inwardKey, outwardKey, directionConfident, parentName, content, 0.95, "");
    }

    private void stubIssueAction(com.jirabot.slack.client.dto.IssueActionSpec s) {
        when(intentClassifier.classify(anyString())).thenReturn(
                new IntentResult("issue_action", 0.95, Map.of(), "x"));
        when(claudeApiClient.extractIssueAction(anyString())).thenReturn(s);
    }

    // STUDY: app_mention 이벤트 JSON 빌더 — text/ts만 바뀌므로 한 곳에 모은다.
    private static String appMentionEvent(String text, String ts) {
        return """
                {"type":"event_callback","event":{
                    "type":"app_mention","user":"U1","text":"%s","channel":"C1","ts":"%s"}}
                """.formatted(text, ts);
    }

    @Test
    void reminderOnCommand_callsEnable() throws Exception {
        when(reminderSubscriptionService.enable("U1")).thenReturn(":bell: 리마인더가 켜졌습니다.");
        String body = appMentionEvent("<@U0BOT> 리마인더 on", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService).enable("U1");
    }

    // STUDY: v0.0.91 — #sol-dev-alarm 알림(알림 앱의 일반 message 이벤트)은 app_mention 필터 앞에서 CiAlertService 로 간다.
    @Test
    void ciAlertMessage_routesToCiAlertService_beforeMentionFilter() throws Exception {
        when(ciAlertService.accepts(any())).thenReturn(true);
        String body = """
                {"type":"event_callback","event":{
                    "type":"message","bot_id":"B0ALARM","text":"run: <https://github.com/CryptoLabInc/evi/actions/runs/1>",
                    "channel":"C0ALERT","ts":"%s"}}
                """.formatted(freshTs());

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<com.jirabot.slack.dto.SlackEventInner> captor =
                ArgumentCaptor.forClass(com.jirabot.slack.dto.SlackEventInner.class);
        verify(ciAlertService).submit(captor.capture());
        assertThat(captor.getValue().bot_id()).isEqualTo("B0ALARM");
        verify(intentClassifier, never()).classify(anyString());
    }

    @Test
    void ordinaryChannelMessage_isNotSubmittedAsAlert() throws Exception {
        String body = """
                {"type":"event_callback","event":{
                    "type":"message","user":"U1","text":"그냥 대화","channel":"C1","ts":"%s"}}
                """.formatted(freshTs());

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        verify(ciAlertService, never()).submit(any());
        verify(intentClassifier, never()).classify(anyString());
    }

    @Test
    void naturalLanguageWithPrUrl_routesToPrImport_notIssueCreation() throws Exception {
        // "이 PR 관련 티켓 만들어줘" 같은 문장에 PR URL 이 섞여 와도 PR-import 로 가야 한다(문장이 제목 되면 안 됨).
        when(prImportService.importPr(anyString(), any())).thenReturn(
                new com.jirabot.slack.service.PrImportService.Result(
                        true, "ES2-1", "https://j/browse/ES2-1", 2, 1.0, "완료", "Suyeong", null));
        String url = "https://github.com/CryptoLabInc/envector-msa/pull/2005";
        String body = appMentionEvent("<@U0BOT> " + url + " 관련해서 티켓 하나 만들어줘", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(prImportService).importPr(eq(url), eq("U1"));
        verify(issueCreateService, never()).createFromSlackText(any(), any());
        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void prUrlInsideSlackUnfurl_isExtracted() throws Exception {
        // Slack 이 URL 을 <url|label> 로 unfurl 해도 URL 만 추출해 import.
        when(prImportService.importPr(anyString(), any())).thenReturn(
                new com.jirabot.slack.service.PrImportService.Result(
                        true, "ES2-2", "u", 1, 0.5, "완료", "Kim", null));
        String url = "https://github.com/CryptoLabInc/evi/pull/7";
        String body = appMentionEvent("<@U0BOT> <" + url + "|evi#7> 티켓 만들어줘", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(prImportService).importPr(eq(url), eq("U1"));
    }

    @Test
    void reminderOffCommand_callsDisable() throws Exception {
        when(reminderSubscriptionService.disable("U1")).thenReturn(":no_bell: 리마인더가 꺼졌습니다.");
        String body = appMentionEvent("<@U0BOT> reminder off", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService).disable("U1");
    }

    @Test
    void reminderStatusCommand_callsStatus() throws Exception {
        when(reminderSubscriptionService.status("U1")).thenReturn(":no_bell: 리마인더 OFF.");
        String body = appMentionEvent("<@U0BOT> 리마인더 상태", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService).status("U1");
    }

    @Test
    void reminderZeroArg_returnsUsageWithoutCallingService() throws Exception {
        String body = appMentionEvent("<@U0BOT> 리마인더", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService, never()).enable(any());
        verify(reminderSubscriptionService, never()).disable(any());
        verify(reminderSubscriptionService, never()).status(any());
    }

    @Test
    void urlVerification_returnsChallenge() throws Exception {
        String body = "{\"type\":\"url_verification\",\"challenge\":\"abc123\"}";

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge").value("abc123"));

        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void appMention_unknownText_goesToHaikuClassifier() throws Exception {
        when(intentClassifier.classify(any()))
                .thenReturn(new IntentResult("register_bug", 0.95, Map.of(), "버그있음"));
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("P-1", "u")));
        String body = appMentionEvent("<@U0BOT> 버그있음", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        // 비동기 스레드에서 실행되므로 즉시 verify는 불가 — 200 OK 반환만 확인
    }

    @Test
    void regularMessage_isIgnored() throws Exception {
        String body = """
                {"type":"event_callback","event":{
                    "type":"message","user":"U1","text":"일반 대화","channel":"C1","ts":"1.0"}}
                """;

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void botMessage_isIgnored() throws Exception {
        String body = """
                {"type":"event_callback","event":{
                    "type":"app_mention","text":"bot","bot_id":"B1","channel":"C1"}}
                """;

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void scrumCommand_dispatchesToScrumService() throws Exception {
        when(scrumReportService.generateReport())
                .thenReturn(CompletableFuture.completedFuture("리포트"));
        String body = appMentionEvent("<@U0BOT> scrum", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        verify(scrumReportService).generateReport();
        verify(scrumReportService, never()).generateFullReport();
        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void scrumFullKeywords_dispatchToFullReport() throws Exception {
        // v0.0.109: `scrum` 은 변경 리포트, 기존 전체 목록은 `scrum 전체`·`scrum all`·`스크럼 전체`(공백 여러 칸 허용)
        when(scrumReportService.generateFullReport())
                .thenReturn(CompletableFuture.completedFuture("전체"));

        // 컨트롤러는 같은 ts 를 중복 이벤트로 버린다 — 메시지마다 다른 ts (freshTs 는 초 단위라 겹친다)
        long sec = java.time.Instant.now().getEpochSecond();
        List<String> texts = List.of("scrum 전체", "SCRUM all", "스크럼   전체");
        for (int i = 0; i < texts.size(); i++) {
            mockMvc.perform(post("/api/slack/event")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(appMentionEvent("<@U0BOT> " + texts.get(i), sec + ".00000" + (i + 1))))
                    .andExpect(status().isOk());
        }

        verify(scrumReportService, org.mockito.Mockito.times(3)).generateFullReport();
        verify(scrumReportService, never()).generateReport();
    }

    @Test
    void helpCommand_sendsHelpText() throws Exception {
        String body = appMentionEvent("<@U0BOT> help", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(slackNotifier).postThreadReply(any(), any(), any());
        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void greeting_repliesWithHelp() throws Exception {
        String body = appMentionEvent("<@U0BOT> 안녕", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue())
                .contains("안녕하세요")
                .contains("솔루션 개발팀")
                .contains("/jira/software/c/projects/SLAC/boards/7")
                .contains("지라 사용법");
        verify(issueCreateService, never()).createFromSlackText(any());
        verify(issueCreateService, never()).createFromSlackText(any(), any());
    }

    @Test
    void greetingWithContent_isNotTreatedAsGreeting() throws Exception {
        // "안녕" 으로 시작해도 뒤에 내용이 붙으면 인사가 아니라 Haiku 분류로 넘어간다.
        when(intentClassifier.classify(any()))
                .thenReturn(new IntentResult("register_bug", 0.95, Map.of(), "안녕 안 되는 로그인 버그"));
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("P-1", "u")));
        String body = appMentionEvent("<@U0BOT> 안녕 안 되는 로그인 버그", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // 인사 안내가 아니라 분류기로 라우팅됨.
        verify(slackNotifier, never()).postThreadReply(any(), any(), any());
    }

    @Test
    void myWorkCommand_dispatchesToMyReport() throws Exception {
        when(scrumReportService.generateMyReport(any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(CompletableFuture.completedFuture("내 작업"));
        String body = appMentionEvent("<@U0BOT> 내작업", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // 키워드 명령은 미완료-한정 아님 → excludeDone=false
        verify(scrumReportService).generateMyReport("U1", false);
        verify(issueCreateService, never()).createFromSlackText(any());
    }

    @Test
    void myTasksIntent_incompleteOnlyPhrase_excludesDone() throws Exception {
        // "완료 안된" 조건이 의도 분류를 거쳐도 소실되지 않고 excludeDone=true 로 전달돼야 한다.
        when(intentClassifier.classify(anyString())).thenReturn(
                new IntentResult("my_tasks", 0.95, Map.of(), "보고자가 나인데 완료 안된 task 뭐가 있는지 알려줘"));
        when(scrumReportService.generateMyReport(any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(CompletableFuture.completedFuture("미완료 작업"));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 보고자가 나인데 완료 안된 task 뭐가 있는지 알려줘", freshTs())))
                .andExpect(status().isOk());

        verify(scrumReportService).generateMyReport("U1", true);
    }

    @Test
    void wantsIncompleteOnly_patterns() {
        assertThat(SlackEventController.wantsIncompleteOnly("완료 안된 task 알려줘")).isTrue();
        assertThat(SlackEventController.wantsIncompleteOnly("미완료 작업 보여줘")).isTrue();
        assertThat(SlackEventController.wantsIncompleteOnly("아직 안 끝난 일 뭐야")).isTrue();
        assertThat(SlackEventController.wantsIncompleteOnly("남은 작업 알려줘")).isTrue();
        assertThat(SlackEventController.wantsIncompleteOnly("완료되지 않은 이슈")).isTrue();
        // 긍정/무관 질의는 미완료-한정 아님
        assertThat(SlackEventController.wantsIncompleteOnly("내 작업 알려줘")).isFalse();
        assertThat(SlackEventController.wantsIncompleteOnly("내가 완료한 작업 보여줘")).isFalse();
        assertThat(SlackEventController.wantsIncompleteOnly(null)).isFalse();
    }

    // --- Bug query routing tests ---

    @Test
    void bugCommand_exact_queriesResolvedBugs() throws Exception {
        when(bugQueryService.queryResolvedBugs(any())).thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> 버그", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(bugQueryService).queryResolvedBugs(any());
        verify(intentClassifier, never()).classify(any());
    }

    @Test
    void bugQueryCommand_exact_queriesResolvedBugs() throws Exception {
        when(bugQueryService.queryResolvedBugs(any())).thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> 버그조회", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(bugQueryService).queryResolvedBugs(any());
    }

    @Test
    void bugEnglishCommand_queriesResolvedBugs() throws Exception {
        when(bugQueryService.queryResolvedBugs(any())).thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> bug", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(bugQueryService).queryResolvedBugs(any());
    }

    @Test
    void bugWithDate_queriesResolvedBugsWithCorrectDate() throws Exception {
        when(bugQueryService.queryResolvedBugs(any())).thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> 버그 2026.03.11", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(bugQueryService).queryResolvedBugs(dateCaptor.capture());
        assertThat(dateCaptor.getValue()).isEqualTo(LocalDate.of(2026, 3, 11));
    }

    @Test
    void bugWithDescriptiveText_fallsThroughToHaiku() throws Exception {
        when(intentClassifier.classify(any()))
                .thenReturn(new IntentResult("register_bug", 0.95, Map.of(), "버그 발생했어요"));
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("P-1", "u")));
        String body = appMentionEvent("<@U0BOT> 버그 발생했어요", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // Should NOT go to bug query — should fall through to Haiku
        verify(bugQueryService, never()).queryResolvedBugs(any());
        verify(intentClassifier).classify(any());
    }

    @Test
    void bugQuery_withResults_delegatesToService() throws Exception {
        // STUDY: 포맷팅 검증은 BugQueryServiceImplTest로 이동. 컨트롤러는 서비스 호출만 확인.
        when(bugQueryService.queryResolvedBugs(any()))
                .thenReturn(CompletableFuture.completedFuture(":bug: 결과"));

        String body = appMentionEvent("<@U0BOT> 버그", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(bugQueryService).queryResolvedBugs(any());
        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msgCaptor.capture());
        assertThat(msgCaptor.getValue()).contains(":bug: 결과");
    }

    @Test
    void bugQuery_noDateKeyword_defaultsTo7Days() throws Exception {
        when(bugQueryService.queryResolvedBugs(any()))
                .thenReturn(CompletableFuture.completedFuture("결과"));

        String body = appMentionEvent("<@U0BOT> 버그", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(bugQueryService).queryResolvedBugs(dateCaptor.capture());
        // 7일 전 날짜가 전달되어야 함
        LocalDate expected = LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(7);
        assertThat(dateCaptor.getValue()).isEqualTo(expected);
    }

    @Test
    void bugQuery_invalidDate_defaultsTo7DaysWithWarning() throws Exception {
        when(bugQueryService.queryResolvedBugs(any()))
                .thenReturn(CompletableFuture.completedFuture("결과"));

        String body = appMentionEvent("<@U0BOT> 버그 2026.13.40", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // 경고 메시지 + 서비스 호출 모두 발생
        verify(slackNotifier, org.mockito.Mockito.atLeast(1)).postThreadReply(any(), any(), any());
        verify(bugQueryService).queryResolvedBugs(any());
    }

    @Test
    void bugQuery_dashDateFormat_parsesCorrectly() throws Exception {
        when(bugQueryService.queryResolvedBugs(any()))
                .thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> 버그 2026-03-11", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(bugQueryService).queryResolvedBugs(dateCaptor.capture());
        assertThat(dateCaptor.getValue()).isEqualTo(LocalDate.of(2026, 3, 11));
    }

    @Test
    void bugQuery_slashDateFormat_parsesCorrectly() throws Exception {
        when(bugQueryService.queryResolvedBugs(any()))
                .thenReturn(CompletableFuture.completedFuture("결과"));
        String body = appMentionEvent("<@U0BOT> 버그 2026/03/11", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(bugQueryService).queryResolvedBugs(dateCaptor.capture());
        assertThat(dateCaptor.getValue()).isEqualTo(LocalDate.of(2026, 3, 11));
    }

    @Test
    void searchCommand_withKeyword_callsSearchService() throws Exception {
        when(issueSearchService.searchByKeyword("로그인"))
                .thenReturn(CompletableFuture.completedFuture(":mag: \"로그인\" 검색 결과 (1건)"));
        String body = appMentionEvent("<@U0BOT> 검색 로그인", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueSearchService).searchByKeyword("로그인");
        verify(slackNotifier).postThreadReply(any(), any(), any());
    }

    @Test
    void askCommand_routesSourceAndQuestionToDocQa() throws Exception {
        when(docQaService.answer("envector", "롤백은 어떻게 해?"))
                .thenReturn(CompletableFuture.completedFuture(":books: 답"));
        String ts = freshTs();

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 질문 envector 롤백은 어떻게 해?", ts)))
                .andExpect(status().isOk());

        verify(docQaService).answer("envector", "롤백은 어떻게 해?");
        verify(slackNotifier).postThreadReply("C1", ts, ":books: 답");
        verify(intentClassifier, never()).classify(anyString());
    }

    @Test
    void askCommand_english_keepsQuestionCase() throws Exception {
        when(docQaService.answer("envector", "What is IP3?"))
                .thenReturn(CompletableFuture.completedFuture("ok"));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ask envector What is IP3?", freshTs())))
                .andExpect(status().isOk());

        verify(docQaService).answer("envector", "What is IP3?");
    }

    @Test
    void askCommand_insideThread_repliesToThatThread() throws Exception {
        when(docQaService.answer(anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture("답"));
        String body = """
                {"type":"event_callback","event":{
                    "type":"app_mention","user":"U1","text":"<@U0BOT> 질문 envector 키는 어디에 둬?",
                    "channel":"C1","ts":"%s","thread_ts":"1700000000.000100"}}
                """.formatted(freshTs());

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        verify(slackNotifier).postThreadReply("C1", "1700000000.000100", "답");
    }

    @Test
    void askCommand_withoutQuestion_sendsUsage() throws Exception {
        String ts = freshTs();
        for (String text : List.of("<@U0BOT> 질문", "<@U0BOT> 질문 envector")) {
            mockMvc.perform(post("/api/slack/event")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(appMentionEvent(text, ts)))
                    .andExpect(status().isOk());
        }

        verify(docQaService, never()).answer(any(), any());
        verify(slackNotifier, org.mockito.Mockito.atLeastOnce())
                .postThreadReply("C1", ts, com.jirabot.slack.rag.DocQaService.USAGE);
    }

    @Test
    void askCommand_serviceFailure_repliesWithError() throws Exception {
        when(docQaService.answer(anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("boom")));
        String ts = freshTs();

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 질문 envector 뭐야", ts)))
                .andExpect(status().isOk());

        verify(slackNotifier).postThreadReply("C1", ts, ":x: 문서 질문 처리 중 오류가 발생했어요.");
    }

    @Test
    void searchCommand_withoutKeyword_sendsGuidance() throws Exception {
        String ts = freshTs();
        String body = appMentionEvent("<@U0BOT> 검색", ts);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueRepository, never()).searchByKeyword(any(), any());
        verify(slackNotifier).postThreadReply("C1", ts, ":mag: 검색어를 입력해주세요. 예: `@지라 검색 로그인`");
    }

    @Test
    void searchCommand_english_callsSearchService() throws Exception {
        when(issueSearchService.searchByKeyword("login"))
                .thenReturn(CompletableFuture.completedFuture(":mag: \"login\" 검색 결과가 없습니다."));
        String body = appMentionEvent("<@U0BOT> search login", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueSearchService).searchByKeyword("login");
    }

    @Test
    void semanticSearch_haiku_classifiesAsSearch_callsSearchService() throws Exception {
        when(intentClassifier.classify(any()))
                .thenReturn(new IntentResult("search", 0.90, Map.of("keyword", "로그인 에러"), "로그인 에러 관련 이슈 알려줘"));
        when(issueSearchService.searchSemantic(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(":mag: \"로그인 에러 관련 이슈 알려줘\" 검색 결과 (1건)\n• SLAC-7"));

        String body = appMentionEvent("<@U0BOT> 로그인 에러 관련 이슈 알려줘", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueSearchService).searchSemantic(any(), any());
        verify(slackNotifier).postThreadReply(any(), any(), any());
    }

    // --- Epic creation routing ---

    @Test
    void epicKeyword_routesToEpicCreation_bypassingHaiku() throws Exception {
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("ES2-9", "u")));
        String body = appMentionEvent("<@U0BOT> 에픽 GCP marketplace 배포 확장", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<IntentResult> intentCaptor = ArgumentCaptor.forClass(IntentResult.class);
        verify(issueCreateService).createFromSlackText(any(), intentCaptor.capture());
        assertThat(intentCaptor.getValue().intent()).isEqualTo("register_epic");
        // 결정적 경로 — Haiku 분류를 거치지 않아야 한다.
        verify(intentClassifier, never()).classify(any());
    }

    @Test
    void englishEpicKeyword_routesToEpicCreation() throws Exception {
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("ES2-9", "u")));
        String body = appMentionEvent("<@U0BOT> create an epic for billing revamp", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        verify(issueCreateService).createFromSlackText(any(), any());
        verify(intentClassifier, never()).classify(any());
    }

    @Test
    void nonEpicText_doesNotRouteToEpic_fallsThroughToHaiku() throws Exception {
        when(intentClassifier.classify(any()))
                .thenReturn(new IntentResult("register_bug", 0.95, Map.of(), "로그인 버그"));
        when(issueCreateService.createFromSlackText(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(IssueCreateResult.ok("P-1", "u")));
        String body = appMentionEvent("<@U0BOT> 로그인 버그 있어요", freshTs());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        // 에픽 키워드 없음 → Haiku 분류로 진행
        verify(intentClassifier).classify(any());
    }

    @Test
    void containsEpicKeyword_detectsWordBoundaries() {
        assertThat(SlackEventController.containsEpicKeyword("에픽 만들어줘")).isTrue();
        assertThat(SlackEventController.containsEpicKeyword("에픽을 추가해줘")).isTrue();
        assertThat(SlackEventController.containsEpicKeyword("create epic for X")).isTrue();
        assertThat(SlackEventController.containsEpicKeyword("EPIC 배포 확장")).isTrue();
        assertThat(SlackEventController.containsEpicKeyword("로그인 버그 있어요")).isFalse();
        assertThat(SlackEventController.containsEpicKeyword("epicenter 측정")).isFalse();
        assertThat(SlackEventController.containsEpicKeyword(null)).isFalse();
        assertThat(SlackEventController.containsEpicKeyword("")).isFalse();
    }

    @Test
    void appMention_stripsMentionTag() {
        // "<@U0AT5U95C4T> 로그인 에러" → "로그인 에러"
        assertThat(
                SlackEventController.stripMention("<@U0AT5U95C4T> 로그인 에러")).isEqualTo("로그인 에러");
        assertThat(
                SlackEventController.stripMention("<@U0AT5U95C4T>  멀티스페이스")).isEqualTo("멀티스페이스");
        assertThat(
                SlackEventController.stripMention(null)).isEmpty();
    }

    @Test
    void midTextBotMention_takesOnlyTextAfterBotMention() {
        // 실사고: 1행은 다른 사람에게 한 말, 2행에 봇 멘션 — 봇 멘션 "이후"만 명령이다 (v0.0.64).
        String text = "<@U_PARK> 님, 오늘 중으로 통합 설계 가능할까요?\n\n"
                + "<@U0BOT> \"GraphRAG 서버 데이터 플로우 설계\" 이슈를 만들어줄래?";
        assertThat(SlackEventController.stripMention(text, "U0BOT"))
                .isEqualTo("\"GraphRAG 서버 데이터 플로우 설계\" 이슈를 만들어줄래?");
        // 선두 봇 멘션은 기존과 동일
        assertThat(SlackEventController.stripMention("<@U0BOT> 할당 ES2-1 <@U5>", "U0BOT"))
                .isEqualTo("할당 ES2-1 <@U5>");
        // botUserId 미상 → 기존 선두-멘션 제거 폴백
        assertThat(SlackEventController.stripMention("<@U0BOT> 로그인 에러", null))
                .isEqualTo("로그인 에러");
    }

    @Test
    void underEpicPhrase_isNotEpicCreation() {
        // "에픽 아래에 만들어줘"는 에픽 하위 이슈 생성 — 에픽 생성 트리거 아님 (v0.0.64).
        assertThat(SlackEventController.containsEpicKeyword("이슈를 관련 에픽 아래에 만들어줄래?")).isFalse();
        assertThat(SlackEventController.containsEpicKeyword("enword DBMS epic 아래에 task로 생성해줘")).isFalse();
        assertThat(SlackEventController.containsEpicKeyword("create under the epic EFR")).isFalse();
        // 에픽 자체 생성은 여전히 트리거
        assertThat(SlackEventController.containsEpicKeyword("에픽 GCP marketplace 배포 확장")).isTrue();
        assertThat(SlackEventController.containsEpicKeyword("epic: audit pipeline")).isTrue();
    }

    // --- 이슈 키 조회 카드 ---

    @Test
    void extractCardIssueKey_matchesKeyAloneAndWithFillers() {
        assertThat(SlackEventController.extractCardIssueKey("ES2-123")).isEqualTo("ES2-123");
        assertThat(SlackEventController.extractCardIssueKey("ES2-123 보여줘")).isEqualTo("ES2-123");
        assertThat(SlackEventController.extractCardIssueKey("이슈 ES2-123 상세")).isEqualTo("ES2-123");
        assertThat(SlackEventController.extractCardIssueKey("조회 ES2-123")).isEqualTo("ES2-123");
        assertThat(SlackEventController.extractCardIssueKey("ES2-123 status?")).isEqualTo("ES2-123");
    }

    @Test
    void extractCardIssueKey_rejectsSentencesAndMultipleKeys() {
        // 키를 언급만 하는 서술문 — 이슈 생성/검색 흐름을 가로채면 안 된다.
        assertThat(SlackEventController.extractCardIssueKey("ES2-123 때문에 빌드가 깨져요")).isNull();
        assertThat(SlackEventController.extractCardIssueKey("ES2-1 ES2-2 비교해줘")).isNull();
        assertThat(SlackEventController.extractCardIssueKey("로그인 페이지 500 에러")).isNull();
        assertThat(SlackEventController.extractCardIssueKey("")).isNull();
        assertThat(SlackEventController.extractCardIssueKey(null)).isNull();
    }

    @Test
    void issueKeyCommand_localIssue_postsCardBlocks() throws Exception {
        var issue = new com.jirabot.slack.entity.IssueEntity(
                "SLAC-7", "로그인 500 에러", "버그", "진행 중", "진행 중",
                "Alice", 2.0, null, "상세 설명", java.time.Instant.now(), java.time.Instant.now());
        when(issueRepository.findByIssueKey("SLAC-7")).thenReturn(java.util.Optional.of(issue));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-7", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<String> blocks = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postBlockMessage(org.mockito.ArgumentMatchers.eq("C1"),
                any(), any(), blocks.capture());
        assertThat(blocks.getValue()).contains("SLAC-7").contains("진행 중").contains("Alice");
        // 진행 중 카드 → 검토/완료 버튼 노출
        assertThat(blocks.getValue()).contains(com.jirabot.slack.util.BlockKitBuilder.ACTION_IN_REVIEW);
        verify(jiraApiClient, never()).getIssue(any());
    }

    @Test
    void issueKeyCommand_unknownIssue_fallsBackToLiveThenNotFound() throws Exception {
        when(issueRepository.findByIssueKey("SLAC-99")).thenReturn(java.util.Optional.empty());
        when(jiraApiClient.getIssue("SLAC-99")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-99", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).getIssue("SLAC-99");
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("찾을 수 없");
    }

    // --- 담당자 지정 ---

    @Test
    void assignCommand_byName_assignsAndRepliesWithIssueKey() throws Exception {
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U9", "홍길동S", "홍길동", "acc-77");
        when(userMappingRepository.findByJiraDisplayName("홍길동")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.assignIssue("SLAC-7", "acc-77")).thenReturn(true);
        when(issueRepository.findByIssueKey("SLAC-7")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당 SLAC-7 홍길동", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).assignIssue("SLAC-7", "acc-77");
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postMessage(any(), msg.capture());
        // 응답은 항상 대상 이슈 키를 명시한다 (스레드 모호성 안전장치).
        assertThat(msg.getValue()).contains("SLAC-7").contains("홍길동");
    }

    @Test
    void assignCommand_unregisteredMention_warnsWithoutAssigning() throws Exception {
        when(userMappingRepository.findBySlackUserId("U5")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당 SLAC-7 <@U5>", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).assignIssue(any(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postMessage(any(), msg.capture());
        assertThat(msg.getValue()).contains("매핑이 없습니다");
    }

    @Test
    void assignCommand_badFormat_showsUsage() throws Exception {
        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당 홍길동", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).assignIssue(any(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("사용법");
    }

    // --- 하위작업 by 키/이름 (스레드 밖) ---

    private static com.jirabot.slack.client.dto.SprintIssue sprintIssue(
            String key, String type, boolean subtask) {
        return new com.jirabot.slack.client.dto.SprintIssue(
                key, "부모 요약", "진행 중", "진행 중", "Alice", "Alice", type, subtask,
                3.0, null, null, null, null);
    }

    @Test
    void subtaskByKey_createsUnderResolvedParent() throws Exception {
        stubIssueAction(spec("subtask", "SLAC-100", null, null, null, null, null, null, true, null, "테스트 작성"));
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.getIssue("SLAC-100")).thenReturn(
                java.util.Optional.of(sprintIssue("SLAC-100", "스토리", false)));
        when(issueCreateService.classifyOnly(anyString(), any())).thenReturn(
                new com.jirabot.slack.client.dto.IssueClassification(
                        com.jirabot.slack.client.dto.IssueClassification.IssueType.FEATURE, 2, "테스트 작성", "테스트 작성"));
        when(jiraApiClient.createSubTask(eq("SLAC-100"), anyString(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn("SLAC-101");

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-100에 하위작업으로 '테스트 작성' 추가해줘", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).createSubTask(eq("SLAC-100"), eq("테스트 작성"), org.mockito.ArgumentMatchers.eq(2), eq("acc-1"));
        verify(issueCreateService, never()).createFromSlackText(any(), any());
    }

    @Test
    void subtaskByName_resolvesNameThenCreates() throws Exception {
        stubIssueAction(spec("subtask", null, null, null, null, null, null, null, true, "결제 모듈", "환불 처리"));
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.findIssueKeyByName("결제 모듈")).thenReturn(java.util.Optional.of("SLAC-50"));
        when(jiraApiClient.getIssue("SLAC-50")).thenReturn(
                java.util.Optional.of(sprintIssue("SLAC-50", "스토리", false)));
        when(issueCreateService.classifyOnly(anyString(), any())).thenReturn(
                new com.jirabot.slack.client.dto.IssueClassification(
                        com.jirabot.slack.client.dto.IssueClassification.IssueType.FEATURE, 1, "환불 처리", "환불 처리"));
        when(jiraApiClient.createSubTask(eq("SLAC-50"), anyString(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn("SLAC-51");

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 결제 모듈 스토리 아래에 하위작업으로 '환불 처리' 추가", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).findIssueKeyByName("결제 모듈");
        verify(jiraApiClient).createSubTask(eq("SLAC-50"), eq("환불 처리"), org.mockito.ArgumentMatchers.eq(1), eq("acc-1"));
    }

    @Test
    void subtaskUnderEpic_rejectedWithGuidance() throws Exception {
        stubIssueAction(spec("subtask", "SLAC-200", null, null, null, null, null, null, true, null, "무언가"));
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.getIssue("SLAC-200")).thenReturn(
                java.util.Optional.of(sprintIssue("SLAC-200", "에픽", false)));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-200에 하위작업으로 '무언가' 추가", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).createSubTask(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("에픽");
    }

    @Test
    void subtaskUnderSubtask_rejected() throws Exception {
        stubIssueAction(spec("subtask", "SLAC-300", null, null, null, null, null, null, true, null, "무언가"));
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.getIssue("SLAC-300")).thenReturn(
                java.util.Optional.of(sprintIssue("SLAC-300", "하위 작업", true)));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-300에 하위작업으로 '무언가' 추가", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).createSubTask(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("하위작업");
    }

    @Test
    void subtaskByName_notFound_repliesNotFound() throws Exception {
        stubIssueAction(spec("subtask", null, null, null, null, null, null, null, true, "없는 이슈", "무언가"));
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.findIssueKeyByName("없는 이슈")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 없는 이슈 스토리 아래에 하위작업으로 '무언가' 추가", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).createSubTask(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("찾을 수 없");
    }

    @Test
    void subtaskByKey_unregisteredUser_blocked() throws Exception {
        stubIssueAction(spec("subtask", "SLAC-100", null, null, null, null, null, null, true, null, "무언가"));
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.empty());
        when(jiraApiClient.getIssue("SLAC-100")).thenReturn(
                java.util.Optional.of(sprintIssue("SLAC-100", "스토리", false)));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> SLAC-100에 하위작업으로 '무언가' 추가", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).createSubTask(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    // --- 이슈 링크 ---

    private void stubBlocksLinkType() {
        when(jiraApiClient.getIssueLinkTypes()).thenReturn(List.of(
                new com.jirabot.slack.client.dto.IssueLinkType("10000", "Blocks", "is blocked by", "blocks"),
                new com.jirabot.slack.client.dto.IssueLinkType("10003", "Relates", "relates to", "relates to")));
    }

    @Test
    void linkCommand_confidentDirection_createsLinkWithCorrectSlots() throws Exception {
        stubIssueAction(spec("link", "ES2-1352", "ES2-1532", null, null, "blocks", "ES2-1352", "ES2-1532", true, null, null));
        stubBlocksLinkType();
        when(jiraApiClient.linkIssues(anyString(), anyString(), anyString())).thenReturn(true);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1352가 ES2-1532에 block 되고 있으니 연결해줘", freshTs())))
                .andExpect(status().isOk());

        // 1352 is blocked by 1532 → inward=1352, outward=1532
        verify(jiraApiClient).linkIssues(eq("ES2-1352"), eq("ES2-1532"), eq("Blocks"));
    }

    @Test
    void linkCommand_ambiguousDirection_postsConfirmButtons() throws Exception {
        stubIssueAction(spec("link", "ES2-10", "ES2-20", null, null, "blocks", "ES2-10", "ES2-20", false, null, null));
        stubBlocksLinkType();

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-10 ES2-20 block 연결", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).linkIssues(anyString(), anyString(), anyString());
        ArgumentCaptor<String> blocks = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postBlockMessage(any(), any(), any(), blocks.capture());
        assertThat(blocks.getValue()).contains(com.jirabot.slack.util.BlockKitBuilder.ACTION_LINK_CONFIRM);
    }

    @Test
    void linkCommand_unknownType_repliesAvailableList() throws Exception {
        stubIssueAction(spec("link", "ES2-10", "ES2-20", null, null, "duplicate", "ES2-20", "ES2-10", true, null, null));
        // Duplicate 타입이 없는 사이트 → 사용 가능 목록 안내
        when(jiraApiClient.getIssueLinkTypes()).thenReturn(List.of(
                new com.jirabot.slack.client.dto.IssueLinkType("10000", "Blocks", "is blocked by", "blocks")));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-10이 ES2-20과 중복이야 연결해줘", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).linkIssues(anyString(), anyString(), anyString());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("Blocks");
    }

    // --- 필드 수정 / 스프린트 이동 ---

    @Test
    void updateStoryPoint_validScale_updatesField() throws Exception {
        stubIssueAction(spec("update_sp", "ES2-100", null, null, "3", null, null, null, true, null, null));
        when(jiraApiClient.updateIssueFields(eq("ES2-100"), any())).thenReturn(true);
        when(issueRepository.findByIssueKey("ES2-100")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-100 SP 3으로 변경", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(jiraApiClient).updateIssueFields(eq("ES2-100"), fields.capture());
        // 기본 SP 필드는 customfield_10036, 값은 double 3.0
        assertThat(fields.getValue()).containsEntry("customfield_10036", 3.0);
    }

    @Test
    void updateStoryPoint_offScale_rejectedWithoutApiCall() throws Exception {
        stubIssueAction(spec("update_sp", "ES2-100", null, null, "4", null, null, null, true, null, null));
        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-100 SP 4로 변경", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).updateIssueFields(anyString(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("1·2·3·5·8");
    }

    @Test
    void updateSummary_quoted_updatesField() throws Exception {
        stubIssueAction(spec("update_summary", "ES2-9", null, null, "새 로그인 플로우", null, null, null, true, null, null));
        when(jiraApiClient.updateIssueFields(eq("ES2-9"), any())).thenReturn(true);
        when(issueRepository.findByIssueKey("ES2-9")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-9 제목을 '새 로그인 플로우'로 변경", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(jiraApiClient).updateIssueFields(eq("ES2-9"), fields.capture());
        assertThat(fields.getValue()).containsEntry("summary", "새 로그인 플로우");
    }

    @Test
    void updatePriority_resolvesNameFromSite() throws Exception {
        stubIssueAction(spec("update_priority", "ES2-1", null, null, "High", null, null, null, true, null, null));
        when(jiraApiClient.getPriorities()).thenReturn(List.of(
                new com.jirabot.slack.client.dto.PriorityInfo("2", "High"),
                new com.jirabot.slack.client.dto.PriorityInfo("3", "Medium")));
        when(jiraApiClient.updateIssueFields(eq("ES2-1"), any())).thenReturn(true);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 우선순위 높음으로", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(jiraApiClient).updateIssueFields(eq("ES2-1"), fields.capture());
        assertThat(fields.getValue()).containsEntry("priority", Map.of("name", "High"));
    }

    @Test
    void updateDueDate_absolute_setsIso() throws Exception {
        stubIssueAction(spec("update_due", "ES2-1", null, null, "2026-07-10", null, null, null, true, null, null));
        when(jiraApiClient.updateIssueFields(eq("ES2-1"), any())).thenReturn(true);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 마감일 2026-07-10", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(jiraApiClient).updateIssueFields(eq("ES2-1"), fields.capture());
        assertThat(fields.getValue()).containsEntry("duedate", "2026-07-10");
    }

    @Test
    void sprintMove_movesToActiveSprint() throws Exception {
        stubIssueAction(spec("sprint_move", "ES2-123", null, null, null, null, null, null, true, null, null));
        when(jiraApiClient.moveToActiveSprint("ES2-123")).thenReturn(true);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-123 스프린트로 옮겨줘", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).moveToActiveSprint("ES2-123");
    }

    // --- 링크 조회 / 해제 ---

    @Test
    void linkList_rendersLinks() throws Exception {
        stubIssueAction(spec("list_links", "ES2-1", null, null, null, null, null, null, true, null, null));
        when(jiraApiClient.getIssueLinks("ES2-1")).thenReturn(List.of(
                new com.jirabot.slack.client.dto.IssueLinkInfo("5001", "blocks", "ES2-2", "결제"),
                new com.jirabot.slack.client.dto.IssueLinkInfo("5002", "is blocked by", "ES2-3", "인증")));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 링크 보여줘", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("ES2-2").contains("blocks").contains("ES2-3");
    }

    @Test
    void linkList_noLinks_repliesEmpty() throws Exception {
        stubIssueAction(spec("list_links", "ES2-1", null, null, null, null, null, null, true, null, null));
        when(jiraApiClient.getIssueLinks("ES2-1")).thenReturn(List.of());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 링크 목록 알려줘", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("링크가 없");
    }

    @Test
    void unlink_findsLinkIdAndDeletes() throws Exception {
        stubIssueAction(spec("unlink", "ES2-1", "ES2-2", null, null, null, null, null, true, null, null));
        when(jiraApiClient.getIssueLinks("ES2-1")).thenReturn(List.of(
                new com.jirabot.slack.client.dto.IssueLinkInfo("5001", "blocks", "ES2-2", "결제")));
        when(jiraApiClient.deleteIssueLink("5001")).thenReturn(true);

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 ES2-2 링크 해제해줘", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).deleteIssueLink("5001");
    }

    @Test
    void unlink_noLinkBetweenPair_repliesNotFound() throws Exception {
        stubIssueAction(spec("unlink", "ES2-1", "ES2-2", null, null, null, null, null, true, null, null));
        when(jiraApiClient.getIssueLinks("ES2-1")).thenReturn(List.of(
                new com.jirabot.slack.client.dto.IssueLinkInfo("5001", "blocks", "ES2-9", "다른것")));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 ES2-2 링크 해제", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).deleteIssueLink(anyString());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("링크가 없");
    }

    // --- NL 담당자 변경 ---

    @Test
    void nlAssign_routesToExecuteAssign_notSearch() throws Exception {
        stubIssueAction(spec("assign", "ES2-1190", null, "최아록", null, null, null, null, true, null, null));
        // 동기 케이스: "ES2-1190 담당자를 최아록으로" 가 search 로 오분류되던 버그 (v0.0.61)
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U9", "최아록S", "최아록", "acc-choi");
        when(userMappingRepository.findByJiraDisplayName("최아록")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.assignIssue("ES2-1190", "acc-choi")).thenReturn(true);
        when(issueRepository.findByIssueKey("ES2-1190")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1190 담당자를 최아록으로", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).assignIssue("ES2-1190", "acc-choi");
        verify(issueSearchService, never()).searchSemantic(any(), any());
    }

    @Test
    void assigneeQuery_showsIssueCard() throws Exception {
        // "담당자 누구야"는 변경이 아니라 조회 → 카드 응답(카드에 담당자 필드 있음)
        var issue = new com.jirabot.slack.entity.IssueEntity(
                "ES2-7", "요약", "버그", "진행 중", "진행 중",
                "최아록", 2.0, null, null, java.time.Instant.now(), java.time.Instant.now());
        when(issueRepository.findByIssueKey("ES2-7")).thenReturn(java.util.Optional.of(issue));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-7 담당자 누구야", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).assignIssue(any(), any());
        ArgumentCaptor<String> blocks = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postBlockMessage(any(), any(), any(), blocks.capture());
        assertThat(blocks.getValue()).contains("최아록");
    }

    // --- 담당자 이름 해석 체인 (v0.0.63) ---

    @Test
    void assignByKoreanName_resolvesViaSlackDisplayName() throws Exception {
        stubIssueAction(spec("assign", "ES2-1190", null, "최아록", null, null, null, null, true, null, null));
        // 동기 케이스: 매핑이 slack=최아록/jira=choiahrok 인데 "최아록"으로 지정 — jira 표시명 조회는 실패해도
        // slack 표시명 조회로 해석돼야 한다.
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U8", "최아록", "choiahrok", "acc-choi");
        when(userMappingRepository.findByJiraDisplayName("최아록")).thenReturn(java.util.Optional.empty());
        when(userMappingRepository.findBySlackDisplayName("최아록")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.assignIssue("ES2-1190", "acc-choi")).thenReturn(true);
        when(issueRepository.findByIssueKey("ES2-1190")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1190 담당자를 최아록으로", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).assignIssue("ES2-1190", "acc-choi");
        // Jira user search 폴백까지 가지 않아야 한다
        verify(jiraApiClient, never()).findAccountId(any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postMessage(any(), msg.capture());
        assertThat(msg.getValue()).contains("최아록"); // 응답 표기는 사용자가 부른 한국어 이름
    }

    @Test
    void assignByPartialName_uniqueMatch_resolves() throws Exception {
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U8", "최아록", "choiahrok", "acc-choi");
        when(userMappingRepository.searchByAnyDisplayName("아록")).thenReturn(List.of(mapping));
        when(jiraApiClient.assignIssue("ES2-1", "acc-choi")).thenReturn(true);
        when(issueRepository.findByIssueKey("ES2-1")).thenReturn(java.util.Optional.empty());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당 ES2-1 아록", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).assignIssue("ES2-1", "acc-choi");
    }

    @Test
    void assignByPartialName_multipleMatches_asksToDisambiguate() throws Exception {
        when(userMappingRepository.searchByAnyDisplayName("박")).thenReturn(List.of(
                new com.jirabot.slack.entity.UserMappingEntity("U1", "박송협", "Song Hyeop Park", "acc-1"),
                new com.jirabot.slack.entity.UserMappingEntity("U2", "박수영", "Suyeong Park", "acc-2")));

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당 ES2-1 박", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).assignIssue(any(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postMessage(any(), msg.capture());
        assertThat(msg.getValue()).contains("여러 명").contains("박송협").contains("박수영");
    }

    // --- issue_action 경로 (v0.0.65) ---

    @Test
    void issueAction_lowConfidence_repliesGuidanceAndRecordsFailure() throws Exception {
        stubIssueAction(com.jirabot.slack.client.dto.IssueActionSpec.none());

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> ES2-1 뭔가 좀 해줘", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient, never()).assignIssue(any(), any());
        verify(intentFailureRepository).save(any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(any(), any(), msg.capture());
        assertThat(msg.getValue()).contains("파악하지 못했어요");
    }

    @Test
    void subtaskPrefix_instantPath_noLlmCalls() throws Exception {
        // "간단한 건 빠르게": 명령형 prefix 는 Haiku/Sonnet 없이 즉시 실행
        var mapping = new com.jirabot.slack.entity.UserMappingEntity("U1", "김S", "김", "acc-1");
        when(userMappingRepository.findBySlackUserId("U1")).thenReturn(java.util.Optional.of(mapping));
        when(jiraApiClient.getIssue("ES2-77")).thenReturn(
                java.util.Optional.of(sprintIssue("ES2-77", "스토리", false)));
        when(issueCreateService.classifyOnly(anyString(), any())).thenReturn(
                new com.jirabot.slack.client.dto.IssueClassification(
                        com.jirabot.slack.client.dto.IssueClassification.IssueType.FEATURE, 1, "빠른 하위작업", "s"));
        when(jiraApiClient.createSubTask(eq("ES2-77"), anyString(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn("ES2-78");

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 하위작업 ES2-77 빠른 하위작업", freshTs())))
                .andExpect(status().isOk());

        verify(jiraApiClient).createSubTask(eq("ES2-77"), anyString(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(intentClassifier, never()).classify(any());
        verify(claudeApiClient, never()).extractIssueAction(any());
    }

    // --- 할당알림 토글 ---

    @Test
    void assignDmOnCommand_callsEnable() throws Exception {
        when(reminderSubscriptionService.enableAssignDm("U1")).thenReturn(":bell: 할당 알림이 켜졌습니다.");

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당알림 on", freshTs())))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService).enableAssignDm("U1");
    }

    @Test
    void assignDmOffCommand_callsDisable() throws Exception {
        when(reminderSubscriptionService.disableAssignDm("U1")).thenReturn(":no_bell: 할당 알림이 꺼졌습니다.");

        mockMvc.perform(post("/api/slack/event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 할당알림 off", freshTs())))
                .andExpect(status().isOk());

        verify(reminderSubscriptionService).disableAssignDm("U1");
    }

    // --- 분류기 시스템 오류 안내 (v0.0.106) — "이해 못 함"과 구분하고 운영자를 태그한다 ---

    @Test
    void classifierFailure_repliesTryLater_tagsOps_andRecordsError() throws Exception {
        when(intentClassifier.classify(anyString())).thenReturn(IntentResult.failed("x"));

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 지피유 테스트 티켓 만들어줘", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(eq("C1"), any(), msg.capture());
        assertThat(msg.getValue())
                .contains("시스템 오류")
                .contains("잠시 후 다시 시도해 주세요")
                .contains("<@UOPS> 확인해주세요")
                .doesNotContain("이해하지 못했어요");
        ArgumentCaptor<IntentFailureEntity> saved = ArgumentCaptor.forClass(IntentFailureEntity.class);
        verify(intentFailureRepository).save(saved.capture());
        assertThat(saved.getValue().getErrorType()).isEqualTo("CLASSIFIER_ERROR");
        verify(issueCreateService, never()).createFromSlackText(any(), any());
    }

    @Test
    void unknownIntent_stillSaysNotUnderstood_withoutTaggingOps() throws Exception {
        when(intentClassifier.classify(anyString())).thenReturn(IntentResult.unknown("x"));

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON)
                        .content(appMentionEvent("<@U0BOT> 아무말 대잔치", freshTs())))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(eq("C1"), any(), msg.capture());
        assertThat(msg.getValue()).contains("이해하지 못했어요").doesNotContain("<@");
        ArgumentCaptor<IntentFailureEntity> saved = ArgumentCaptor.forClass(IntentFailureEntity.class);
        verify(intentFailureRepository).save(saved.capture());
        // unknown 은 confidence 0 이라 기존대로 LOW_CONFIDENCE 로 남는다 — 시스템 오류(CLASSIFIER_ERROR)가 아니다
        assertThat(saved.getValue().getErrorType()).isEqualTo("LOW_CONFIDENCE");
    }

    @Test
    void threadActionClassifierFailure_repliesTryLaterInThread() throws Exception {
        IssueEntity parent = mock(IssueEntity.class);
        when(parent.getIssueKey()).thenReturn("SLAC-1");
        when(issueRepository.findBySlackChannelAndSlackThreadTs("C1", "1700000000.000100"))
                .thenReturn(java.util.Optional.of(parent));
        when(slackNotifier.getThreadMessages(any(), any())).thenReturn(List.of());
        when(threadActionClassifier.classify(any(), any(), anyString())).thenReturn(ThreadActionResult.failed("x"));
        String body = """
                {"type":"event_callback","event":{
                    "type":"app_mention","user":"U1","text":"<@U0BOT> 이거 내일까지로 바꿔줘",
                    "channel":"C1","ts":"%s","thread_ts":"1700000000.000100"}}
                """.formatted(freshTs());

        mockMvc.perform(post("/api/slack/event").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(slackNotifier).postThreadReply(eq("C1"), eq("1700000000.000100"), msg.capture());
        assertThat(msg.getValue()).contains("잠시 후 다시 시도해 주세요").contains("<@UOPS>")
                .doesNotContain("이해하지 못했어요");
        ArgumentCaptor<IntentFailureEntity> saved = ArgumentCaptor.forClass(IntentFailureEntity.class);
        verify(intentFailureRepository).save(saved.capture());
        assertThat(saved.getValue().getErrorType()).isEqualTo("CLASSIFIER_ERROR");
    }

    @Test
    void systemErrorReply_withoutOpsUser_hasNoMention() {
        assertThat(SlackEventController.systemErrorReply(null)).contains("잠시 후 다시").doesNotContain("<@");
        assertThat(SlackEventController.systemErrorReply("  ")).doesNotContain("<@").doesNotContain("확인해주세요");
        assertThat(SlackEventController.systemErrorReply(" U123 ")).endsWith("<@U123> 확인해주세요.");
    }
}
