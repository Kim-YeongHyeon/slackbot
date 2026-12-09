package com.jirabot.slack.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jirabot.slack.client.JiraApiClient;
import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.client.dto.IssueChange;
import com.jirabot.slack.client.dto.SprintIssue;
import com.jirabot.slack.client.dto.SprintIssueChanges;
import com.jirabot.slack.client.dto.StatusInfo;
import com.jirabot.slack.config.JiraProperties;
import com.jirabot.slack.entity.IssueEntity;
import com.jirabot.slack.entity.StatusCategory;
import com.jirabot.slack.repository.IssueRepository;
import com.jirabot.slack.repository.UserMappingRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// v0.0.109: `@지라 scrum` 변경 리포트 — 기간 계산, 변경 접기, 사람별 묶기, Jira 실패 시 전체 리포트 대체.
// 데이터는 전부 가상(이름·키·제목).
class ScrumChangeReportTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int SPRINT = 42;
    private static final LocalTime START = LocalTime.of(11, 0);
    private static final LocalTime END = LocalTime.of(10, 15);
    // 2026-12-08 은 화요일. 기간 = 12/07(월) 11:00 ~ 12/08(화) 10:15
    private static final ZonedDateTime TUE_1020 = ZonedDateTime.of(2026, 12, 8, 10, 20, 0, 0, KST);

    private final IssueRepository issueRepository = mock(IssueRepository.class);
    private final JiraApiClient jira = mock(JiraApiClient.class);
    private final JiraProperties jiraProps = new JiraProperties(
            "https://example.atlassian.net", "u@x.com", "token", "PROJ", null, null);
    private final List<IssueEntity> dbIssues = new ArrayList<>();
    private ScrumReportServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ScrumReportServiceImpl(issueRepository, mock(UserMappingRepository.class),
                mock(SlackNotifier.class), jiraProps, jira, START, END,
                Clock.fixed(TUE_1020.toInstant(), KST));
        when(issueRepository.findLatestSprintInfo(any()))
                .thenReturn(Arrays.<Object[]>asList(new Object[]{SPRINT, "Sprint 5"}));
        when(issueRepository.findBySprintId(SPRINT)).thenReturn(dbIssues);
        // 상태 목록은 한국어(이슈 필드와 같은 언어), 변경 기록의 이름은 영어 — 실제 사이트와 같은 어긋남
        when(jira.getStatuses()).thenReturn(List.of(
                new StatusInfo("1", "해야 할 일", "new"), new StatusInfo("2", "진행 중", "indeterminate"),
                new StatusInfo("3", "검토 중", "indeterminate"), new StatusInfo("4", "완료", "done"),
                new StatusInfo("5", "Backlog", "new")));
        // 상태 이름 → 분류 사전의 재료 (DB 현재 값)
        db("PROJ-90", "To Do", StatusCategory.TODO, "사람D", 3.0);
        db("PROJ-91", "In Progress", StatusCategory.IN_PROGRESS, "사람D", 2.0);
        db("PROJ-92", "Done", StatusCategory.DONE, "사람E", 5.0);
        db("PROJ-93", "In Review", StatusCategory.IN_PROGRESS, "사람E", 1.0);
    }

    // ===== 기간 계산 =====

    @Test
    void window_tuesdayAfterEnd_isMonday1100ToTuesday1015() {
        var w = ScrumReportServiceImpl.window(TUE_1020, START, END);
        assertThat(w.start()).isEqualTo(ZonedDateTime.of(2026, 12, 7, 11, 0, 0, 0, KST));
        assertThat(w.end()).isEqualTo(ZonedDateTime.of(2026, 12, 8, 10, 15, 0, 0, KST));
    }

    @Test
    void window_monday_startsFridayAndSkipsWeekend() {
        var w = ScrumReportServiceImpl.window(ZonedDateTime.of(2026, 12, 7, 10, 20, 0, 0, KST), START, END);
        assertThat(w.start()).isEqualTo(ZonedDateTime.of(2026, 12, 4, 11, 0, 0, 0, KST));
        assertThat(w.end()).isEqualTo(ZonedDateTime.of(2026, 12, 7, 10, 15, 0, 0, KST));
    }

    @Test
    void window_beforeEndTime_endsNow() {
        ZonedDateTime wed0900 = ZonedDateTime.of(2026, 12, 9, 9, 0, 0, 0, KST);
        var w = ScrumReportServiceImpl.window(wed0900, START, END);
        assertThat(w.start()).isEqualTo(ZonedDateTime.of(2026, 12, 8, 11, 0, 0, 0, KST));
        assertThat(w.end()).isEqualTo(wed0900);
    }

    @Test
    void window_saturdayAndSunday_startFriday() {
        var sat = ScrumReportServiceImpl.window(ZonedDateTime.of(2026, 12, 5, 14, 0, 0, 0, KST), START, END);
        var sun = ScrumReportServiceImpl.window(ZonedDateTime.of(2026, 12, 6, 14, 0, 0, 0, KST), START, END);
        assertThat(sat.start()).isEqualTo(ZonedDateTime.of(2026, 12, 4, 11, 0, 0, 0, KST));
        assertThat(sun.start()).isEqualTo(ZonedDateTime.of(2026, 12, 4, 11, 0, 0, 0, KST));
    }

    @Test
    void invalidWindowTime_failsAtConstruction() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ScrumReportServiceImpl(
                        issueRepository, mock(UserMappingRepository.class), mock(SlackNotifier.class),
                        jiraProps, jira, "11시", "10:15"))
                .isInstanceOf(java.time.format.DateTimeParseException.class);
    }

    // ===== 변경 리포트 =====

    @Test
    void report_showsEachKindOfChange_groupedByPerson() throws Exception {
        changes(
                issue("PROJ-1", "로그인 오류 수정", "Done", StatusCategory.DONE, "사람A", 2,
                        st("In Review", "Done", "2026-12-07T15:00:00.000+0900")),
                issue("PROJ-2", "캐시 만료 처리", "In Progress", StatusCategory.IN_PROGRESS, "사람A", 0,
                        st("To Do", "In Progress", "2026-12-08T09:30:00.000+0900")),
                issue("PROJ-3", "API 문서", "In Review", StatusCategory.IN_PROGRESS, "사람B", 0,
                        st("In Progress", "In Review", "2026-12-07T16:00:00.000+0900")),
                issue("PROJ-4", "모니터링 알림", "To Do", StatusCategory.TODO, "사람B", 0,
                        new IssueChange(IssueChange.ASSIGNEE, "사람C", "사람B", "acc-c", "acc-b", "2026-12-07T17:00:00.000+0900")),
                issue("PROJ-5", "배포 스크립트", "To Do", StatusCategory.TODO, "사람A", 0,
                        new IssueChange(IssueChange.SPRINT, "Sprint 4", "Sprint 4, Sprint 5", "41", "41, 42", "2026-12-08T08:00:00.000+0900")),
                issue("PROJ-6", "로그 보존 기간", "To Do", StatusCategory.TODO, "사람B", 3,
                        new IssueChange(IssueChange.STORY_POINTS, "2", "3.0", null, null, "2026-12-08T10:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains("어제 대비 변경")
                .contains("12/07(월) 11:00 ~ 12/08(화) 10:15");
        assertThat(r).contains(":white_check_mark: <https://example.atlassian.net/browse/PROJ-1|PROJ-1> 로그인 오류 수정 (SP 2) — 검토 중 → 완료");
        assertThat(r).contains(":hammer: <https://example.atlassian.net/browse/PROJ-2|PROJ-2> 캐시 만료 처리 — 해야 할 일 → 진행 중");
        assertThat(r).contains(":arrows_counterclockwise: <https://example.atlassian.net/browse/PROJ-3|PROJ-3> API 문서 — 진행 중 → 검토 중");
        assertThat(r).contains(":busts_in_silhouette: <https://example.atlassian.net/browse/PROJ-4|PROJ-4> 모니터링 알림 — 담당 사람C → 사람B");
        assertThat(r).contains(":new: <https://example.atlassian.net/browse/PROJ-5|PROJ-5> 배포 스크립트 — 새로 추가");
        assertThat(r).contains(":pencil2: <https://example.atlassian.net/browse/PROJ-6|PROJ-6> 로그 보존 기간 (SP 3) — SP 2 → 3");

        // 사람A 블록에 1·2·5 가 완료 → 시작 → 추가 순서로, 사람B 블록에 3·4·6
        int a = r.indexOf("*사람A*");
        int b = r.indexOf("*사람B*");
        assertThat(a).isLessThan(b);
        assertThat(r.indexOf("PROJ-1|")).isBetween(a, b);
        assertThat(r.indexOf("PROJ-1|")).isLessThan(r.indexOf("PROJ-2|"));
        assertThat(r.indexOf("PROJ-2|")).isLessThan(r.indexOf("PROJ-5|"));
        assertThat(r.indexOf("PROJ-3|")).isGreaterThan(b);

        // DB 에 미완료 이슈가 있지만 기간 중 변경이 없는 사람
        assertThat(r).contains("변경 없음: 사람D, 사람E");
        assertThat(r).contains("(기간 중 +2 SP 완료)");
        assertThat(r).contains("`@지라 scrum 전체`");
        verify(jira).getSprintIssueChanges(eq(SPRINT),
                eq(ZonedDateTime.of(2026, 12, 7, 11, 0, 0, 0, KST).toInstant()));
    }

    @Test
    void report_ignoresChangesOutsideWindow_andRoundTrips() throws Exception {
        changes(
                // 기간 전(월 10:59)·기간 후(화 10:15 정각) 변경
                issue("PROJ-1", "이전 변경", "In Progress", StatusCategory.IN_PROGRESS, "사람A", 0,
                        st("To Do", "In Progress", "2026-12-07T10:59:00.000+0900")),
                issue("PROJ-2", "이후 변경", "Done", StatusCategory.DONE, "사람A", 0,
                        st("In Progress", "Done", "2026-12-08T10:15:00.000+0900")),
                // 기간 안에서 갔다가 돌아옴
                issue("PROJ-3", "왕복", "To Do", StatusCategory.TODO, "사람A", 0,
                        st("To Do", "In Progress", "2026-12-07T13:00:00.000+0900"),
                        st("In Progress", "To Do", "2026-12-07T14:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains("이 기간에 바뀐 이슈가 없어요.");
        assertThat(r).doesNotContain("PROJ-1|").doesNotContain("PROJ-2|").doesNotContain("PROJ-3|");
        assertThat(r).doesNotContain("기간 중 +");
    }

    @Test
    void report_collapsesSeveralMovesToFirstAndLast() throws Exception {
        changes(issue("PROJ-1", "여러 번 이동", "Done", StatusCategory.DONE, "사람A", 0,
                st("In Progress", "In Review", "2026-12-07T15:00:00.000+0900"),
                st("To Do", "In Progress", "2026-12-07T12:00:00.000+0900"),   // 순서 섞여 와도 시각순으로
                st("In Review", "Done", "2026-12-08T09:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains(":white_check_mark: <https://example.atlassian.net/browse/PROJ-1|PROJ-1> 여러 번 이동 — 해야 할 일 → 완료");
    }

    @Test
    void report_groupsByAssigneeAtWindowEnd_whenReassignedLater() throws Exception {
        // 기간 중 완료됐고, 기간이 끝난 뒤(10:30) 사람A → 사람B 로 넘어감 → 기간 끝 담당자 사람A 아래
        changes(issue("PROJ-1", "넘긴 일", "Done", StatusCategory.DONE, "사람B", 0,
                st("In Progress", "Done", "2026-12-07T15:00:00.000+0900"),
                new IssueChange(IssueChange.ASSIGNEE, "사람A", "사람B", "acc-a", "acc-b", "2026-12-08T10:30:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains("*사람A*").doesNotContain("*사람B*");
    }

    @Test
    void report_newIssueCreatedInWindow_andUnassignedLast() throws Exception {
        changes(
                issueCreated("PROJ-7", "새 버그", "In Progress", StatusCategory.IN_PROGRESS, null,
                        "2026-12-07T13:00:00.000+0900",
                        st("To Do", "In Progress", "2026-12-07T13:05:00.000+0900")),
                issue("PROJ-8", "사람 일", "Done", StatusCategory.DONE, "사람Z", 0,
                        st("In Progress", "Done", "2026-12-07T15:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains(":hammer: <https://example.atlassian.net/browse/PROJ-7|PROJ-7> 새 버그 — 새로 추가 · 해야 할 일 → 진행 중");
        assertThat(r.indexOf("*미배정*")).isGreaterThan(r.indexOf("*사람Z*"));
    }

    @Test
    void report_subtaskDoneSpNotCountedInPeriodTotal() throws Exception {
        SprintIssue sub = new SprintIssue("PROJ-9", "하위", "Done", StatusCategory.DONE, "사람A", null,
                "하위 작업", true, 3, "PROJ-1", "2026-11-01T10:00:00.000+0900", "", null);
        changes(new SprintIssueChanges(sub, List.of(st("In Progress", "Done", "2026-12-07T15:00:00.000+0900"))));

        String r = service.generateReport().get();

        assertThat(r).contains("PROJ-9|").doesNotContain("기간 중 +");
    }

    @Test
    void jiraFailure_fallsBackToFullReportWithNotice() throws Exception {
        when(jira.getSprintIssueChanges(anyInt(), any())).thenThrow(new IllegalStateException("HTTP 500"));

        String r = service.generateReport().get();

        assertThat(r).startsWith(":warning: Jira 변경 기록을 가져오지 못해 전체 리포트로 대신 보여드려요.");
        assertThat(r).contains("스프린트 리포트").contains("*사람D*");   // 전체 리포트 본문
    }

    @Test
    void fullReport_keepsListingEveryOpenIssue() throws Exception {
        String r = service.generateFullReport().get();

        assertThat(r).contains("*사람D*").contains("PROJ-90|").contains("PROJ-91|");
        verify(jira, org.mockito.Mockito.never()).getSprintIssueChanges(anyInt(), any());
    }

    @Test
    void statusListUnavailable_stillReportsWithChangelogNames() throws Exception {
        // 상태 목록을 못 가져와도 변경 리포트는 낸다 — 이름은 변경 기록 것, 아이콘은 일반 이동
        when(jira.getStatuses()).thenThrow(new IllegalStateException("HTTP 503"));
        changes(issue("PROJ-1", "로그인 오류 수정", "완료", StatusCategory.DONE, "사람A", 2,
                st("In Review", "Done", "2026-12-07T15:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains(":arrows_counterclockwise: <https://example.atlassian.net/browse/PROJ-1|PROJ-1> 로그인 오류 수정 (SP 2) — In Review → Done");
        assertThat(r).doesNotContain("전체 리포트로 대신");
    }

    @Test
    void backlogToDone_isDone_andBacklogToInProgress_isStarted() throws Exception {
        // 같은 "해야 할 일" 분류(new)의 다른 상태(Backlog)에서 출발해도 분류 키로 판단한다
        changes(
                issue("PROJ-1", "바로 끝낸 일", "완료", StatusCategory.DONE, "사람A", 1,
                        st("Backlog", "Done", "2026-12-07T15:00:00.000+0900")),
                issue("PROJ-2", "시작한 일", "진행 중", StatusCategory.IN_PROGRESS, "사람A", 0,
                        st("Backlog", "In Progress", "2026-12-07T15:00:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains(":white_check_mark: <https://example.atlassian.net/browse/PROJ-1|PROJ-1> 바로 끝낸 일 (SP 1) — Backlog → 완료");
        assertThat(r).contains(":hammer: <https://example.atlassian.net/browse/PROJ-2|PROJ-2> 시작한 일 — Backlog → 진행 중");
    }

    @Test
    void newIssueOnlyPlanned_showsNewIcon_butExistingIssueShowsMove() throws Exception {
        changes(
                issueCreated("PROJ-1", "새로 계획한 일", "해야 할 일", StatusCategory.TODO, "사람A",
                        "2026-12-07T13:00:00.000+0900",
                        st("Backlog", "To Do", "2026-12-07T13:01:00.000+0900")),
                issue("PROJ-2", "기존 일 계획", "해야 할 일", StatusCategory.TODO, "사람A", 0,
                        st("Backlog", "To Do", "2026-12-07T13:01:00.000+0900")));

        String r = service.generateReport().get();

        assertThat(r).contains(":new: <https://example.atlassian.net/browse/PROJ-1|PROJ-1> 새로 계획한 일 — 새로 추가 · Backlog → 해야 할 일");
        assertThat(r).contains(":arrows_counterclockwise: <https://example.atlassian.net/browse/PROJ-2|PROJ-2> 기존 일 계획 — Backlog → 해야 할 일");
    }

    // ===== 픽스처 =====

    private void db(String key, String status, String category, String assignee, double sp) {
        IssueEntity e = new IssueEntity(key, key + " 제목", "작업", status, category, assignee, sp,
                null, null, Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));
        e.setSprint(SPRINT, "Sprint 5");
        dbIssues.add(e);
    }

    private void changes(SprintIssueChanges... items) {
        when(jira.getSprintIssueChanges(anyInt(), any())).thenReturn(List.of(items));
    }

    // 변경 기록의 상태 이름(영어) → 상태 id. 상태 목록(setUp)의 한국어 이름과 id 로만 이어진다.
    private static final java.util.Map<String, String> STATUS_ID = java.util.Map.of(
            "To Do", "1", "In Progress", "2", "In Review", "3", "Done", "4", "Backlog", "5");

    private static IssueChange st(String from, String to, String at) {
        return new IssueChange(IssueChange.STATUS, from, to, STATUS_ID.get(from), STATUS_ID.get(to), at);
    }

    private static SprintIssueChanges issue(String key, String summary, String status, String category,
                                            String assignee, double sp, IssueChange... changes) {
        return issueCreated(key, summary, status, category, assignee, "2026-11-01T10:00:00.000+0900", sp, changes);
    }

    private static SprintIssueChanges issueCreated(String key, String summary, String status, String category,
                                                   String assignee, String created, IssueChange... changes) {
        return issueCreated(key, summary, status, category, assignee, created, 0, changes);
    }

    private static SprintIssueChanges issueCreated(String key, String summary, String status, String category,
                                                   String assignee, String created, double sp,
                                                   IssueChange... changes) {
        SprintIssue i = new SprintIssue(key, summary, status, category, assignee, null, "작업", false, sp,
                null, created, "", null);
        return new SprintIssueChanges(i, List.of(changes));
    }
}
