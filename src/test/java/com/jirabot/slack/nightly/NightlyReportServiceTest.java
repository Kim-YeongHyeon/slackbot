package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.bench;
import static com.jirabot.slack.nightly.NightlyFixtures.resources;
import static com.jirabot.slack.nightly.NightlyFixtures.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.jirabot.slack.client.SlackNotifier;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class NightlyReportServiceTest {

    // 2026-12-23(수) 09:00 KST
    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final Instant LAST_NIGHT = NOW.minus(Duration.ofHours(5));

    private NightlyCollector collector;
    private NightlyTrendAnalyzer analyzer;
    private NightlyCauseFinder causeFinder;
    private SlackNotifier slack;
    private final List<Runnable> queued = new ArrayList<>();

    private NightlyReportService service(NightlyReportProperties props, Executor executor) {
        return new NightlyReportService(props, collector, analyzer, causeFinder, slack, executor, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private NightlyReportService service() {
        return service(NightlyTrendAnalyzerTest.props("claude-opus-5-6", "medium"), Runnable::run);
    }

    @BeforeEach
    void setUp() {
        collector = mock(NightlyCollector.class);
        analyzer = mock(NightlyTrendAnalyzer.class);
        causeFinder = mock(NightlyCauseFinder.class);
        when(causeFinder.reply(any())).thenReturn(Optional.empty());
        slack = mock(SlackNotifier.class);
        when(slack.getPermalink(anyString(), anyString())).thenReturn(Optional.of("https://example.invalid/p/1"));
        when(slack.postNew(anyString(), anyString(), any())).thenAnswer(
                i -> Optional.of(new SlackNotifier.PostedMessage("D-OR-" + i.getArgument(0), "9.1")));
    }

    private void twoNights(double qpsToday) {
        when(collector.collect(eq("CTEST"), eq(List.of("BALARM01")), any(), any())).thenReturn(List.of(
                run(LAST_NIGHT.minus(Duration.ofDays(1)), "aaa11111", List.of(bench(1000, 0.05)), null,
                        resources(1.0, 1000)),
                run(LAST_NIGHT, "bbb22222", List.of(bench(qpsToday, 0.05)), null, resources(1.0, 1000))));
    }

    @Test
    void postsHeaderSummaryAndTablesToChannel() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.of("QPS 가 크게 줄었어요."));

        NightlyReportService.Report report = service().runNow(null);

        assertThat(report.text()).startsWith(":chart_with_upwards_trend: *envector nightly 추이 — 12/23(수)*\n");
        assertThat(report.text()).contains("nightly 2회").contains("10000 vectors, 512D")
                .contains("<https://example.invalid/p/1|지난밤 resource report>")
                .contains("commit `bbb22222`").contains("\nQPS 가 크게 줄었어요.\n")
                .contains("• [속도] 벤치마크 k3s-client · FLAT · 10000 vectors, 512D · QPS: 800")
                .doesNotContain(":warning:");
        assertThat(report.blocks()).contains("\"type\":\"table\"").contains("QPS 가 크게 줄었어요.")
                .contains("🔴 800 (-20.0%)");
        verify(slack).postNew("CTEST", report.text(), report.blocks());
        verify(slack, never()).postNew(anyString(), anyString(), isNull());
    }

    @Test
    void rejectedBlocksFallBackToText() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.of("QPS 가 크게 줄었어요."));
        when(slack.postNew(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        NightlyReportService.Report report = service().runNow(null);

        verify(slack).postNew("CTEST", report.text(), null);
    }

    @Test
    void nightWithoutResourceReportStillGetsSpeedTable() {
        when(collector.collect(any(), any(), any(), any())).thenReturn(List.of(
                run(LAST_NIGHT.minus(Duration.ofDays(1)), "aaa11111", List.of(bench(1000, 0.05)), null, Map.of()),
                run(LAST_NIGHT, "bbb22222", List.of(bench(800, 0.05)), null, Map.of())));
        when(analyzer.write(any())).thenReturn(Optional.of("QPS 가 크게 줄었어요."));

        NightlyReportService.Report report = service().runNow(null);

        assertThat(report.text()).contains("|지난밤 export/import 글>").contains("nightly 2회")
                .contains(":warning: 지난밤 자원 기록이 없어서 메모리·CPU 표는 빠졌어요.");
        assertThat(report.blocks()).contains("🔴 800 (-20.0%)").doesNotContain("메모리 peak");
    }

    @Test
    void lookbackStartsSevenDaysBeforeNow() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.of("큰 변화 없어요."));
        service().runNow(null);
        ArgumentCaptor<Instant> oldest = ArgumentCaptor.forClass(Instant.class);
        verify(collector).collect(eq("CTEST"), any(), oldest.capture(), eq(Duration.ofHours(3)));
        assertThat(oldest.getValue()).isEqualTo(NOW.minus(Duration.ofDays(7)));
    }

    @Test
    void modelFailureKeepsTheTables() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.empty());

        NightlyReportService.Report report = service().runNow(null);

        assertThat(report.text()).contains(NightlyReportService.NO_SUMMARY)
                .contains("• [속도] 벤치마크 k3s-client · FLAT · 10000 vectors, 512D · QPS: 800");
        assertThat(report.blocks()).contains(NightlyReportService.NO_SUMMARY).contains("🔴 800 (-20.0%)");
    }

    @Test
    void textSaysWhenNothingPassedTheThreshold() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.empty());
        assertThat(service().runNow(null).text()).contains("기준을 넘은 변화가 없어요.");
    }

    @Test
    void staleLatestReportBecomesWarningWithoutModelCall() {
        when(collector.collect(any(), any(), any(), any())).thenReturn(List.of(
                run(NOW.minus(Duration.ofHours(30)), "aaa11111", List.of(bench(1000, 0.05)), null, resources(1, 1))));

        NightlyReportService.Report report = service().runNow(null);

        assertThat(report.text()).startsWith(":warning: 지난밤 nightly 결과가 없어요 (마지막: 12/22 03:00)");
        verifyNoInteractions(analyzer);
        verify(slack).postNew("CTEST", report.text(), null);
        verify(slack, never()).postNew(anyString(), anyString(), anyString());
    }

    @Test
    void noReportsAtAllBecomesWarning() {
        when(collector.collect(any(), any(), any(), any())).thenReturn(List.of());
        assertThat(service().runNow(null).text()).contains("지난 7일 동안 읽을 수 있는 nightly 결과가 없어요");
        verifyNoInteractions(analyzer);
    }

    @Test
    void slackReadFailureIsReportedNotSwallowed() {
        when(collector.collect(any(), any(), any(), any())).thenThrow(new IllegalStateException("Slack down"));
        String text = service().runNow(null).text();
        assertThat(text).isEqualTo(":warning: nightly 추이 리포트를 만들지 못했어요: Slack down");
        verify(slack).postNew("CTEST", text, null);
    }

    @Test
    void dryRunGoesOnlyToThatUsersDm() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.of("큰 변화 없어요."));

        NightlyReportService.Report report = service().runNow("UTESTER1");

        verify(slack).postNew("UTESTER1", report.text(), report.blocks());
        verify(slack, never()).postNew(eq("CTEST"), anyString(), anyString());
        verify(slack, never()).postNew(eq("CTEST"), anyString(), any());
    }

    @Test
    void rejectedDryRunFallsBackToTheSameDm() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.of("큰 변화 없어요."));
        when(slack.postNew(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        NightlyReportService.Report report = service().runNow("UTESTER1");

        verify(slack).postNew("UTESTER1", report.text(), null);
        verify(slack, never()).postNew(eq("CTEST"), anyString(), any());
    }

    @Test
    void causesAreRepliedInTheThreadOfThePostedReport() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.of("요약"));
        when(causeFinder.reply(any())).thenReturn(Optional.of("관련 PR"));

        service().runNow(null);

        // 채널은 Slack 이 답한 값(DM 이면 D…)을 쓴다. 본문이 먼저, 댓글이 나중이다.
        InOrder order = inOrder(slack, causeFinder);
        order.verify(slack).postNew(eq("CTEST"), anyString(), anyString());
        order.verify(causeFinder).reply(any());
        order.verify(slack).postThreadReplyTs("D-OR-CTEST", "9.1", "관련 PR");
    }

    @Test
    void causesFollowTheTextFallbackPost() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.of("요약"));
        when(causeFinder.reply(any())).thenReturn(Optional.of("관련 PR"));
        when(slack.postNew(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        service().runNow("UTESTER1");

        verify(slack).postThreadReplyTs("D-OR-UTESTER1", "9.1", "관련 PR");
    }

    @Test
    void noReplyWhenNothingToSayOrNothingWasPosted() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.of("큰 변화 없어요."));
        service().runNow(null);

        when(slack.postNew(anyString(), anyString(), any())).thenReturn(Optional.empty());
        service().runNow(null);

        verify(causeFinder, times(1)).reply(any());
        verify(slack, never()).postThreadReplyTs(anyString(), anyString(), anyString());
    }

    @Test
    void causeFailureDoesNotBreakTheReport() {
        twoNights(800);
        when(analyzer.write(any())).thenReturn(Optional.of("요약"));
        when(causeFinder.reply(any())).thenThrow(new IllegalStateException("boom"));

        assertThat(service().runNow(null).text()).contains("요약").doesNotContain(":warning:");
        verify(slack, times(1)).postNew(anyString(), anyString(), any());
    }

    @Test
    void submitRunsOnExecutorAndRejectsOverlap() {
        twoNights(1000);
        when(analyzer.write(any())).thenReturn(Optional.of("큰 변화 없어요."));
        NightlyReportService svc = service(NightlyTrendAnalyzerTest.props("m", "medium"), queued::add);

        svc.submit(null);
        assertThatThrownBy(() -> svc.submit(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("이미 만드는 중");
        verify(slack, never()).postNew(anyString(), anyString(), anyString());

        queued.remove(0).run();
        verify(slack).postNew(eq("CTEST"), anyString(), anyString());
        svc.submit(null);  // 끝났으니 다시 받는다
        assertThat(queued).hasSize(1);
    }

    @Test
    void disabledFeatureDoesNothing() {
        NightlyReportProperties off = new NightlyReportProperties(false, "CTEST", List.of("BALARM01"), null, null,
                null, null, null, null, null, null);
        NightlyReportService svc = service(off, Runnable::run);

        svc.scheduled();
        assertThatThrownBy(() -> svc.submit("UTESTER1")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(collector, analyzer, slack);
    }

    @Test
    void missingChannelOrBotTurnsFeatureOff() {
        assertThat(new NightlyReportProperties(true, "", List.of("B"), null, null, null, null, null, null, null, null)
                .effectivelyEnabled()).isFalse();
        assertThat(new NightlyReportProperties(true, "C", List.of(), null, null, null, null, null, null, null, null)
                .effectivelyEnabled()).isFalse();
    }

    @Test
    void propertiesFillDefaults() {
        NightlyReportProperties p = new NightlyReportProperties(null, null, null, null, null, null, null, null, null,
                null, null);
        assertThat(p.enabled()).isTrue();
        assertThat(p.model()).isEqualTo("claude-opus-5-6");
        assertThat(p.lookbackDays()).isEqualTo(7);
        assertThat(p.benchWindowHours()).isEqualTo(3);
        assertThat(p.promptFile()).isEqualTo(NightlyReportProperties.DEFAULT_PROMPT_FILE);
        assertThat(p.thresholds().speedPct()).isEqualTo(10.0);
        assertThat(p.thresholds().memMinMib()).isEqualTo(50.0);
    }
}
