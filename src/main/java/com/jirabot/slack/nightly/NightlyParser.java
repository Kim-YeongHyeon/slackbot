package com.jirabot.slack.nightly;

import com.fasterxml.jackson.databind.JsonNode;
import com.jirabot.slack.client.dto.SlackRawMessage;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// STUDY: #sol-dev-alarm nightly 글 파서 (v0.0.110). 순수 함수만 둔다 — Slack 호출 없이 fixture 로 테스트한다.
//        형식이 어긋나면 예외 대신 빈 결과를 돌려준다. 한 글이 깨져도 나머지 nightly 비교는 계속된다.
//        표의 열은 위치가 아니라 머리글 이름으로 찾는다 — 알림 쪽에서 열 순서를 바꿔도 값이 섞이지 않는다.
final class NightlyParser {

    private NightlyParser() {}

    private static final Pattern RUN_URL = Pattern.compile("(https?://[^\\s>|]+/actions/runs/(\\d+))");
    private static final Pattern COMMIT = Pattern.compile("commit:\\s*`([0-9a-fA-F]+)`");
    private static final Pattern VERSIONS = Pattern.compile("versions:\\s*([^\\n`]+)");
    private static final Pattern STATUS = Pattern.compile("—\\s*([^*\\n]+?)\\s*\\*?\\s*$");
    private static final Pattern BENCH_POST = Pattern.compile("Run (Success|Failure) - \\S+@");
    private static final Pattern RESOURCE_TITLE = Pattern.compile("Resource usage:\\s*([^*\\n]+)");
    private static final Pattern DATASET = Pattern.compile("Dataset:\\s*([^\\n]+)");
    private static final Pattern BUNDLE = Pattern.compile("bundle size:\\s*([\\d,]+)\\s*bytes");
    private static final Pattern EXPORT = Pattern.compile("export complete \\([^)]*elapsed=([\\d.]+)s");
    private static final Pattern IMPORT = Pattern.compile("import complete \\([^)]*elapsed=([\\d.]+)s");
    private static final Pattern FAILED = Pattern.compile("failed_indexes=(\\d+)");
    private static final Pattern INDEXES = Pattern.compile("hits match for \\[([^\\]]*)]");
    private static final Pattern LEADING_EMOJI = Pattern.compile("^(:[a-z0-9_+-]+:\\s*)+");

    record Header(String runUrl, String runId, String commit, String versions, String status) {}

    static boolean isResourceReport(String text) {
        return firstLine(text).contains("Nightly k3s resource report");
    }

    static boolean isExportImport(String text) {
        return firstLine(text).contains("Nightly k3s export/import");
    }

    static boolean isBenchmarkPost(String text) {
        return BENCH_POST.matcher(firstLine(text)).find();
    }

    static Header header(String text) {
        String t = text == null ? "" : text;
        Matcher url = RUN_URL.matcher(t);
        boolean hasUrl = url.find();
        return new Header(hasUrl ? url.group(1) : "", hasUrl ? url.group(2) : "",
                group(COMMIT, t), group(VERSIONS, t).strip(), group(STATUS, firstLine(t)).strip());
    }

    // 첫 줄에서 앞의 이모지와 굵게(*) 표시를 뗀 제목. 예) "Run Success - ci-runner@host, k3s-client-decrypt"
    static String headline(String text) {
        String line = LEADING_EMOJI.matcher(firstLine(text).strip()).replaceFirst("");
        return line.replace("*", "").strip();
    }

    // 스레드 답글 하나 → (시나리오, 서비스별 자원). table 블록을 우선 읽고, 없으면 본문의 마크다운 표를 읽는다.
    static Optional<Map.Entry<String, List<ResourceRow>>> resourceReply(SlackRawMessage m) {
        String title = group(RESOURCE_TITLE, allText(m)).strip();
        if (title.isEmpty()) {
            return Optional.empty();
        }
        List<List<String>> rows = tableBlockRows(m.blocks());
        if (rows.isEmpty()) {
            rows = markdownRows(m.text());
        }
        List<ResourceRow> parsed = resourceRows(rows);
        return parsed.isEmpty() ? Optional.empty() : Optional.of(Map.entry(title, parsed));
    }

    static List<ResourceRow> resourceRows(List<List<String>> rows) {
        if (rows.size() < 2) {
            return List.of();
        }
        List<String> head = lower(rows.get(0));
        int service = indexOf(head, "service");
        int mem = indexOf(head, "memory");
        int cpuAvg = indexOf(head, "cpu avg");
        int cpuPeak = indexOf(head, "cpu peak");
        if (service < 0 || (mem < 0 && cpuAvg < 0 && cpuPeak < 0)) {
            return List.of();
        }
        List<ResourceRow> out = new ArrayList<>();
        for (List<String> row : rows.subList(1, rows.size())) {
            String name = cell(row, service);
            if (name == null || name.isBlank()) {
                continue;
            }
            out.add(new ResourceRow(name.strip(), number(cell(row, mem)), number(cell(row, cpuAvg)),
                    number(cell(row, cpuPeak))));
        }
        return out;
    }

    // "Benchmark Result" 답글 → 결과 표의 줄들. Dataset 은 같은 답글의 Configs 에서 읽는다.
    static List<BenchRow> benchmarkReply(SlackRawMessage m) {
        String all = allText(m);
        if (!all.contains("db_label")) {
            return List.of();
        }
        String dataset = group(DATASET, all).strip();
        List<List<String>> rows = pipeRows(all, "db_label");
        if (rows.size() < 2) {
            return List.of();
        }
        List<String> head = lower(rows.get(0));
        int label = indexOf(head, "db_label");
        int index = indexOf(head, "index type");
        int load = indexOf(head, "load_dur");
        int qps = indexOf(head, "qps");
        int p99 = indexOf(head, "p99");
        int p95 = indexOf(head, "p95");
        int recall = indexOf(head, "recall");
        if (label < 0 || qps < 0) {
            return List.of();
        }
        List<BenchRow> out = new ArrayList<>();
        for (List<String> row : rows.subList(1, rows.size())) {
            String name = cell(row, label);
            if (name == null || name.isBlank()) {
                continue;
            }
            String type = cell(row, index);
            out.add(new BenchRow(name.strip(), type == null ? "" : type.strip(), dataset.isEmpty() ? "?" : dataset,
                    number(cell(row, load)), number(cell(row, qps)), number(cell(row, p99)),
                    number(cell(row, p95)), number(cell(row, recall))));
        }
        return out;
    }

    // export/import 글 본문 → 번들 크기·소요 시간. 하나도 못 읽으면 null.
    static ExportImport exportImport(String text) {
        String t = text == null ? "" : text;
        String bundle = group(BUNDLE, t).replace(",", "");
        Long bytes = bundle.isEmpty() ? null : Long.valueOf(bundle);
        Double export = number(group(EXPORT, t));
        Double imp = number(group(IMPORT, t));
        String failedRaw = group(FAILED, t);
        Integer failed = failedRaw.isEmpty() ? null : Integer.valueOf(failedRaw);
        String indexes = group(INDEXES, t).replace("'", "").replace("\"", "").strip();
        if (bytes == null && export == null && imp == null && failed == null) {
            return null;
        }
        return new ExportImport(bytes, export, imp, failed, indexes);
    }

    // "2,525" → 2525.0, "-"·"N/A"·빈 칸 → null
    static Double number(String s) {
        if (s == null) {
            return null;
        }
        String v = s.strip().replace(",", "");
        if (v.isEmpty() || v.equals("-") || v.equalsIgnoreCase("n/a")) {
            return null;
        }
        try {
            return Double.valueOf(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // STUDY: Slack table 블록 — rows 는 [[셀, 셀, …], …] 이고 셀은 {"type":"raw_text","text":…} 이거나
    //        rich_text(요소 트리)다. rich_text 는 하위 요소의 text 를 모두 이어 붙인다.
    static List<List<String>> tableBlockRows(JsonNode blocks) {
        List<List<String>> out = new ArrayList<>();
        if (blocks == null) {
            return out;
        }
        for (JsonNode b : blocks) {
            if (!"table".equals(b.path("type").asText())) {
                continue;
            }
            for (JsonNode row : b.path("rows")) {
                List<String> cells = new ArrayList<>();
                row.forEach(c -> cells.add(cellText(c)));
                out.add(cells);
            }
            return out;
        }
        return out;
    }

    private static String cellText(JsonNode cell) {
        if (cell.has("text") && cell.path("text").isTextual()) {
            return cell.path("text").asText();
        }
        StringBuilder sb = new StringBuilder();
        collectText(cell, sb);
        return sb.toString();
    }

    private static void collectText(JsonNode node, StringBuilder sb) {
        if (node.has("text") && node.path("text").isTextual()) {
            sb.append(node.path("text").asText());
        }
        node.path("elements").forEach(e -> collectText(e, sb));
    }

    // "| a | b |" 형식의 마크다운 표. "| --- |" 구분 줄은 건너뛴다.
    static List<List<String>> markdownRows(String text) {
        List<List<String>> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String line : text.split("\n")) {
            String l = line.strip();
            if (!l.startsWith("|") || isSeparator(l)) {
                continue;
            }
            out.add(splitPipes(l));
        }
        return out;
    }

    // 코드 블록 안의 "a | b | c" 표. headerKey 가 든 줄부터 읽고, 표가 아닌 줄을 만나면 멈춘다.
    static List<List<String>> pipeRows(String text, String headerKey) {
        List<List<String>> out = new ArrayList<>();
        boolean inTable = false;
        for (String line : text.split("\n")) {
            String l = line.strip();
            if (!inTable) {
                if (l.contains(headerKey) && l.contains("|")) {
                    inTable = true;
                    out.add(splitPipes(l));
                }
                continue;
            }
            if (isSeparator(l)) {
                continue;
            }
            if (!l.contains("|")) {
                break;
            }
            out.add(splitPipes(l));
        }
        return out;
    }

    private static boolean isSeparator(String l) {
        return l.matches("[|\\-+:\\s]+") && l.contains("-");
    }

    private static List<String> splitPipes(String l) {
        String s = l;
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String c : s.split("\\|", -1)) {
            cells.add(c.strip());
        }
        return cells;
    }

    // 본문 text + section 블록의 mrkdwn. 벤치마크 답글은 text 가 "[Benchmark Result] (1 results)" 뿐이고
    // 내용은 section 블록에만 있다.
    static String allText(SlackRawMessage m) {
        StringBuilder sb = new StringBuilder(m.text() == null ? "" : m.text());
        if (m.blocks() != null) {
            for (JsonNode b : m.blocks()) {
                if ("section".equals(b.path("type").asText())) {
                    sb.append('\n').append(b.path("text").path("text").asText(""));
                }
            }
        }
        return sb.toString();
    }

    private static List<String> lower(List<String> row) {
        return row.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList();
    }

    private static int indexOf(List<String> head, String key) {
        for (int i = 0; i < head.size(); i++) {
            if (head.get(i).contains(key)) {
                return i;
            }
        }
        return -1;
    }

    private static String cell(List<String> row, int i) {
        return i >= 0 && i < row.size() ? row.get(i) : null;
    }

    private static String group(Pattern p, String text) {
        Matcher m = p.matcher(text == null ? "" : text);
        return m.find() ? m.group(1) : "";
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl);
    }
}
