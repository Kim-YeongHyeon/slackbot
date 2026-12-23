package com.jirabot.slack.nightly;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jirabot.slack.client.dto.SlackRawMessage;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 가상 nightly 글 (공개 저장소 — 실제 호스트·run id·채널은 쓰지 않는다). 형식은 알림 앱의 실제 글 구조를 따른다.
final class NightlyFixtures {

    static final String BOT = "BALARM01";
    static final ObjectMapper OM = new ObjectMapper();

    private NightlyFixtures() {}

    static SlackRawMessage post(String ts, String text, int replies) {
        return new SlackRawMessage(ts, text, BOT, null, null, replies, OM.createArrayNode());
    }

    static String reportText(String runId, String commit) {
        return ":white_check_mark: *Nightly k3s resource report (dataset: random) — vdb-k3s: success*\n"
                + "run: <https://github.com/example-org/vdb/actions/runs/" + runId + ">\n"
                + "commit: `" + commit + "`\n```\nversions: sdk " + commit + "aaaa, server " + commit + "bbbb\n```";
    }

    static String exportImportText(String runId, String commit, int exportSec, int importSec, String index) {
        return ":white_check_mark: *Nightly k3s export/import test passed (dataset: random)*\n"
                + "run: <https://github.com/example-org/vdb/actions/runs/" + runId + ">\n"
                + "commit: `" + commit + "`\n```\nversions: sdk " + commit + "aaaa, server " + commit + "bbbb\n"
                + "  bundle size: 1,234,567 bytes\n"
                + "✓ export complete (root_sha=0123abcd…, elapsed=" + exportSec + "s)\n"
                + "  imported_indexes=1 failed_indexes=0 audit_restored=false\n"
                + "✓ import complete (total elapsed=" + importSec + "s)\n"
                + "[search_snapshot] hits match for ['" + index + "']\n```";
    }

    static String benchText(String label) {
        return ":white_check_mark: Run Success - ci-runner@test-host, " + label;
    }

    // "Resource usage: <scenario>" 답글 — 표는 Slack table 블록 (raw_text 셀)
    static SlackRawMessage resourceReply(String ts, String scenario, String[]... rows) {
        ArrayNode blocks = OM.createArrayNode();
        ObjectNode section = blocks.addObject();
        section.put("type", "section");
        section.putObject("text").put("type", "mrkdwn").put("text", ":bar_chart: *Resource usage: " + scenario + "*");
        ObjectNode table = blocks.addObject();
        table.put("type", "table");
        ArrayNode tableRows = table.putArray("rows");
        addRow(tableRows, "service", "memory peak (MiB)", "CPU avg (cores)", "CPU peak (cores)");
        for (String[] r : rows) {
            addRow(tableRows, r);
        }
        return new SlackRawMessage(ts, ":bar_chart: *Resource usage: " + scenario + "*", BOT, null, "1.0", 0, blocks);
    }

    private static void addRow(ArrayNode rows, String... cells) {
        ArrayNode row = rows.addArray();
        for (String c : cells) {
            row.addObject().put("type", "raw_text").put("text", c);
        }
    }

    // "Benchmark Result" 답글 — 내용은 section 블록에만 있다
    static SlackRawMessage benchReply(String ts, String dataset, String... resultRows) {
        ArrayNode blocks = OM.createArrayNode();
        blocks.addObject().put("type", "header").putObject("text").put("type", "plain_text")
                .put("text", "Benchmark Result");
        section(blocks, "*Configs*\n- Run by: `ci-runner@test-host`\n- Dataset: " + dataset + "\n- Concurrency: 8, 16");
        StringBuilder table = new StringBuilder("*Results*\n```\n")
                .append("db_label   | Index Type | nlist | nprobe | load_dur | qps     | latency(p99) | latency(p95) | recall\n")
                .append("-----------+------------+-------+--------+----------+---------+--------------+--------------+-------\n");
        for (String r : resultRows) {
            table.append(r).append('\n');
        }
        section(blocks, table.append("```").toString());
        return new SlackRawMessage(ts, "[Benchmark Result] (1 results)", BOT, null, "1.0", 0, blocks);
    }

    private static void section(ArrayNode blocks, String text) {
        blocks.addObject().put("type", "section").putObject("text").put("type", "mrkdwn").put("text", text);
    }

    // ---- NightlyRun 직접 생성 (Trend·Service 테스트용) ----

    static NightlyRun run(Instant at, String commit, List<BenchRow> bench, ExportImport ei,
                          Map<String, List<ResourceRow>> resources) {
        return new NightlyRun(at.getEpochSecond() + ".000100", !resources.isEmpty(), at, "https://example.invalid/runs/1", commit,
                "sdk " + commit + ", server " + commit, "vdb-k3s: success", List.of(benchText("k3s-client")),
                bench, ei, resources);
    }

    static BenchRow bench(double qps, double p95) {
        return new BenchRow("k3s-client", "FLAT", "10000 vectors, 512D", 60.0, qps, p95 * 1.1, p95, 0.99);
    }

    static Map<String, List<ResourceRow>> resources(double kmsCpuAvg, double kmsMem) {
        Map<String, List<ResourceRow>> m = new LinkedHashMap<>();
        m.put("vdb-kms", List.of(
                new ResourceRow("kms/kms", kmsMem, kmsCpuAvg, kmsCpuAvg * 3),
                new ResourceRow("config-reloader", 11.0, 0.0, 0.0)));
        return m;
    }
}
