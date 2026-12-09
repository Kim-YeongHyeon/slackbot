package com.jirabot.slack.service;

import java.util.concurrent.CompletableFuture;

public interface ScrumReportService {

    /** 직전 평일 window-start(11:00)부터 오늘 window-end(10:15)까지 바뀐 이슈만 보여 주는 리포트 (v0.0.109). */
    CompletableFuture<String> generateReport();

    /** 사람별 진행 중·해야 할 일 전체 목록 (v0.0.108 까지의 scrum 리포트, `@지라 scrum 전체`). */
    CompletableFuture<String> generateFullReport();

    CompletableFuture<String> generateMyReport(String slackUserId);

    /**
     * 내 작업 리포트. excludeDone=true 면 완료 이슈를 제외한다
     * ("완료 안된 task 알려줘" 같은 미완료-한정 질의용).
     */
    CompletableFuture<String> generateMyReport(String slackUserId, boolean excludeDone);

    CompletableFuture<String> generateMemberReport(String memberName);

    CompletableFuture<String> generateStatisticsReport();
}
