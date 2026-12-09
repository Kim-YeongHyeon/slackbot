package com.jirabot.slack.client.dto;

/**
 * Jira 변경 기록(changelog)의 항목 하나 (v0.0.109, scrum 변경 리포트용).
 *
 * <p>STUDY: 변경 기록의 표시 값(fromString/toString)은 이슈 필드와 언어가 다를 수 있다 — 이 사이트는 이슈의
 * 상태 이름을 한국어(완료, 검토 중)로, 변경 기록의 상태 이름은 영어(Done, In Review)로 준다. 그래서 상태 비교와
 * 스프린트 소속 판단은 언어와 무관한 id(fromId/toId)로 한다.
 *
 * @param field   {@link #STATUS} · {@link #ASSIGNEE} · {@link #STORY_POINTS} · {@link #SPRINT} 중 하나
 * @param from    바뀌기 전 표시 값 (상태 이름, 담당자 이름, SP, 스프린트 이름)
 * @param to      바뀐 뒤 표시 값
 * @param fromId  바뀌기 전 id (상태 id, 계정 id, 스프린트 id 목록 "1106, 1174"). SP 는 비어 있다
 * @param toId    바뀐 뒤 id
 * @param created 변경 시각 (Jira 원문, 예: 2026-12-08T15:18:03.698+0900)
 */
public record IssueChange(String field, String from, String to, String fromId, String toId, String created) {

    public static final String STATUS = "status";
    public static final String ASSIGNEE = "assignee";
    public static final String STORY_POINTS = "storyPoints";
    public static final String SPRINT = "sprint";
}
