package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.bench;
import static com.jirabot.slack.nightly.NightlyFixtures.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.jirabot.slack.nightly.NightlyReportProperties.Thresholds;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyShift.Range;
import com.jirabot.slack.nightly.NightlyShift.State;
import com.jirabot.slack.nightly.NightlyShift.Step;
import com.jirabot.slack.nightly.NightlyShift.Versions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NightlyShiftTest {

    static final Instant D0 = Instant.parse("2026-12-18T19:00:00Z");

    static Instant day(int i) {
        return D0.plusSeconds(86_400L * i);
    }

    // commits[i] 로 돈 밤의 QPS 가 qps[i] 인 기록. latency 는 고정.
    static NightlyTrend.Result nights(String[] commits, double... qps) {
        List<NightlyRun> runs = new ArrayList<>();
        for (int i = 0; i < qps.length; i++) {
            runs.add(run(day(i), commits[i], List.of(bench(qps[i], 0.05)), null, Map.of()));
        }
        return NightlyTrend.analyze(runs, Thresholds.defaults());
    }

    private static Range only(NightlyTrend.Result r) {
        List<Step> steps = NightlyShift.steps(r);
        assertThat(steps).hasSize(1);
        return steps.get(0).range();
    }

    @Test
    void jumpOnTheLatestNightPointsToThatNight() {
        Range r = only(nights(new String[] {"aaaaaaa1", "aaaaaaa1", "bbbbbbb2"}, 100, 101, 130));
        assertThat(r.beforeAt()).isEqualTo(day(1));
        assertThat(r.afterAt()).isEqualTo(day(2));
        assertThat(r.state()).isEqualTo(State.CHANGED);
    }

    @Test
    void levelThatStayedPointsToItsFirstNight() {
        Range r = only(nights(new String[] {"aaaaaaa1", "aaaaaaa1", "aaaaaaa1", "bbbbbbb2", "bbbbbbb2"},
                100, 99, 101, 131, 130));
        assertThat(r.afterAt()).isEqualTo(day(3));
        assertThat(r.before().commit()).isEqualTo("aaaaaaa1");
        assertThat(r.after().commit()).isEqualTo("bbbbbbb2");
    }

    @Test
    void spikeThatCameBackIsNotTheStart() {
        // 둘째 밤에 튀었다가 돌아왔다 — 지금 수준은 마지막 밤부터다
        Range r = only(nights(new String[] {"aaaaaaa1", "bbbbbbb2", "bbbbbbb2", "bbbbbbb2"}, 100, 130, 100, 130));
        assertThat(r.beforeAt()).isEqualTo(day(2));
        assertThat(r.state()).isEqualTo(State.SAME);
    }

    @Test
    void twoStepMovePointsToTheBiggerStep() {
        Range r = only(nights(new String[] {"aaaaaaa1", "bbbbbbb2", "ccccccc3", "ccccccc3"}, 49, 38, 30, 29));
        assertThat(r.beforeAt()).isEqualTo(day(0));
        assertThat(r.after().commit()).isEqualTo("bbbbbbb2");
    }

    @Test
    void smallDriftBeforeTheJumpIsNotTheStart() {
        assertThat(only(nights(new String[] {"aaaaaaa1", "aaaaaaa1", "bbbbbbb2"}, 100, 101, 130)).beforeAt())
                .isEqualTo(day(1));
    }

    @Test
    void singleEarlierNightIsEnough() {
        assertThat(only(nights(new String[] {"aaaaaaa1", "bbbbbbb2"}, 100, 80)).beforeAt()).isEqualTo(day(0));
    }

    @Test
    void nightWithoutTheValueIsSkipped() {
        ExportImport slow = new ExportImport(1L, 100.0, 100.0, 0, "i");
        ExportImport fast = new ExportImport(1L, 50.0, 100.0, 0, "i");
        NightlyTrend.Result r = NightlyTrend.analyze(List.of(
                run(day(0), "aaaaaaa1", List.of(bench(100, 0.05)), slow, Map.of()),
                run(day(1), "bbbbbbb2", List.of(bench(100, 0.05)), null, Map.of()),
                run(day(2), "ccccccc3", List.of(bench(100, 0.05)), fast, Map.of())), Thresholds.defaults());
        Range range = only(r);
        assertThat(range.beforeAt()).isEqualTo(day(0));
        assertThat(range.afterAt()).isEqualTo(day(2));
    }

    @Test
    void nothingSignificantGivesNoSteps() {
        assertThat(NightlyShift.steps(nights(new String[] {"aaaaaaa1", "bbbbbbb2"}, 100, 101))).isEmpty();
    }

    @Test
    void versionsReadCommitAndServerSeparately() {
        NightlyRun r = new NightlyRun("1.0", true, D0, "u", "aaaaaaa1",
                "sdk aaaaaaa1ffff, server bbbbbbb2ffff (different commits)", "", List.of(), List.of(), null, Map.of());
        assertThat(Versions.of(r)).isEqualTo(new Versions("aaaaaaa1", "bbbbbbb2ffff"));
        NightlyRun noCommit = new NightlyRun("1.0", true, D0, "u", "", "sdk aaaaaaa1ffff", "", List.of(), List.of(),
                null, Map.of());
        assertThat(Versions.of(noCommit)).isEqualTo(new Versions("aaaaaaa1ffff", ""));
    }

    @Test
    void stateComparesShortAndLongShaAndAdmitsUnknown() {
        assertThat(state("aaaaaaa1", "aaaaaaa1ffff", "AAAAAAA1ffff", "aaaaaaa1")).isEqualTo(State.SAME);
        // 서버만 바뀐 밤도 바뀐 것이다
        assertThat(state("aaaaaaa1", "bbbbbbb2", "aaaaaaa1", "ccccccc3")).isEqualTo(State.CHANGED);
        assertThat(state("aaaaaaa1", "", "aaaaaaa1", "ccccccc3")).isEqualTo(State.UNKNOWN);
        assertThat(state("aaaaaaa1", "", "ddddddd4", "")).isEqualTo(State.CHANGED);
    }

    private static State state(String c1, String s1, String c2, String s2) {
        return new Range(D0, D0, new Versions(c1, s1), new Versions(c2, s2)).state();
    }
}
