package com.jirabot.slack.nightly;

import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.client.dto.SlackRawMessage;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// STUDY: 기록을 DB 에 쌓지 않고 매번 Slack 채널에서 지난 N일치 nightly 를 다시 읽는다 (v0.0.110).
//        원본이 채널에 남아 있으니 새 테이블·보관 기간 정리가 필요 없고, 배포 첫날부터 지난 기록이 채워진다.
//        한 nightly = resource report 글 하나 + 그 앞 benchWindow 안의 벤치마크 글 + 같은 run 의 export/import 글.
@Component
public class NightlyCollector {

    private static final Logger log = LoggerFactory.getLogger(NightlyCollector.class);

    private final SlackNotifier slack;

    public NightlyCollector(SlackNotifier slack) {
        this.slack = slack;
    }

    /**
     * oldest 이후의 nightly 를 오래된 순으로 돌려준다. 읽을 수 있는 수치가 하나도 없는 밤은 뺀다.
     *
     * @throws IllegalStateException Slack 읽기가 실패하면 (일부만 읽은 결과로 잘못 비교하지 않게 전체를 멈춘다)
     */
    public List<NightlyRun> collect(String channel, List<String> botIds, Instant oldest, Duration benchWindow) {
        List<SlackRawMessage> alarms = slack.getChannelHistory(channel, oldest).stream()
                .filter(m -> m.botId() != null && botIds.contains(m.botId()))
                .filter(m -> m.subtype() == null || "bot_message".equals(m.subtype()))
                .filter(m -> m.threadTs() == null || m.threadTs().equals(m.ts()))
                .sorted(Comparator.comparing(m -> new BigDecimal(m.ts())))
                .toList();
        List<SlackRawMessage> reports = alarms.stream().filter(m -> NightlyParser.isResourceReport(m.text())).toList();

        List<NightlyRun> runs = new ArrayList<>();
        Instant previousReport = Instant.EPOCH;
        for (SlackRawMessage report : reports) {
            Instant at = toInstant(report.ts());
            Instant from = later(at.minus(benchWindow), previousReport);
            NightlyRun run = build(channel, report, at, from, alarms);
            if (run.hasData()) {
                runs.add(run);
            } else {
                log.info("nightly report ts={} has no readable numbers — skipped", report.ts());
            }
            previousReport = at;
        }
        return runs;
    }

    private NightlyRun build(String channel, SlackRawMessage report, Instant at, Instant windowStart,
                             List<SlackRawMessage> alarms) {
        NightlyParser.Header header = NightlyParser.header(report.text());
        Optional<SlackRawMessage> exportImportPost = exportImportFor(header.runId(), alarms, windowStart, at);

        // STUDY: 한 nightly 는 벤치마크 → export/import → resource report 순서로 올라온다. 창 안에 앞선 run 이
        //        또 있으면(같은 날 수동 재실행 등, 실측 12/17) 그 run 의 벤치마크가 섞이므로, 이 run 의 export/import
        //        직전에 끝난 다른 run(export/import 또는 resource report 글) 뒤부터만 벤치마크로 본다.
        Instant sequenceEnd = exportImportPost.map(m -> toInstant(m.ts())).orElse(at);
        Instant from = windowStart;
        for (SlackRawMessage m : inWindow(alarms, windowStart, at)) {
            Instant t = toInstant(m.ts());
            boolean runBoundary = NightlyParser.isExportImport(m.text()) || NightlyParser.isResourceReport(m.text());
            if (runBoundary && t.isBefore(sequenceEnd)) {
                from = later(from, t);
            }
        }

        Map<String, List<ResourceRow>> resources = new LinkedHashMap<>();
        for (SlackRawMessage reply : slack.getThreadReplies(channel, report.ts())) {
            NightlyParser.resourceReply(reply).ifPresent(e -> resources.put(e.getKey(), e.getValue()));
        }

        List<String> headlines = new ArrayList<>();
        List<BenchRow> bench = new ArrayList<>();
        for (SlackRawMessage post : inWindow(alarms, from, at)) {
            if (!NightlyParser.isBenchmarkPost(post.text())) {
                continue;
            }
            headlines.add(NightlyParser.headline(post.text()));
            if (post.replyCount() > 0) {
                for (SlackRawMessage reply : slack.getThreadReplies(channel, post.ts())) {
                    bench.addAll(NightlyParser.benchmarkReply(reply));
                }
            }
        }

        ExportImport exportImport = exportImportPost.map(m -> NightlyParser.exportImport(m.text())).orElse(null);
        return new NightlyRun(report.ts(), at, header.runUrl(), header.commit(), header.versions(), header.status(),
                headlines, bench, exportImport, resources);
    }

    // 같은 run id 의 export/import 글. 없으면 창 안의 마지막 export/import 글.
    private Optional<SlackRawMessage> exportImportFor(String runId, List<SlackRawMessage> alarms, Instant from,
                                                      Instant at) {
        List<SlackRawMessage> candidates = alarms.stream()
                .filter(m -> NightlyParser.isExportImport(m.text())).toList();
        if (!runId.isEmpty()) {
            Optional<SlackRawMessage> same = candidates.stream()
                    .filter(m -> runId.equals(NightlyParser.header(m.text()).runId())).findFirst();
            if (same.isPresent()) {
                return same;
            }
        }
        List<SlackRawMessage> near = inWindow(candidates, from, at);
        return near.isEmpty() ? Optional.empty() : Optional.of(near.get(near.size() - 1));
    }

    // (from, to] 안의 글. alarms 는 이미 오래된 순이다.
    private static List<SlackRawMessage> inWindow(List<SlackRawMessage> alarms, Instant from, Instant to) {
        return alarms.stream().filter(m -> {
            Instant t = toInstant(m.ts());
            return t.isAfter(from) && !t.isAfter(to);
        }).toList();
    }

    // Slack ts "1797917246.392719" → 초 + 마이크로초
    static Instant toInstant(String ts) {
        BigDecimal d = new BigDecimal(ts);
        long seconds = d.longValue();
        long micros = d.subtract(BigDecimal.valueOf(seconds)).movePointRight(6).longValue();
        return Instant.ofEpochSecond(seconds, micros * 1_000);
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
