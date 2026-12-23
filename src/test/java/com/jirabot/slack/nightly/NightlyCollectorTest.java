package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.BOT;
import static com.jirabot.slack.nightly.NightlyFixtures.OM;
import static com.jirabot.slack.nightly.NightlyFixtures.post;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jirabot.slack.client.SlackNotifier;
import com.jirabot.slack.client.dto.SlackRawMessage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NightlyCollectorTest {

    private static final String CH = "CTEST";
    private static final Duration WINDOW = Duration.ofHours(3);

    // 하룻밤: 벤치마크 2개(03:40, 03:55) → export/import(04:40) → resource report(04:45)
    private static final long NIGHT1 = 1_800_000_000L;
    private static final long NIGHT2 = NIGHT1 + 86_400;

    private SlackNotifier slack;
    private NightlyCollector collector;

    @BeforeEach
    void setUp() {
        slack = mock(SlackNotifier.class);
        collector = new NightlyCollector(slack);
        when(slack.getThreadReplies(anyString(), anyString())).thenReturn(List.of());
    }

    private static String ts(long epoch) {
        return epoch + ".000100";
    }

    private void night(long base, String runId, String commit, double qps, String cpu) {
        when(slack.getThreadReplies(CH, ts(base))).thenReturn(List.of(NightlyFixtures.benchReply(ts(base + 1),
                "10000 vectors, 512D",
                "k3s-client | FLAT | N/A | N/A | 64.0 | " + qps + " | 0.0515 | 0.0488 | 0.9931")));
        when(slack.getThreadReplies(CH, ts(base + 3000))).thenReturn(List.of(
                NightlyFixtures.resourceReply(ts(base + 3001), "vdb-kms", new String[] {"kms/kms", "1,076", cpu, "3.1"}),
                NightlyFixtures.resourceReply(ts(base + 3002), "vdb-client",
                        new String[] {"envector-compute", "164", "2.31", "11.68"})));
    }

    private List<SlackRawMessage> nightPosts(long base, String runId, String commit) {
        return List.of(
                post(ts(base), NightlyFixtures.benchText("k3s-client"), 1),
                post(ts(base + 900), NightlyFixtures.benchText("k3s-kms"), 0),
                post(ts(base + 2700), NightlyFixtures.exportImportText(runId, commit, 26, 35, "idx10k"), 0),
                post(ts(base + 3000), NightlyFixtures.reportText(runId, commit), 2));
    }

    @Test
    void groupsEachNightAroundItsResourceReport() {
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        night(NIGHT2, "102", "bbb22222", 1200.0, "1.30");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT2, "102", "bbb22222"));
        history.addAll(nightPosts(NIGHT1, "101", "aaa11111"));  // Slack 은 최신순으로 준다
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        assertThat(runs).hasSize(2);
        NightlyRun first = runs.get(0);
        assertThat(first.commit()).isEqualTo("aaa11111");
        assertThat(first.runUrl()).endsWith("/runs/101");
        assertThat(first.status()).isEqualTo("vdb-k3s: success");
        assertThat(first.benchHeadlines()).containsExactly("Run Success - ci-runner@test-host, k3s-client",
                "Run Success - ci-runner@test-host, k3s-kms");
        assertThat(first.bench()).singleElement().satisfies(b -> assertThat(b.qps()).isEqualTo(1400.0));
        assertThat(first.exportImport().exportSec()).isEqualTo(26.0);
        assertThat(first.resources()).containsOnlyKeys("vdb-kms", "vdb-client");
        assertThat(runs.get(1).bench().get(0).qps()).isEqualTo(1200.0);
        assertThat(runs.get(1).resources().get("vdb-kms").get(0).cpuAvg()).isEqualTo(1.30);
        assertThat(first.at()).isBefore(runs.get(1).at());
        // 답글이 없는 벤치마크 글(k3s-kms)의 스레드는 읽지 않는다
        verify(slack, never()).getThreadReplies(CH, ts(NIGHT1 + 900));
    }

    @Test
    void ignoresHumansOtherBotsAndThreadReplies() {
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        // 다른 앱이 같은 제목으로 올린 글, 사람 글, 스레드 답글로 브로드캐스트된 글
        history.add(new SlackRawMessage(ts(NIGHT1 + 3100), NightlyFixtures.reportText("999", "fff99999"), "BOTHER",
                null, null, 0, OM.createArrayNode()));
        history.add(new SlackRawMessage(ts(NIGHT1 + 3200), NightlyFixtures.reportText("998", "eee88888"), null,
                null, null, 0, OM.createArrayNode()));
        history.add(new SlackRawMessage(ts(NIGHT1 + 3300), NightlyFixtures.reportText("997", "ddd77777"), BOT,
                "thread_broadcast", ts(NIGHT1), 0, OM.createArrayNode()));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        assertThat(runs).singleElement().satisfies(r -> assertThat(r.commit()).isEqualTo("aaa11111"));
    }

    @Test
    void benchmarksOutsideTheWindowOrBeforeThePreviousReportAreNotCounted() {
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        // 4시간 전 벤치마크 (창 밖)
        SlackRawMessage stale = post(ts(NIGHT1 + 3000 - 4 * 3600), NightlyFixtures.benchText("k3s-old"), 1);
        when(slack.getThreadReplies(CH, stale.ts())).thenReturn(List.of(NightlyFixtures.benchReply("9.1",
                "10000 vectors, 512D", "k3s-old | FLAT | N/A | N/A | 1 | 1 | 1 | 1 | 1")));
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        history.add(stale);
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        NightlyRun run = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW).get(0);

        assertThat(run.bench()).extracting(b -> b.label()).containsExactly("k3s-client");
        assertThat(run.benchHeadlines()).noneMatch(h -> h.contains("k3s-old"));
    }

    @Test
    void twoRunsInsideOneWindowStaySeparate() {
        // 같은 날 두 번 돌았다: 앞 run(벤치마크 + export/import, resource report 없음) → 뒷 run(4개 글 모두)
        long early = NIGHT1 - 4000;
        SlackRawMessage earlyBench = post(ts(early), NightlyFixtures.benchText("k3s-old"), 1);
        when(slack.getThreadReplies(CH, earlyBench.ts())).thenReturn(List.of(NightlyFixtures.benchReply("9.1",
                "1000000 vectors, 512D", "k3s-old | FLAT | N/A | N/A | 1 | 30 | 1 | 1 | 1")));
        SlackRawMessage earlyExport = post(ts(early + 1000),
                NightlyFixtures.exportImportText("100", "zzz00000", 1400, 1300, "idx1m"), 0);
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        history.add(earlyBench);
        history.add(earlyExport);
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).bench()).extracting(b -> b.label()).containsExactly("k3s-old");
        assertThat(runs.get(0).condition()).isEqualTo("1000000 vectors, 512D");
        assertThat(runs.get(0).exportImport().indexes()).isEqualTo("idx1m");
        assertThat(runs.get(1).bench()).extracting(b -> b.label()).containsExactly("k3s-client");
        assertThat(runs.get(1).condition()).isEqualTo("10000 vectors, 512D");
        assertThat(runs.get(1).exportImport().indexes()).isEqualTo("idx10k");
    }

    @Test
    void nightWithoutResourceReportStillCounts() {
        // 첫 밤은 resource report 글이 없다 — 벤치마크와 export/import 만으로 한 nightly 다
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        night(NIGHT2, "102", "bbb22222", 700.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111").subList(0, 3));
        history.addAll(nightPosts(NIGHT2, "102", "bbb22222"));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        assertThat(runs).extracting(NightlyRun::commit).containsExactly("aaa11111", "bbb22222");
        NightlyRun noReport = runs.get(0);
        assertThat(noReport.hasReport()).isFalse();
        assertThat(noReport.postTs()).isEqualTo(ts(NIGHT1 + 2700));
        assertThat(noReport.resources()).isEmpty();
        assertThat(noReport.bench()).singleElement().satisfies(b -> assertThat(b.qps()).isEqualTo(1400.0));
        assertThat(noReport.exportImport().exportSec()).isEqualTo(26.0);
        assertThat(runs.get(1).hasReport()).isTrue();
        assertThat(runs.get(1).postTs()).isEqualTo(ts(NIGHT2 + 3000));
    }

    @Test
    void exportImportWithoutRunIdIsPairedByTime() {
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        history.set(2, post(ts(NIGHT1 + 2700), NightlyFixtures.exportImportText("101", "aaa11111", 26, 35, "idx10k")
                .replaceFirst("run: <[^>]*>\n", ""), 0));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        // 짝을 지었으니 한 번만 센다
        assertThat(collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW)).singleElement()
                .satisfies(r -> assertThat(r.exportImport().exportSec()).isEqualTo(26.0));
    }

    @Test
    void exportImportOfAnotherRunIsNeverPairedWithAReport() {
        // 이 run 의 export/import 글은 없고, 창 안에는 run id 가 다른 글만 있다
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        history.set(2, post(ts(NIGHT1 - 600), NightlyFixtures.exportImportText("555", "ccc33333", 99, 99, "other"), 0));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        assertThat(runs).extracting(NightlyRun::commit).containsExactly("ccc33333", "aaa11111");
        assertThat(runs.get(1).exportImport()).isNull();
        assertThat(runs.get(1).bench()).hasSize(1);
    }

    @Test
    void reportWithoutAnyReadableNumbersIsDropped() {
        SlackRawMessage report = post(ts(NIGHT1), NightlyFixtures.reportText("101", "aaa11111"), 1);
        when(slack.getThreadReplies(CH, report.ts())).thenReturn(List.of(new SlackRawMessage(ts(NIGHT1 + 1),
                ":bar_chart: *Resource usage per pod (dataset: random)*\n```\nold layout\n```", BOT, null,
                report.ts(), 0, OM.createArrayNode())));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(List.of(report));

        assertThat(collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW)).isEmpty();
    }

    @Test
    void noReportsMeansNoRuns() {
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(List.of(
                post(ts(NIGHT1), ":rotating_light: *SBOM pipeline failed on main*", 2)));
        assertThat(collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW)).isEmpty();
    }

    @Test
    void exportImportIsMatchedByRunIdBeforeTime() {
        night(NIGHT1, "101", "aaa11111", 1400.0, "0.92");
        List<SlackRawMessage> history = new java.util.ArrayList<>(nightPosts(NIGHT1, "101", "aaa11111"));
        // 같은 창 안에 더 늦게 올라온 다른 run 의 export/import — run id 가 다르니 쓰지 않는다
        history.add(post(ts(NIGHT1 + 2900), NightlyFixtures.exportImportText("555", "ccc33333", 99, 99, "other"), 0));
        when(slack.getChannelHistory(eq(CH), any())).thenReturn(history);

        List<NightlyRun> runs = collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW);

        NightlyRun run = runs.stream().filter(NightlyRun::hasReport).findFirst().orElseThrow();
        assertThat(run.exportImport().exportSec()).isEqualTo(26.0);
        assertThat(run.bench()).hasSize(1);
        // 다른 run 의 글은 그 자체로 한 run 이고, 앞 run 의 벤치마크를 가져가지 않는다
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).commit()).isEqualTo("ccc33333");
        assertThat(runs.get(0).bench()).isEmpty();
    }

    @Test
    void slackFailurePropagates() {
        when(slack.getChannelHistory(eq(CH), any())).thenThrow(new IllegalStateException("Slack down"));
        assertThatThrownBy(() -> collector.collect(CH, List.of(BOT), Instant.EPOCH, WINDOW))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Slack down");
    }

    @Test
    void tsConvertsToInstantWithMicros() {
        assertThat(NightlyCollector.toInstant("1797917246.392719"))
                .isEqualTo(Instant.ofEpochSecond(1797917246L, 392_719_000L));
    }
}
