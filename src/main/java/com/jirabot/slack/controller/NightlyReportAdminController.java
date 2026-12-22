package com.jirabot.slack.controller;

import com.jirabot.slack.nightly.NightlyReportService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// STUDY: envector nightly 추이 리포트 수동 실행 (v0.0.110, 관리자 전용 — SecurityConfig 의 /api/admin/** 규칙).
//        {"dryRunUser": "<Slack user id>"} — 팀 채널 대신 그 사람 DM 으로만 보낸다 (검증용).
//        dryRunUser 없이 부르면 09:00 과 똑같이 채널에 올린다 (아침 실행이 실패했을 때 다시 돌리기).
@RestController
@RequestMapping("/api/admin/nightly-report")
public class NightlyReportAdminController {

    private final NightlyReportService service;

    public NightlyReportAdminController(NightlyReportService service) {
        this.service = service;
    }

    @PostMapping("/run")
    public ResponseEntity<Object> run(@RequestBody(required = false) Map<String, Object> body) {
        String dryRunUser = body != null && body.get("dryRunUser") instanceof String s && !s.isBlank()
                ? s.strip() : null;
        if (dryRunUser != null && !dryRunUser.matches("[UW][A-Z0-9]+")) {
            return ResponseEntity.badRequest().body(Map.of("error", "dryRunUser 는 Slack 사용자 ID(U…)여야 해요"));
        }
        try {
            service.submit(dryRunUser);
            return ResponseEntity.accepted().body(Map.of("queued", true,
                    "target", dryRunUser == null ? "channel" : "dm"));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }
}
