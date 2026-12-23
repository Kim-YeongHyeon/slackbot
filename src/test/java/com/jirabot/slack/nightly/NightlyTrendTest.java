package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.bench;
import static com.jirabot.slack.nightly.NightlyFixtures.resources;
import static com.jirabot.slack.nightly.NightlyFixtures.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.jirabot.slack.nightly.NightlyReportProperties.Thresholds;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import com.jirabot.slack.nightly.NightlyTrend.Area;
import com.jirabot.slack.nightly.NightlyTrend.Change;
import com.jirabot.slack.nightly.NightlyTrend.Point;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NightlyTrendTest {

    private static final Thresholds T = Thresholds.defaults();
    private static final Instant D1 = Instant.parse("2026-12-18T19:00:00Z");

    private static Instant day(int n) {
        return D1.plus(n, ChronoUnit.DAYS);
    }

    private static Change find(NightlyTrend.Result r, String subject, String metric) {
        return r.changes().stream()
                .filter(c -> c.series().subject().equals(subject) && c.series().metric().equals(metric))
                .findFirst().orElseThrow(() -> new AssertionError("no series " + subject + " / " + metric));
    }

    @Test
    void qpsDropBeyondTenPercentIsSignificantAndWorse() {
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(bench(1000, 0.05)), null, Map.of()),
                run(day(1), "c1", List.of(bench(1020, 0.05)), null, Map.of()),
                run(day(2), "c2", List.of(bench(850, 0.05)), null, Map.of()));

        NightlyTrend.Result r = NightlyTrend.analyze(runs, T);
        Change qps = find(r, "벤치마크 k3s-client · FLAT · 10000 vectors, 512D", "QPS");

        assertThat(qps.baseline()).isEqualTo(1010.0);
        assertThat(qps.previous()).isEqualTo(1020.0);
        assertThat(qps.pctVsBaseline()).isCloseTo(-15.84, within(0.01));
        assertThat(qps.significant()).isTrue();
        assertThat(qps.better()).isFalse();
        assertThat(NightlyTrend.verdict(qps)).isEqualTo("-15.8% 나빠짐");
        // latency 는 그대로라 기준을 넘지 않는다
        assertThat(find(r, "벤치마크 k3s-client · FLAT · 10000 vectors, 512D", "latency p95").significant()).isFalse();
    }

    @Test
    void lowerLatencyIsBetter() {
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(bench(1000, 0.050)), null, Map.of()),
                run(day(1), "c1", List.of(bench(1000, 0.040)), null, Map.of()));
        Change p95 = find(NightlyTrend.analyze(runs, T), "벤치마크 k3s-client · FLAT · 10000 vectors, 512D",
                "latency p95");
        assertThat(p95.significant()).isTrue();
        assertThat(p95.better()).isTrue();
    }

    @Test
    void tinyCpuNoiseIsNotSignificantEvenAtHugePercent() {
        // 0.05 → 0.12 core 는 +140% 지만 차이(0.07)가 0.1 core 하한을 못 넘는다
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(), null, resources(0.05, 1000)),
                run(day(1), "c1", List.of(), null, resources(0.12, 1000)));
        NightlyTrend.Result r = NightlyTrend.analyze(runs, T);
        Change cpu = find(r, "vdb-kms · kms/kms", "CPU avg(cores)");
        assertThat(cpu.pctVsBaseline()).isCloseTo(140.0, within(0.01));
        assertThat(cpu.significant()).isFalse();
        // 늘 0.1 core 미만인 시리즈는 아예 빠진다 (0.05 → 0.09)
        NightlyTrend.Result tiny = NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(), null, resources(0.05, 1000)),
                run(day(1), "c1", List.of(), null, resources(0.09, 1000))), T);
        assertThat(tiny.changes()).noneMatch(c -> c.series().metric().equals("CPU avg(cores)"));
    }

    @Test
    void cpuJumpAboveBothLimitsIsSignificant() {
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(), null, resources(1.0, 1000)),
                run(day(1), "c1", List.of(), null, resources(1.3, 1000)));
        Change cpu = find(NightlyTrend.analyze(runs, T), "vdb-kms · kms/kms", "CPU avg(cores)");
        assertThat(cpu.significant()).isTrue();
        assertThat(cpu.better()).isFalse();
    }

    @Test
    void memoryNeedsBothPercentAndMegabytes() {
        // +60 MiB 지만 1000 MiB 의 6% → 기준(15%) 미달
        List<NightlyRun> small = List.of(
                run(day(0), "c1", List.of(), null, resources(1.0, 1000)),
                run(day(1), "c1", List.of(), null, resources(1.0, 1060)));
        assertThat(find(NightlyTrend.analyze(small, T), "vdb-kms · kms/kms", "memory peak(MiB)").significant())
                .isFalse();
        // +300 MiB = +30% → 기준 초과
        List<NightlyRun> big = List.of(
                run(day(0), "c1", List.of(), null, resources(1.0, 1000)),
                run(day(1), "c1", List.of(), null, resources(1.0, 1300)));
        assertThat(find(NightlyTrend.analyze(big, T), "vdb-kms · kms/kms", "memory peak(MiB)").significant())
                .isTrue();
    }

    @Test
    void alwaysTinySeriesAreLeftOut() {
        // config-reloader 는 11 MiB·0 core 라 어떤 기준도 넘을 수 없으니 시리즈에서 뺀다
        NightlyTrend.Result r = NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(), null, resources(1.0, 1000)),
                run(day(1), "c1", List.of(), null, resources(1.0, 1000))), T);
        assertThat(r.changes()).noneMatch(c -> c.series().subject().contains("config-reloader"));
    }

    @Test
    void loadDurThatIsAlwaysZeroIsLeftOutButZeroQpsIsNot() {
        // 적재 단계가 없는 벤치마크는 load_dur 가 늘 0. QPS 0 은 진짜 장애일 수 있으니 숨기지 않는다.
        BenchRow noLoad = new BenchRow("k3s-kms", "FLAT", "10000 vectors, 512D", 0.0, 0.0, 0.05, 0.05, 0.99);
        NightlyTrend.Result r = NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(noLoad), null, Map.of()),
                run(day(1), "c1", List.of(noLoad), null, Map.of())), T);
        assertThat(r.changes()).extracting(c -> c.series().metric()).contains("QPS").doesNotContain("load_dur");
    }

    @Test
    void differentDatasetIsNotCompared() {
        BenchRow big = new BenchRow("k3s-client", "FLAT", "1000000 vectors, 512D", 3900.0, 30.0, 0.3, 0.28, 0.99);
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(big), null, resources(1.0, 3000)),
                run(day(1), "c2", List.of(bench(1400, 0.05)), null, resources(0.3, 200)));

        NightlyTrend.Result r = NightlyTrend.analyze(runs, T);

        assertThat(r.condition()).isEqualTo("10000 vectors, 512D");
        assertThat(r.comparable()).isEmpty();
        assertThat(r.otherConditions()).containsExactly("1000000 vectors, 512D");
        assertThat(r.significant()).isEmpty();
        assertThat(r.changes()).allMatch(c -> c.baseline() == null && c.previous() == null);
    }

    @Test
    void baselineIsMedianSoOneOddNightDoesNotMoveIt() {
        List<NightlyRun> runs = new ArrayList<>();
        double[] qps = {1000, 1010, 400, 1005, 1000};
        for (int i = 0; i < qps.length; i++) {
            runs.add(run(day(i), "c1", List.of(bench(qps[i], 0.05)), null, Map.of()));
        }
        Change c = find(NightlyTrend.analyze(runs, T), "벤치마크 k3s-client · FLAT · 10000 vectors, 512D", "QPS");
        assertThat(c.baseline()).isEqualTo(1002.5);
        assertThat(c.significant()).isFalse();
    }

    @Test
    void singleRunHasNoBaseline() {
        NightlyTrend.Result r = NightlyTrend.analyze(
                List.of(run(day(0), "c1", List.of(bench(1000, 0.05)), null, Map.of())), T);
        assertThat(r.comparable()).isEmpty();
        assertThat(r.changes()).isNotEmpty().allMatch(c -> !c.significant());
    }

    @Test
    void missingPointOnOneNightIsSkippedNotZero() {
        List<NightlyRun> runs = List.of(
                run(day(0), "c1", List.of(bench(1000, 0.05)), null, resources(1.0, 1000)),
                run(day(1), "c1", List.of(bench(1000, 0.05)), null, Map.of()),
                run(day(2), "c1", List.of(bench(1000, 0.05)), null, resources(1.0, 1000)));
        Change cpu = find(NightlyTrend.analyze(runs, T), "vdb-kms · kms/kms", "CPU avg(cores)");
        assertThat(cpu.series().points()).hasSize(2);
        assertThat(cpu.baseline()).isEqualTo(1.0);
    }

    @Test
    void exportImportTimesAreSpeedSeries() {
        ExportImport fast = new ExportImport(100L, 26.0, 35.0, 0, "idx");
        ExportImport slow = new ExportImport(100L, 40.0, 35.0, 0, "idx");
        NightlyTrend.Result r = NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(bench(1000, 0.05)), fast, Map.of()),
                run(day(1), "c1", List.of(bench(1000, 0.05)), slow, Map.of())), T);
        Change export = find(r, "export/import", "export 소요(s)");
        assertThat(export.series().area()).isEqualTo(Area.SPEED);
        assertThat(export.significant()).isTrue();
        assertThat(export.better()).isFalse();
        assertThat(find(r, "export/import", "import 소요(s)").significant()).isFalse();
    }

    @Test
    void recallUsesAbsoluteDifference() {
        BenchRow a = new BenchRow("k3s-client", "FLAT", "10000 vectors, 512D", 60.0, 1000.0, 0.05, 0.05, 0.993);
        BenchRow b = new BenchRow("k3s-client", "FLAT", "10000 vectors, 512D", 60.0, 1000.0, 0.05, 0.05, 0.975);
        Change recall = find(NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(a), null, Map.of()),
                run(day(1), "c1", List.of(b), null, Map.of())), T),
                "벤치마크 k3s-client · FLAT · 10000 vectors, 512D", "recall");
        assertThat(recall.series().area()).isEqualTo(Area.QUALITY);
        assertThat(recall.significant()).isTrue();
        assertThat(recall.better()).isFalse();
    }

    @Test
    void streakCountsConsecutiveMovesFromTheEnd() {
        assertThat(NightlyTrend.streak(points(1, 2, 3, 4))).isEqualTo(3);
        assertThat(NightlyTrend.streak(points(5, 1, 2, 3))).isEqualTo(2);
        assertThat(NightlyTrend.streak(points(3, 2, 1))).isEqualTo(-2);
        assertThat(NightlyTrend.streak(points(1, 2, 2))).isZero();
        assertThat(NightlyTrend.streak(points(1))).isZero();
    }

    @Test
    void pctFromZeroBaseIsUndefinedButZeroToZeroIsZero() {
        assertThat(NightlyTrend.pct(0.5, 0)).isNull();
        assertThat(NightlyTrend.pct(0, 0)).isZero();
        assertThat(NightlyTrend.fmtPct(null)).isEqualTo("새로 생김(기준 0)");
    }

    @Test
    void formatsByMagnitude() {
        assertThat(NightlyTrend.fmt(1976)).isEqualTo("1,976");
        assertThat(NightlyTrend.fmt(30.8474)).isEqualTo("30.8");
        assertThat(NightlyTrend.fmt(2.314)).isEqualTo("2.31");
        assertThat(NightlyTrend.fmt(0.0515)).isEqualTo("0.0515");
        assertThat(NightlyTrend.fmt(0.91)).isEqualTo("0.91");
        assertThat(NightlyTrend.fmt(0.0)).isEqualTo("0");
    }

    @Test
    void emptyRunListIsRejected() {
        assertThatThrownBy(() -> NightlyTrend.analyze(List.of(), T)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resourceOnlyRunsCompareByServiceWithinScenario() {
        Map<String, List<ResourceRow>> a = Map.of("vdb-client", List.of(new ResourceRow("loki", 400.0, 0.2, 0.5)));
        Map<String, List<ResourceRow>> b = Map.of("vdb-client", List.of(new ResourceRow("loki", 600.0, 0.2, 0.5)));
        NightlyTrend.Result r = NightlyTrend.analyze(List.of(
                run(day(0), "c1", List.of(), null, a), run(day(1), "c1", List.of(), null, b)), T);
        assertThat(r.condition()).isEqualTo("unknown");
        assertThat(find(r, "vdb-client · loki", "memory peak(MiB)").significant()).isTrue();
    }

    private static List<Point> points(double... values) {
        List<Point> out = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            out.add(new Point(day(i), values[i]));
        }
        return out;
    }
}
