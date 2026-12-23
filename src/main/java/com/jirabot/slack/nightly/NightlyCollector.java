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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// STUDY: 기록을 DB 에 쌓지 않고 매번 Slack 채널에서 지난 N일치 nightly 를 다시 읽는다 (v0.0.110).
//        원본이 채널에 남아 있으니 새 테이블·보관 기간 정리가 필요 없고, 배포 첫날부터 지난 기록이 채워진다.
//        한 nightly = run 의 마지막 글 + 그 앞 benchWindow 안의 벤치마크 글 + 같은 run 의 export/import 글.
//        마지막 글은 보통 resource report 지만, 그 글이 없는 밤은 export/import 글이다 (v0.0.111). resource report 만
//        보던 v0.0.110 은 비교할 수 있는 다섯 밤을 통째로 빠뜨리고 "비교할 이전 nightly 없음"이라고 썼다.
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

        List<NightlyRun> runs = new ArrayList<>();
        for (Anchor anchor : anchors(alarms, benchWindow)) {
            NightlyRun run = build(channel, anchor, alarms);
            if (run.hasData()) {
                runs.add(run);
            } else {
                log.info("nightly post ts={} has no readable numbers — skipped", anchor.post().ts());
            }
        }
        return runs;
    }

    // 한 run 을 대표하는 글(그 run 의 마지막 글). exportImport 는 같은 run 의 export/import 글이고,
    // resource report 가 없는 밤에는 대표 글과 같은 글이다. 벤치마크는 windowStart 뒤에서 찾는다.
    private record Anchor(SlackRawMessage post, boolean isReport, Optional<SlackRawMessage> exportImport,
                          Instant windowStart) {
        Instant at() {
            return toInstant(post.ts());
        }
    }

    // STUDY: resource report 마다 짝이 되는 export/import 를 먼저 정하고, 짝이 없는 export/import 글은 그 자체를
    //        한 run 으로 센다. 어떤 글이 "있는" 밤만 세면 그 글이 빠진 밤이 비교에서 조용히 사라진다.
    private static List<Anchor> anchors(List<SlackRawMessage> alarms, Duration benchWindow) {
        List<Anchor> anchors = new ArrayList<>();
        Set<String> paired = new HashSet<>();
        Instant previousReport = Instant.EPOCH;
        for (SlackRawMessage report : alarms) {
            if (!NightlyParser.isResourceReport(report.text())) {
                continue;
            }
            Instant at = toInstant(report.ts());
            Instant from = later(at.minus(benchWindow), previousReport);
            Optional<SlackRawMessage> exportImport = exportImportFor(report, alarms, from, at);
            exportImport.ifPresent(m -> paired.add(m.ts()));
            anchors.add(new Anchor(report, true, exportImport, from));
            previousReport = at;
        }
        for (SlackRawMessage m : alarms) {
            if (NightlyParser.isExportImport(m.text()) && !paired.contains(m.ts())) {
                anchors.add(new Anchor(m, false, Optional.of(m), toInstant(m.ts()).minus(benchWindow)));
            }
        }
        anchors.sort(Comparator.comparing(Anchor::at));
        return anchors;
    }

    private NightlyRun build(String channel, Anchor anchor, List<SlackRawMessage> alarms) {
        SlackRawMessage post = anchor.post();
        Instant at = anchor.at();
        Instant windowStart = anchor.windowStart();
        NightlyParser.Header header = NightlyParser.header(post.text());
        Optional<SlackRawMessage> exportImportPost = anchor.exportImport();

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
        if (anchor.isReport()) {
            for (SlackRawMessage reply : slack.getThreadReplies(channel, post.ts())) {
                NightlyParser.resourceReply(reply).ifPresent(e -> resources.put(e.getKey(), e.getValue()));
            }
        }

        List<String> headlines = new ArrayList<>();
        List<BenchRow> bench = new ArrayList<>();
        for (SlackRawMessage m : inWindow(alarms, from, at)) {
            if (!NightlyParser.isBenchmarkPost(m.text())) {
                continue;
            }
            headlines.add(NightlyParser.headline(m.text()));
            if (m.replyCount() > 0) {
                for (SlackRawMessage reply : slack.getThreadReplies(channel, m.ts())) {
                    bench.addAll(NightlyParser.benchmarkReply(reply));
                }
            }
        }

        ExportImport exportImport = exportImportPost.map(m -> NightlyParser.exportImport(m.text())).orElse(null);
        return new NightlyRun(post.ts(), anchor.isReport(), at, header.runUrl(), header.commit(), header.versions(),
                header.status(), headlines, bench, exportImport, resources);
    }

    // 같은 run id 의 export/import 글. run id 를 읽을 수 없는 글뿐이면 창 안의 마지막 글로 본다.
    // run id 가 서로 다르면 다른 run 이므로 짝짓지 않는다.
    private static Optional<SlackRawMessage> exportImportFor(SlackRawMessage report, List<SlackRawMessage> alarms,
                                                             Instant from, Instant at) {
        String runId = NightlyParser.header(report.text()).runId();
        List<SlackRawMessage> candidates = alarms.stream()
                .filter(m -> NightlyParser.isExportImport(m.text())).toList();
        if (!runId.isEmpty()) {
            Optional<SlackRawMessage> same = candidates.stream()
                    .filter(m -> runId.equals(NightlyParser.header(m.text()).runId())).findFirst();
            if (same.isPresent()) {
                return same;
            }
        }
        List<SlackRawMessage> near = inWindow(candidates, from, at).stream()
                .filter(m -> runId.isEmpty() || NightlyParser.header(m.text()).runId().isEmpty()).toList();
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
