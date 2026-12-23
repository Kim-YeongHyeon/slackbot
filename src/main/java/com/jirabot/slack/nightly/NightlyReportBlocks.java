package com.jirabot.slack.nightly;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import com.jirabot.slack.nightly.NightlyTrend.Area;
import com.jirabot.slack.nightly.NightlyTrend.Change;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

// STUDY: 추이 리포트를 Slack Block Kit 의 table 블록으로 그린다 (v0.0.111). 줄글 목록은 한눈에 비교하기 어려웠다.
//        표의 숫자는 모두 Java 가 채운다 — 모델은 표 위의 짧은 요약만 쓰므로 표에 틀린 값이 들어갈 수 없다.
//        table 블록 한도: 100행, 한 행에 20칸, 메시지 안 모든 표의 글자 합계 10,000자.
final class NightlyReportBlocks {

    static final int TOP_SERVICES = 8;
    static final int MAX_TABLE_CHARS = 9_500;
    private static final int MAX_ROWS = 100;
    private static final int MAX_COLUMNS = 20;
    private static final int MAX_SECTION_CHARS = 3_000;
    private static final String NONE = "–";

    private final ArrayNode blocks = JsonNodeFactory.instance.arrayNode();
    private final NightlyTrend.Result result;
    // "subject|metric" → 변화. 시리즈에서 빠진 지표(값 없음, 늘 작은 값)는 여기에 없다.
    private final Map<String, Change> changes = new HashMap<>();
    private int tableChars = 0;

    private NightlyReportBlocks(NightlyTrend.Result result) {
        this.result = result;
        result.changes().forEach(c -> changes.put(key(c.series().subject(), c.series().metric()), c));
    }

    /** Block Kit JSON 배열 문자열. header·summary 는 Slack mrkdwn. */
    static String build(String header, String summary, NightlyTrend.Result result) {
        NightlyReportBlocks b = new NightlyReportBlocks(result);
        b.section(header);
        b.section(summary);
        b.speed();
        b.exportImport();
        boolean hidden = b.resources("메모리 peak (MiB)", Area.MEMORY, ResourceRow::memPeakMib, b::memoryCell);
        hidden |= b.resources("CPU 평균 / 최대 (cores)", Area.CPU, ResourceRow::cpuPeak, b::cpuCell);
        if (hidden) {
            b.context("많이 쓰는 " + TOP_SERVICES + "개와 크게 바뀐 서비스만 보여드려요. "
                    + "나머지는 resource report 스레드에서 볼 수 있어요.");
        }
        return b.blocks.toString();
    }

    private void speed() {
        Map<String, BenchRow> rowsByKey = new LinkedHashMap<>();
        result.latest().bench().forEach(b -> rowsByKey.putIfAbsent(b.key(), b));
        if (rowsByKey.isEmpty()) {
            return;
        }
        boolean oneDataset = rowsByKey.values().stream().map(BenchRow::dataset).distinct().count() == 1;
        List<List<String>> rows = new ArrayList<>();
        for (BenchRow b : rowsByKey.values()) {
            String subject = "벤치마크 " + b.key();
            rows.add(List.of(oneDataset ? b.label() + " · " + b.indexType() : b.key(),
                    speedCell(subject, "QPS"), speedCell(subject, "latency p95"), speedCell(subject, "latency p99"),
                    speedCell(subject, "load_dur"), speedCell(subject, "recall")));
        }
        section("*속도·정확도* — " + (result.comparable().isEmpty() ? "비교할 이전 기록 없음"
                : "괄호는 이전 중앙값 대비, 크게 바뀐 값은 🔴 나빠짐 · 🟢 좋아짐"));
        table(List.of("벤치마크", "QPS", "latency p95", "latency p99", "load_dur", "recall"), rows);
    }

    private void exportImport() {
        ExportImport ei = result.latest().exportImport();
        if (ei == null) {
            return;
        }
        List<String> parts = new ArrayList<>();
        addSeconds(parts, "export", ei.exportSec(), "export 소요(s)");
        addSeconds(parts, "import", ei.importSec(), "import 소요(s)");
        if (ei.failedIndexes() != null) {
            parts.add((ei.failedIndexes() > 0 ? "🔴 " : "") + "실패한 인덱스 " + ei.failedIndexes());
        }
        if (!parts.isEmpty()) {
            section(String.join(" · ", parts));
        }
    }

    private void addSeconds(List<String> parts, String name, Double seconds, String metric) {
        if (seconds == null) {
            return;
        }
        Change c = changes.get(key("export/import", metric));
        parts.add(mark(c) + name + " " + NightlyTrend.fmt(seconds) + "초" + pct(c, true));
    }

    /** @return 표에 넣지 않은 서비스가 있으면 true */
    private boolean resources(String title, Area area, Function<ResourceRow, Double> usage, ResourceCell cell) {
        Map<String, List<ResourceRow>> byScenario = result.latest().resources();
        Map<String, Double> peak = new TreeMap<>();
        byScenario.values().stream().flatMap(Collection::stream)
                .filter(r -> usage.apply(r) != null)
                .forEach(r -> peak.merge(r.service(), usage.apply(r), Math::max));
        if (peak.isEmpty()) {
            return false;
        }
        List<String> services = peak.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).map(Map.Entry::getKey).toList();

        List<String> head = new ArrayList<>(List.of("서비스"));
        head.addAll(byScenario.keySet());
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < services.size(); i++) {
            String service = services.get(i);
            if (i >= TOP_SERVICES && !changedALot(area, service)) {
                continue;
            }
            List<String> row = new ArrayList<>(List.of(service));
            byScenario.forEach((scenario, list) -> row.add(list.stream()
                    .filter(r -> r.service().equals(service)).findFirst()
                    .map(r -> cell.text(scenario + " · " + service, r)).orElse(NONE)));
            rows.add(row);
        }

        // 이전 기록 수는 속도와 다를 수 있다 — resource report 가 없던 밤은 자원 기록이 없다.
        int earlier = result.changes().stream().filter(c -> c.series().area() == area)
                .mapToInt(c -> c.series().earlier().size()).max().orElse(0);
        section("*" + title + "* — " + (earlier == 0 ? "비교할 이전 기록 없음"
                : "이전 " + earlier + "회 중앙값에서 크게 바뀐 칸만 변화율 표시"));
        int written = table(head, rows);
        return written < services.size();
    }

    @FunctionalInterface
    private interface ResourceCell {
        String text(String subject, ResourceRow row);
    }

    private boolean changedALot(Area area, String service) {
        return result.significant().stream().anyMatch(c -> c.series().area() == area
                && c.series().subject().endsWith(" · " + service));
    }

    private String memoryCell(String subject, ResourceRow r) {
        return resourceValue(subject, "memory peak(MiB)", r.memPeakMib(), "%,.0f");
    }

    private String cpuCell(String subject, ResourceRow r) {
        String avg = resourceValue(subject, "CPU avg(cores)", r.cpuAvg(), "%,.2f");
        String peak = resourceValue(subject, "CPU peak(cores)", r.cpuPeak(), "%,.2f");
        return avg.equals(NONE) && peak.equals(NONE) ? NONE : avg + " / " + peak;
    }

    private String resourceValue(String subject, String metric, Double value, String format) {
        if (value == null) {
            return NONE;
        }
        Change c = changes.get(key(subject, metric));
        return mark(c) + String.format(Locale.ROOT, format, value) + pct(c, false);
    }

    private String speedCell(String subject, String metric) {
        Change c = changes.get(key(subject, metric));
        if (c == null) {
            return NONE;
        }
        // recall 은 변화율이 아니라 절대 차이로 판단하므로 크게 바뀐 때만 변화율을 붙인다.
        return mark(c) + NightlyTrend.fmt(c.latest()) + pct(c, c.series().area() != Area.QUALITY);
    }

    private static String mark(Change c) {
        if (c == null || !c.significant()) {
            return "";
        }
        return c.better() ? "🟢 " : "🔴 ";
    }

    private static String pct(Change c, boolean always) {
        if (c == null || c.baseline() == null || !(always || c.significant())) {
            return "";
        }
        return c.pctVsBaseline() == null ? " (이전 0)" : " (" + NightlyTrend.fmtPct(c.pctVsBaseline()) + ")";
    }

    private static String key(String subject, String metric) {
        return subject + "|" + metric;
    }

    // ---- Block Kit ----

    private void section(String mrkdwn) {
        String text = mrkdwn.length() <= MAX_SECTION_CHARS ? mrkdwn : mrkdwn.substring(0, MAX_SECTION_CHARS - 1) + "…";
        blocks.addObject().put("type", "section").putObject("text").put("type", "mrkdwn").put("text", text);
    }

    private void context(String mrkdwn) {
        blocks.addObject().put("type", "context").putArray("elements").addObject()
                .put("type", "mrkdwn").put("text", mrkdwn);
    }

    // 첫 열은 왼쪽, 숫자 열은 오른쪽 정렬. 한도를 넘는 행은 뒤에서부터 빠진다.
    /** @return 실제로 넣은 행 수 (머리글 제외) */
    private int table(List<String> head, List<List<String>> rows) {
        ObjectNode table = JsonNodeFactory.instance.objectNode().put("type", "table");
        ArrayNode settings = table.putArray("column_settings");
        int columns = Math.min(head.size(), MAX_COLUMNS);
        for (int i = 0; i < columns; i++) {
            settings.addObject().put("align", i == 0 ? "left" : "right");
        }
        ArrayNode out = table.putArray("rows");
        addRow(out, head, columns);
        int written = 0;
        for (List<String> row : rows) {
            if (out.size() >= MAX_ROWS || tableChars + chars(row, columns) > MAX_TABLE_CHARS) {
                break;
            }
            addRow(out, row, columns);
            written++;
        }
        if (written > 0) {
            blocks.add(table);
        }
        return written;
    }

    private void addRow(ArrayNode out, List<String> cells, int columns) {
        ArrayNode row = out.addArray();
        for (String cell : cells.subList(0, columns)) {
            row.addObject().put("type", "raw_text").put("text", cell);
        }
        tableChars += chars(cells, columns);
    }

    private static int chars(List<String> cells, int columns) {
        return cells.subList(0, columns).stream().mapToInt(String::length).sum();
    }
}
