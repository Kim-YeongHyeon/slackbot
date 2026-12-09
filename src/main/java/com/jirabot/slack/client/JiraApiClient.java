package com.jirabot.slack.client;

import com.jirabot.slack.client.dto.IssueClassification;
import com.jirabot.slack.client.dto.JiraCreateResponse;
import com.jirabot.slack.client.dto.SprintInfo;
import com.jirabot.slack.client.dto.SprintIssue;
import java.util.List;
import java.util.Optional;

public interface JiraApiClient {

    JiraCreateResponse createIssue(IssueClassification classification, String reporterName,
                                   String jiraAccountId);

    /**
     * 상위 에픽(parentKey)에 연결해 이슈를 생성한다. parentKey 가 null/blank 면 일반 생성과 동일.
     * (이 사이트는 company-managed classic 이지만 task→epic 연결에 fields.parent.key 를 쓴다 — 실측 확인.)
     */
    JiraCreateResponse createIssue(IssueClassification classification, String reporterName,
                                   String jiraAccountId, String parentKey);

    /**
     * 에픽 이름으로 에픽 이슈 키를 찾는다(정확 일치 우선, 없으면 부분 일치). 못 찾으면 empty.
     * (L7: JQL issuetype=Epic 은 영문 정식명이라 매칭됨. 이름 비교는 응답 summary 로.)
     */
    java.util.Optional<String> findEpicKeyByName(String epicName);

    /**
     * 이슈 이름(요약)으로 이슈 키를 찾는다(정확 일치 우선, 없으면 부분 일치). 에픽은 제외한다.
     * 하위작업 부모를 이름으로 지정할 때 사용. 못 찾으면 empty.
     */
    java.util.Optional<String> findIssueKeyByName(String name);

    /**
     * 사이트에 정의된 이슈 링크 타입 목록(Blocks/Relates/Duplicate…)을 조회한다. 캐시됨.
     */
    List<com.jirabot.slack.client.dto.IssueLinkType> getIssueLinkTypes();

    /**
     * 두 이슈를 링크한다. 방향: {@code inwardIssue <inward> outwardIssue}
     * (예: Blocks 는 outwardIssue 가 inwardIssue 를 막음).
     *
     * @param linkTypeName Jira 에 정의된 정확한 타입 name (예: "Blocks")
     * @return 성공 여부 (201)
     */
    boolean linkIssues(String inwardKey, String outwardKey, String linkTypeName);

    /**
     * 사이트에 정의된 우선순위 목록(Highest/High/…)을 조회한다. 캐시됨.
     */
    List<com.jirabot.slack.client.dto.PriorityInfo> getPriorities();

    /**
     * 이슈의 필드를 갱신한다(PUT /rest/api/3/issue/{key}). fields 맵은 Jira 필드 스키마 그대로.
     * (예: summary=String, duedate="YYYY-MM-DD", priority=Map.of("name","High"), 스토리포인트=double)
     *
     * @return 성공 여부 (204)
     */
    boolean updateIssueFields(String issueKey, java.util.Map<String, Object> fields);

    /**
     * 이슈의 링크 목록을 조회한다(조회자 기준). GET /rest/api/3/issue/{key}?fields=issuelinks.
     */
    List<com.jirabot.slack.client.dto.IssueLinkInfo> getIssueLinks(String issueKey);

    /**
     * 링크를 삭제한다. DELETE /rest/api/3/issueLink/{id}.
     *
     * @return 성공 여부 (204)
     */
    boolean deleteIssueLink(String linkId);

    /**
     * Jira displayName으로 유저를 검색하여 accountId를 반환한다.
     */
    String findAccountId(String displayName);

    Optional<SprintInfo> getActiveSprint();

    List<SprintIssue> getSprintIssues(int sprintId);

    /**
     * since 이후 수정된 스프린트 이슈와 그 변경 기록(상태·담당자·SP·스프린트)을 가져온다 (v0.0.109).
     * 기록은 since 보다 앞선 것도 섞여 있으니 호출측이 시각으로 거른다.
     * 실패하면 예외를 던진다 — 빈 목록은 "변경 없음"과 구분되지 않기 때문이다.
     */
    List<com.jirabot.slack.client.dto.SprintIssueChanges> getSprintIssueChanges(int sprintId, java.time.Instant since);

    /** 사이트의 상태 목록(id → 이름·분류). 캐시됨. 실패하면 예외 (v0.0.109). */
    List<com.jirabot.slack.client.dto.StatusInfo> getStatuses();

    /**
     * Kanban backlog 이슈를 조회한다 (스프린트에 포함되지 않은 이슈).
     * 검색 범위 확장용.
     */
    List<SprintIssue> getBacklogIssues();

    /**
     * Jira 이슈의 상태를 전환한다.
     *
     * @param issueKey 이슈 키 (예: SLAC-7)
     * @param targetStatusName 목표 상태명 (예: "완료")
     * @return 성공 여부
     */
    boolean transitionIssue(String issueKey, String targetStatusName);

    /**
     * Jira 에 해당 이슈가 존재하는지. 404 면 false(삭제됨), 200 이면 true.
     * 불확실(네트워크/5xx)하면 보존을 위해 true 를 반환한다(삭제 prune 의 오삭제 방지).
     */
    boolean issueExists(String issueKey);

    /**
     * 단건 이슈를 라이브 조회한다 (이슈 키 조회 카드의 로컬 DB 미보유 폴백).
     * 404(삭제/권한 없음) 또는 실패 시 empty.
     */
    Optional<SprintIssue> getIssue(String issueKey);

    /**
     * 이슈의 담당자를 변경한다.
     *
     * @param accountId 새 담당자 Jira accountId (null 이면 담당자 해제)
     * @return 성공 여부 (204)
     */
    boolean assignIssue(String issueKey, String accountId);

    /**
     * Create a sub-task under a parent issue.
     *
     * @param jiraAccountId 보고자/담당자 Jira accountId (null이면 API 토큰 소유자가 기본값)
     */
    String createSubTask(String parentKey, String summary, int storyPoint, String jiraAccountId);

    /**
     * 이슈를 활성 스프린트로 이동한다.
     *
     * @return 성공 여부
     */
    boolean moveToActiveSprint(String issueKey);

    /**
     * Add a comment to an existing issue.
     */
    void addComment(String issueKey, String commentText);

    /**
     * Append text to an existing issue's description.
     */
    void appendDescription(String issueKey, String additionalText);

    /**
     * JQL 로 이슈를 조회한다(페이지네이션 포함). 버그 백필 등 범용 검색용.
     */
    List<SprintIssue> searchByJql(String jql);

    /**
     * 이슈의 댓글 본문 목록을 조회한다(오래된 순). 버그 해결 요약 입력용.
     */
    List<String> getComments(String issueKey);
}
