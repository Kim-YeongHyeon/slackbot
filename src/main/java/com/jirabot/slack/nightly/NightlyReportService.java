package com.jirabot.slack.nightly;

import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.config.AsyncConfig;
import com.jirabot.slack.nightly.NightlyTrend.Change;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

// STUDY: 매일 09:00 envector nightly 추이 리포트 (v0.0.110).
//        @Scheduled 진입점은 작업을 ciAlertExecutor 에 넘기고 바로 끝난다 — 모델 호출이 1~2분 걸려도
//        같은 09:00 에 도는 ReminderService 같은 다른 @Scheduled 작업(기본 스케줄러 스레드 1개)을 막지 않는다.
@Service
public class NightlyReportService {

    private static final Logger log = LoggerFactory.getLogger(NightlyReportService.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TITLE_DATE = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN);
    // 이보다 오래된 resource report 는 "지난밤 것"이 아니다 (09:00 실행 기준 전날 09:00 이후)
    static final Duration FRESH = Duration.ofHours(24);
    static final int MAX_FALLBACK_LINES = 15;

    private final NightlyReportProperties props;
    private final NightlyCollector collector;
    private final NightlyTrendAnalyzer analyzer;
    private final SlackNotifier slack;
    private final Executor executor;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Autowired
    public NightlyReportService(NightlyReportProperties props, NightlyCollector collector,
                                NightlyTrendAnalyzer analyzer, SlackNotifier slack,
                                @Qualifier(AsyncConfig.CI_ALERT_EXECUTOR) Executor executor) {
        this(props, collector, analyzer, slack, executor, Clock.systemUTC());
    }

    NightlyReportService(NightlyReportProperties props, NightlyCollector collector, NightlyTrendAnalyzer analyzer,
                         SlackNotifier slack, Executor executor, Clock clock) {
        this.props = props;
        this.collector = collector;
        this.analyzer = analyzer;
        this.slack = slack;
        this.executor = executor;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (props.effectivelyEnabled()) {
            log.info("nightly-report enabled channel={} model={} effort={} lookback={}d",
                    props.channel(), props.model(), props.effort(), props.lookbackDays());
        } else {
            log.info("nightly-report is OFF (enabled={}, channel/alert-bot-ids must be set)", props.enabled());
        }
    }

    @Scheduled(cron = "${nightly-report.cron:0 0 9 * * *}", zone = "${nightly-report.zone:Asia/Seoul}")
    public void scheduled() {
        if (!props.effectivelyEnabled()) {
            return;
        }
        try {
            submit(null);
        } catch (IllegalStateException e) {
            log.warn("nightly-report scheduled run skipped: {}", e.getMessage());
        }
    }

    /**
     * 리포트를 백그라운드에서 만든다. dryRunUser 가 있으면 채널 대신 그 사람 DM 으로만 보낸다.
     *
     * @throws IllegalStateException 기능이 꺼져 있거나 이미 만드는 중이면
     */
    public void submit(String dryRunUser) {
        if (!props.effectivelyEnabled()) {
            throw new IllegalStateException("nightly-report 가 꺼져 있어요 (enabled/channel/alert-bot-ids 확인)");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("nightly 리포트를 이미 만드는 중이에요");
        }
        try {
            executor.execute(() -> {
                try {
                    runNow(dryRunUser);
                } finally {
                    running.set(false);
                }
            });
        } catch (RuntimeException e) {
            running.set(false);
            throw new IllegalStateException("작업 큐가 가득 찼어요: " + e.getMessage(), e);
        }
    }

    // 만들고 보낸 본문을 돌려준다 (테스트용). 어떤 실패든 한 줄 경고로 바꿔 보낸다 — 아침에 아무 글도 없으면
    // 리포트가 꺼진 건지 nightly 가 안 돈 건지 구분할 수 없다.
    String runNow(String dryRunUser) {
        String text;
        try {
            text = buildReport(Instant.now(clock));
        } catch (RuntimeException e) {
            log.error("nightly-report failed", e);
            text = ":warning: nightly 추이 리포트를 만들지 못했어요: " + e.getMessage();
        }
        deliver(dryRunUser, text);
        return text;
    }

    String buildReport(Instant now) {
        List<NightlyRun> runs = collector.collect(props.channel(), props.alertBotIds(),
                now.minus(Duration.ofDays(props.lookbackDays())), Duration.ofHours(props.benchWindowHours()));
        if (runs.isEmpty()) {
            return ":warning: 지난 " + props.lookbackDays() + "일 동안 읽을 수 있는 nightly resource report 가 없어요.";
        }
        NightlyRun latest = runs.get(runs.size() - 1);
        if (latest.at().isBefore(now.minus(FRESH))) {
            return ":warning: 지난밤 nightly resource report 가 없어요 (마지막: "
                    + NightlyTrendAnalyzer.KST.format(latest.at()) + "). nightly 가 돌았는지 확인해 주세요.";
        }
        NightlyTrend.Result result = NightlyTrend.analyze(runs, props.thresholds());
        String body = analyzer.write(result).orElseGet(() -> fallback(result));
        return header(now, result) + "\n" + body;
    }

    private String header(Instant now, NightlyTrend.Result r) {
        NightlyRun latest = r.latest();
        StringBuilder sb = new StringBuilder();
        sb.append(":chart_with_upwards_trend: *envector nightly 추이 — ")
                .append(TITLE_DATE.format(now.atZone(KST))).append("*\n");
        if (r.comparable().isEmpty()) {
            sb.append("비교할 이전 nightly 없음");
            if (!r.otherConditions().isEmpty()) {
                sb.append(" (데이터셋 변경)");
            }
        } else {
            sb.append("비교: ").append(NightlyTrendAnalyzer.KST.format(r.comparable().get(0).at())).append(" ~ ")
                    .append(NightlyTrendAnalyzer.KST.format(latest.at())).append(" · nightly ")
                    .append(r.comparable().size() + 1).append("회");
        }
        sb.append(" · ").append(r.condition());
        slack.getPermalink(props.channel(), latest.reportTs())
                .ifPresent(url -> sb.append(" · <").append(url).append("|지난밤 resource report>"));
        if (!latest.commit().isEmpty()) {
            sb.append("\ncommit `").append(latest.commit()).append("`");
            if (!latest.versions().isEmpty()) {
                sb.append(" · ").append(latest.versions());
            }
        }
        return sb.toString();
    }

    // AI 요약이 실패하면 기준을 넘은 변화만 나열한다.
    static String fallback(NightlyTrend.Result r) {
        StringBuilder sb = new StringBuilder("_(AI 요약을 만들지 못해 기준을 넘은 변화만 보여드려요)_\n");
        List<Change> significant = r.significant();
        if (r.comparable().isEmpty()) {
            return sb.append("비교할 이전 nightly 가 아직 없어요.").toString();
        }
        if (significant.isEmpty()) {
            return sb.append("기준을 넘은 변화가 없어요.").toString();
        }
        significant.stream().limit(MAX_FALLBACK_LINES)
                .forEach(c -> sb.append("• ").append(NightlyTrendAnalyzer.changeLine(c)).append('\n'));
        if (significant.size() > MAX_FALLBACK_LINES) {
            sb.append("… 외 ").append(significant.size() - MAX_FALLBACK_LINES).append("건\n");
        }
        return sb.toString().stripTrailing();
    }

    private void deliver(String dryRunUser, String text) {
        if (dryRunUser != null && !dryRunUser.isBlank()) {
            slack.sendDirectMessage(dryRunUser, text);
        } else {
            slack.postMessage(props.channel(), text);
        }
    }
}
