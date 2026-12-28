package com.jirabot.slack.nightly;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

// STUDY: envector nightly 추이 리포트 설정 (v0.0.110). record + compact constructor 로 기본값을 채운다
//        (CiAlertProperties 와 같은 패턴). 중첩 record(Thresholds)도 생성자 바인딩으로 그대로 채워진다.
@ConfigurationProperties(prefix = "nightly-report")
public record NightlyReportProperties(
        Boolean enabled,
        // 읽고 올릴 채널. 기본은 ci-alert.channel (#sol-dev-alarm)
        String channel,
        // nightly 글을 올리는 알림 앱의 bot_id. 기본은 ci-alert.alert-bot-ids
        List<String> alertBotIds,
        String model,
        // claude --effort (low | medium | high | xhigh | max). 비면 플래그를 주지 않는다.
        String effort,
        // 지난 며칠치 nightly 와 비교할지
        Integer lookbackDays,
        // resource report 전 몇 시간 안의 벤치마크 글을 같은 nightly 로 볼지
        Integer benchWindowHours,
        Integer timeoutSeconds,
        String promptFile,
        Thresholds thresholds,
        Causes causes
) {
    public static final String DEFAULT_PROMPT_FILE = "prompts/nightly-trend-report.md";

    // "크게" 바뀌었다고 볼 기준. 퍼센트는 기준값(이전 nightly 중앙값) 대비 변화율의 절댓값.
    // CPU·메모리는 작은 값의 잡음(0.00 → 0.01 core = +∞%)을 거르려고 절대 차이 하한을 함께 본다.
    public record Thresholds(Double speedPct, Double cpuPct, Double cpuMinCores, Double memPct, Double memMinMib,
                             Double recallAbs) {
        public Thresholds {
            speedPct = speedPct == null ? 10.0 : speedPct;
            cpuPct = cpuPct == null ? 20.0 : cpuPct;
            cpuMinCores = cpuMinCores == null ? 0.1 : cpuMinCores;
            memPct = memPct == null ? 15.0 : memPct;
            memMinMib = memMinMib == null ? 50.0 : memMinMib;
            recallAbs = recallAbs == null ? 0.01 : recallAbs;
        }

        public static Thresholds defaults() {
            return new Thresholds(null, null, null, null, null, null);
        }
    }

    // 관련 있어 보이는 PR 댓글 (v0.0.113). repo 는 nightly 가 도는 레포(조직은 ci-alert.org).
    // maxPulls 는 한 번에 읽는 PR 수, maxChars 는 모델에 넘기는 PR 설명·diff 의 전체 길이 상한이다.
    public record Causes(Boolean enabled, String repo, Integer maxPulls, Integer maxChars, String promptFile) {
        public static final String DEFAULT_PROMPT_FILE = "prompts/nightly-cause.md";

        public Causes {
            enabled = enabled == null || enabled;
            repo = repo == null || repo.isBlank() ? "envector" : repo.strip();
            maxPulls = maxPulls == null || maxPulls <= 0 ? 60 : maxPulls;
            maxChars = maxChars == null || maxChars <= 0 ? 120_000 : maxChars;
            promptFile = promptFile == null || promptFile.isBlank() ? DEFAULT_PROMPT_FILE : promptFile;
        }

        public static Causes defaults() {
            return new Causes(null, null, null, null, null);
        }
    }

    public NightlyReportProperties {
        if (enabled == null) {
            enabled = true;
        }
        channel = channel == null ? "" : channel.strip();
        alertBotIds = alertBotIds == null ? List.of() : List.copyOf(alertBotIds);
        if (model == null || model.isBlank()) {
            model = "claude-opus-5-6";
        }
        effort = effort == null ? "" : effort.strip();
        if (lookbackDays == null || lookbackDays <= 0) {
            lookbackDays = 7;
        }
        if (benchWindowHours == null || benchWindowHours <= 0) {
            benchWindowHours = 3;
        }
        if (timeoutSeconds == null || timeoutSeconds <= 0) {
            timeoutSeconds = 180;
        }
        if (promptFile == null || promptFile.isBlank()) {
            promptFile = DEFAULT_PROMPT_FILE;
        }
        if (thresholds == null) {
            thresholds = Thresholds.defaults();
        }
        if (causes == null) {
            causes = Causes.defaults();
        }
    }

    // 채널·발신 앱이 있어야 동작한다. 하나라도 비면 서버는 정상 기동하고 이 기능만 꺼진다.
    public boolean effectivelyEnabled() {
        return enabled && !channel.isBlank() && !alertBotIds.isEmpty();
    }
}
