package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.OM;
import static com.jirabot.slack.nightly.NightlyFixtures.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.jirabot.slack.nightly.NightlyReportProperties.Thresholds;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NightlyReportBlocksTest {

    private static final Instant D0 = Instant.parse("2026-12-18T19:00:00Z");
    private static final String DS = "10000 vectors, 512D";

    private static BenchRow row(String label, double loadDur, double qps, double p95, double recall) {
        return new BenchRow(label, "FLAT", DS, loadDur, qps, p95, p95, recall);
    }

    private static NightlyTrend.Result analyze(NightlyRun... runs) {
        return NightlyTrend.analyze(List.of(runs), Thresholds.defaults());
    }

    private static NightlyRun night(int day, List<BenchRow> bench, ExportImport ei,
                                    Map<String, List<ResourceRow>> resources) {
        return run(D0.plusSeconds(86_400L * day), "c" + day, bench, ei, resources);
    }

    private static JsonNode blocks(NightlyTrend.Result r) throws Exception {
        return OM.readTree(NightlyReportBlocks.build("머리말", "요약", r));
    }

    private static List<JsonNode> tables(JsonNode blocks) {
        List<JsonNode> out = new ArrayList<>();
        blocks.forEach(b -> {
            if (b.path("type").asText().equals("table")) {
                out.add(b);
            }
        });
        return out;
    }

    private static List<List<String>> cells(JsonNode table) {
        List<List<String>> out = new ArrayList<>();
        table.path("rows").forEach(r -> {
            List<String> row = new ArrayList<>();
            r.forEach(c -> row.add(c.path("text").asText()));
            out.add(row);
        });
        return out;
    }

    private static String texts(JsonNode blocks) {
        StringBuilder sb = new StringBuilder();
        blocks.forEach(b -> {
            sb.append(b.path("text").path("text").asText()).append('\n');
            b.path("elements").forEach(e -> sb.append(e.path("text").asText()).append('\n'));
        });
        return sb.toString();
    }

    @Test
    void speedTableShowsValueChangeAndDirection() throws Exception {
        JsonNode blocks = blocks(analyze(
                night(0, List.of(row("k3s-client", 60, 1000, 0.05, 0.99), row("k3s-kms", 0, 500, 0.05, 0.99)),
                        null, Map.of()),
                night(1, List.of(row("k3s-client", 61.2, 800, 0.04, 0.97), row("k3s-kms", 0, 510, 0.05, 0.99)),
                        null, Map.of())));

        assertThat(blocks.get(0).path("text").path("text").asText()).isEqualTo("머리말");
        assertThat(blocks.get(1).path("text").path("text").asText()).isEqualTo("요약");
        JsonNode table = tables(blocks).get(0);
        assertThat(cells(table)).containsExactly(
                List.of("벤치마크", "QPS", "latency p95", "latency p99", "load_dur", "recall"),
                // QPS 감소·recall 하락은 나빠짐, latency 감소는 좋아짐
                List.of("k3s-client · FLAT", "🔴 800 (-20.0%)", "🟢 0.04 (-20.0%)", "🟢 0.04 (-20.0%)",
                        "61.2 (+2.0%)", "🔴 0.97 (-2.0%)"),
                // 적재 단계가 없는 벤치마크의 load_dur 는 "–", recall 은 크게 바뀔 때만 변화율
                List.of("k3s-kms · FLAT", "510 (+2.0%)", "0.05 (+0.0%)", "0.05 (+0.0%)", "–", "0.99"));
        assertThat(table.path("column_settings").findValuesAsText("align"))
                .containsExactly("left", "right", "right", "right", "right", "right");
        assertThat(table.path("rows").get(1).get(1).path("type").asText()).isEqualTo("raw_text");
    }

    @Test
    void withoutEarlierNightsCellsHaveNoChange() throws Exception {
        JsonNode blocks = blocks(analyze(night(0, List.of(row("k3s-client", 60, 1000, 0.05, 0.99)),
                new ExportImport(1L, 26.0, 35.0, 0, "idx"),
                Map.of("vdb-kms", List.of(new ResourceRow("kms", 1076.0, 0.9, 3.14))))));

        assertThat(cells(tables(blocks).get(0)).get(1))
                .containsExactly("k3s-client · FLAT", "1,000", "0.05", "0.05", "60.0", "0.99");
        assertThat(cells(tables(blocks).get(1))).containsExactly(List.of("서비스", "vdb-kms"), List.of("kms", "1,076"));
        assertThat(cells(tables(blocks).get(2)).get(1)).containsExactly("kms", "0.90 / 3.14");
        assertThat(texts(blocks)).contains("*속도·정확도* — 비교할 이전 기록 없음")
                .contains("*메모리 peak (MiB)* — 비교할 이전 기록 없음").contains("export 26.0초 · import 35.0초")
                .doesNotContain("%").doesNotContain("🔴");
    }

    @Test
    void severalDatasetsKeepTheDatasetInTheLabel() throws Exception {
        BenchRow other = new BenchRow("k3s-client", "FLAT", "500 vectors, 8D", 1.0, 9000.0, 0.01, 0.01, 1.0);
        JsonNode blocks = blocks(analyze(night(0, List.of(row("k3s-client", 60, 1000, 0.05, 0.99), other), null,
                Map.of())));
        assertThat(cells(tables(blocks).get(0))).extracting(r -> r.get(0)).containsExactly("벤치마크",
                "k3s-client · FLAT · 10000 vectors, 512D", "k3s-client · FLAT · 500 vectors, 8D");
    }

    @Test
    void exportImportLineMarksSlowdownAndFailedIndexes() throws Exception {
        List<BenchRow> bench = List.of(row("k3s-client", 60, 1000, 0.05, 0.99));
        String text = texts(blocks(analyze(
                night(0, bench, new ExportImport(1L, 100.0, 200.0, 0, "idx"), Map.of()),
                night(1, bench, new ExportImport(1L, 150.0, 202.0, 2, "idx"), Map.of()))));
        assertThat(text).contains("🔴 export 150초 (+50.0%) · import 202초 (+1.0%) · 🔴 실패한 인덱스 2");
    }

    // 큰 서비스 10개(svc0 가 가장 큼) + 작은 서비스 1개. small 의 메모리만 밤마다 바꿔 본다.
    private static Map<String, List<ResourceRow>> manyServices(double smallMem) {
        List<ResourceRow> client = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            client.add(new ResourceRow("svc" + i, 10_000.0 - i * 100, 10.0 - i, 20.0 - i));
        }
        client.add(new ResourceRow("small", smallMem, 0.0, 0.0));
        Map<String, List<ResourceRow>> m = new LinkedHashMap<>();
        m.put("vdb-client", client);
        m.put("vdb-kms", List.of(new ResourceRow("svc0", 50.0, null, null)));
        return m;
    }

    @Test
    void resourceTablesKeepTopServicesPlusTheOnesThatChanged() throws Exception {
        JsonNode blocks = blocks(analyze(night(0, List.of(), null, manyServices(100)),
                night(1, List.of(), null, manyServices(400))));

        List<List<String>> memory = cells(tables(blocks).get(0));
        assertThat(memory).extracting(r -> r.get(0)).containsExactly("서비스", "svc0", "svc1", "svc2", "svc3", "svc4",
                "svc5", "svc6", "svc7", "small");
        assertThat(memory.get(0)).containsExactly("서비스", "vdb-client", "vdb-kms");
        assertThat(memory.get(1)).containsExactly("svc0", "10,000", "50");
        assertThat(memory.get(9)).containsExactly("small", "🔴 400 (+300.0%)", "–");
        // CPU 는 바뀐 서비스가 없으니 8개만. 값이 "-" 인 칸은 "–"
        List<List<String>> cpu = cells(tables(blocks).get(1));
        assertThat(cpu).hasSize(9);
        assertThat(cpu.get(1)).containsExactly("svc0", "10.00 / 20.00", "–");
        assertThat(texts(blocks)).contains("이전 1회 중앙값에서 크게 바뀐 칸만 변화율 표시")
                .contains("나머지는 resource report 스레드에서");
    }

    @Test
    void fewServicesNeedNoRemainderNote() throws Exception {
        String text = texts(blocks(analyze(night(0, List.of(), null, NightlyFixtures.resources(1.0, 1000)))));
        assertThat(text).contains("*CPU 평균 / 최대 (cores)*").doesNotContain("나머지는");
    }

    @Test
    void cpuThatAppearedFromZeroSaysSo() throws Exception {
        JsonNode blocks = blocks(analyze(night(0, List.of(), null, NightlyFixtures.resources(0.0, 1000)),
                night(1, List.of(), null, NightlyFixtures.resources(0.5, 1000))));
        assertThat(cells(tables(blocks).get(1)).get(1))
                .containsExactly("kms/kms", "🔴 0.50 (이전 0) / 🔴 1.50 (이전 0)");
    }

    @Test
    void missingResourcesOrBenchmarksLeaveOutTheirTables() throws Exception {
        List<BenchRow> bench = List.of(row("k3s-client", 60, 1000, 0.05, 0.99));
        assertThat(tables(blocks(analyze(night(0, bench, null, Map.of()))))).hasSize(1);
        assertThat(tables(blocks(analyze(night(0, List.of(), null, NightlyFixtures.resources(1.0, 1000)))))).hasSize(2);
    }

    @Test
    void staysInsideSlackLimits() throws Exception {
        // 모두 크게 바뀐 긴 이름의 서비스 300개 — 행 수도 글자 수도 한도를 넘는다
        List<ResourceRow> before = new ArrayList<>();
        List<ResourceRow> after = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String name = "very-long-service-name-for-limit-test-" + i;
            before.add(new ResourceRow(name, 1000.0, 1.0, 2.0));
            after.add(new ResourceRow(name, 5000.0, 5.0, 9.0));
        }
        NightlyTrend.Result r = analyze(night(0, List.of(), null, Map.of("vdb-client", before)),
                night(1, List.of(), null, Map.of("vdb-client", after)));
        JsonNode blocks = OM.readTree(NightlyReportBlocks.build("머리말", "가".repeat(5000), r));

        int chars = 0;
        for (JsonNode t : tables(blocks)) {
            assertThat(t.path("rows").size()).isBetween(2, 100);
            chars += cells(t).stream().flatMap(List::stream).mapToInt(String::length).sum();
        }
        assertThat(chars).isLessThanOrEqualTo(10_000);
        assertThat(blocks.get(1).path("text").path("text").asText()).hasSize(3000).endsWith("…");
        assertThat(texts(blocks)).contains("나머지는 resource report 스레드에서");
    }
}
