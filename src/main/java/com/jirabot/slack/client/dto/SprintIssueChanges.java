package com.jirabot.slack.client.dto;

import java.util.List;

/** 스프린트 이슈의 현재 값과, scrum 리포트가 보는 필드의 변경 기록 (v0.0.109). */
public record SprintIssueChanges(SprintIssue issue, List<IssueChange> changes) {}
