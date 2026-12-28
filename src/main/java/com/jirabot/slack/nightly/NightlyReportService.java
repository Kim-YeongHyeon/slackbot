package com.jirabot.slack.nightly;

import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.client.SlackNotifier.PostedMessage;
import com.jirabot.slack.config.AsyncConfig;
import com.jirabot.slack.nightly.NightlyTrend.Change;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
    // 이보다 오래된 nightly 는 "지난밤 것"이 아니다 (09:00 실행 기준 전날 09:00 이후)
    static final Duration FRESH = Duration.ofHours(24);
    static final int MAX_CHANGE_LINES = 15;
    static final String NO_SUMMARY = "_(AI 요약을 만들지 못했어요)_";

    private final NightlyReportProperties props;
    private final NightlyCollector collector;
    private final NightlyTrendAnalyzer analyzer;
    private final NightlyCauseFinder causeFinder;
    private final SlackNotifier slack;
    private final Executor executor;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Autowired
    public NightlyReportService(NightlyReportProperties props, NightlyCollector collector,
                                NightlyTrendAnalyzer analyzer, NightlyCauseFinder causeFinder, SlackNotifier slack,
                                @Qualifier(AsyncConfig.CI_ALERT_EXECUTOR) Executor executor) {
        this(props, collector, analyzer, causeFinder, slack, executor, Clock.systemUTC());
    }

    NightlyReportService(NightlyReportProperties props, NightlyCollector collector, NightlyTrendAnalyzer analyzer,
                         NightlyCauseFinder causeFinder, SlackNotifier slack, Executor executor, Clock clock) {
        this.props = props;
        this.collector = collector;
        this.analyzer = analyzer;
        this.causeFinder = causeFinder;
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

    // text 는 알림 미리보기이자 Slack 이 블록을 거절했을 때 대신 올릴 글이다. blocks 가 null 이면 text 만 보낸다.
    // trend 는 댓글(원인 PR)에 쓸 비교 결과다. 비교하지 못한 날은 null.
    record Report(String text, String blocks, NightlyTrend.Result trend) {
        static Report textOnly(String text) {
            return new Report(text, null, null);
        }
    }

    // 만들고 보낸 리포트를 돌려준다 (테스트용). 어떤 실패든 한 줄 경고로 바꿔 보낸다 — 아침에 아무 글도 없으면
    // 리포트가 꺼진 건지 nightly 가 안 돈 건지 구분할 수 없다.
    Report runNow(String dryRunUser) {
        Report report;
        try {
            report = buildReport(Instant.now(clock));
        } catch (RuntimeException e) {
            log.error("nightly-report failed", e);
            report = Report.textOnly(":warning: nightly 추이 리포트를 만들지 못했어요: " + e.getMessage());
        }
        // STUDY: 본문을 먼저 올리고 댓글은 그 뒤에 만든다. PR 조회와 모델 호출이 느리거나 실패해도 09:00 글은 늦지 않는다.
        Optional<PostedMessage> posted = deliver(dryRunUser, report);
        if (report.trend() != null && posted.isPresent()) {
            replyWithCauses(posted.get(), report.trend());
        }
        return report;
    }

    Report buildReport(Instant now) {
        List<NightlyRun> runs = collector.collect(props.channel(), props.alertBotIds(),
                now.minus(Duration.ofDays(props.lookbackDays())), Duration.ofHours(props.benchWindowHours()));
        if (runs.isEmpty()) {
            return Report.textOnly(":warning: 지난 " + props.lookbackDays()
                    + "일 동안 읽을 수 있는 nightly 결과가 없어요.");
        }
        NightlyRun latest = runs.get(runs.size() - 1);
        if (latest.at().isBefore(now.minus(FRESH))) {
            return Report.textOnly(":warning: 지난밤 nightly 결과가 없어요 (마지막: "
                    + NightlyTrendAnalyzer.KST.format(latest.at()) + "). nightly 가 돌았는지 확인해 주세요.");
        }
        NightlyTrend.Result result = NightlyTrend.analyze(runs, props.thresholds());
        String header = header(now, result);
        String summary = analyzer.write(result).orElse(NO_SUMMARY);
        return new Report(header + "\n" + summary + "\n" + changeList(result),
                NightlyReportBlocks.build(header, summary, result), result);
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
        String linkLabel = latest.hasReport() ? "지난밤 resource report" : "지난밤 export/import 글";
        slack.getPermalink(props.channel(), latest.postTs())
                .ifPresent(url -> sb.append(" · <").append(url).append("|").append(linkLabel).append(">"));
        if (!latest.commit().isEmpty()) {
            sb.append("\ncommit `").append(latest.commit()).append("`");
            if (!latest.versions().isEmpty()) {
                sb.append(" · ").append(latest.versions());
            }
        }
        if (latest.resources().isEmpty()) {
            sb.append("\n:warning: 지난밤 자원 기록이 없어서 메모리·CPU 표는 빠졌어요.");
        }
        return sb.toString();
    }

    // 표 대신 쓰는 글: 기준을 넘은 변화만 나열한다.
    static String changeList(NightlyTrend.Result r) {
        List<Change> significant = r.significant();
        if (r.comparable().isEmpty()) {
            return "비교할 이전 nightly 가 아직 없어요.";
        }
        if (significant.isEmpty()) {
            return "기준을 넘은 변화가 없어요.";
        }
        StringBuilder sb = new StringBuilder();
        significant.stream().limit(MAX_CHANGE_LINES)
                .forEach(c -> sb.append("• ").append(NightlyTrendAnalyzer.changeLine(c)).append('\n'));
        if (significant.size() > MAX_CHANGE_LINES) {
            sb.append("… 외 ").append(significant.size() - MAX_CHANGE_LINES).append("건\n");
        }
        return sb.toString().stripTrailing();
    }

    private Optional<PostedMessage> deliver(String dryRunUser, Report report) {
        String target = dryRunUser != null && !dryRunUser.isBlank() ? dryRunUser : props.channel();
        Optional<PostedMessage> posted = report.blocks() == null ? Optional.empty()
                : slack.postNew(target, report.text(), report.blocks());
        return posted.isPresent() ? posted : slack.postNew(target, report.text(), null);
    }

    private void replyWithCauses(PostedMessage post, NightlyTrend.Result trend) {
        try {
            causeFinder.reply(trend).ifPresent(text -> slack.postThreadReplyTs(post.channel(), post.ts(), text));
        } catch (RuntimeException e) {
            log.error("nightly-report cause reply failed", e);
        }
    }
}
