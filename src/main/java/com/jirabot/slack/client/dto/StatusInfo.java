package com.jirabot.slack.client.dto;

/**
 * Jira 상태 하나. GET /rest/api/3/status 응답 항목 (v0.0.109).
 *
 * @param id          상태 id (변경 기록의 from/to 와 같은 값)
 * @param name        API 계정 언어로 된 이름 (이 사이트는 한국어: 해야 할 일, 검토 중, 완료)
 * @param categoryKey 분류 키 — new(해야 할 일) · indeterminate(진행 중) · done(완료). 언어와 무관하다
 */
public record StatusInfo(String id, String name, String categoryKey) {}
