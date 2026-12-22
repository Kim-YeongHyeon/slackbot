package com.jirabot.slack.nightly;

import static com.jirabot.slack.nightly.NightlyFixtures.OM;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.jirabot.slack.client.dto.SlackRawMessage;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ExportImport;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NightlyParserTest {

    @Test
    void recognisesTheFourNightlyPosts() {
        assertThat(NightlyParser.isResourceReport(NightlyFixtures.reportText("11", "abc12345"))).isTrue();
        assertThat(NightlyParser.isExportImport(NightlyFixtures.exportImportText("11", "abc12345", 26, 35, "x")))
                .isTrue();
        assertThat(NightlyParser.isBenchmarkPost(NightlyFixtures.benchText("k3s-client-decrypt"))).isTrue();
        assertThat(NightlyParser.isBenchmarkPost(":x: Run Failure - ci-runner@test-host")).isTrue();
    }

    @Test
    void otherAlertsAreNotNightlyPosts() {
        String sbom = ":rotating_light: *SBOM pipeline failed on main*\nrun: <https://example.invalid/actions/runs/9>";
        assertThat(NightlyParser.isResourceReport(sbom)).isFalse();
        assertThat(NightlyParser.isExportImport(sbom)).isFalse();
        assertThat(NightlyParser.isBenchmarkPost(sbom)).isFalse();
        // 본문 아래쪽에만 단어가 있으면 아니다 (첫 줄만 본다)
        assertThat(NightlyParser.isResourceReport("hello\nNightly k3s resource report")).isFalse();
        assertThat(NightlyParser.isResourceReport(null)).isFalse();
    }

    @Test
    void headerReadsRunCommitVersionsAndStatus() {
        NightlyParser.Header h = NightlyParser.header(NightlyFixtures.reportText("123456", "abc12345"));
        assertThat(h.runUrl()).isEqualTo("https://github.com/example-org/vdb/actions/runs/123456");
        assertThat(h.runId()).isEqualTo("123456");
        assertThat(h.commit()).isEqualTo("abc12345");
        assertThat(h.versions()).isEqualTo("sdk abc12345aaaa, server abc12345bbbb");
        assertThat(h.status()).isEqualTo("vdb-k3s: success");
    }

    @Test
    void headerWithoutFieldsIsEmptyNotNull() {
        NightlyParser.Header h = NightlyParser.header(":white_check_mark: *Nightly k3s export/import test passed*");
        assertThat(h.runUrl()).isEmpty();
        assertThat(h.commit()).isEmpty();
        assertThat(h.versions()).isEmpty();
        assertThat(h.status()).isEmpty();
    }

    @Test
    void headlineDropsEmojiAndBold() {
        assertThat(NightlyParser.headline(NightlyFixtures.benchText("k3s-kms-decrypt")))
                .isEqualTo("Run Success - ci-runner@test-host, k3s-kms-decrypt");
    }

    @Test
    void resourceReplyReadsTableBlockWithCommasAndDashes() {
        SlackRawMessage reply = NightlyFixtures.resourceReply("2.0", "vdb-kms",
                new String[] {"kms/kms-crypto", "1,976", "1.35", "3.22"},
                new String[] {"isolation-probe", "1", "-", "-"});

        Map.Entry<String, List<ResourceRow>> e = NightlyParser.resourceReply(reply).orElseThrow();

        assertThat(e.getKey()).isEqualTo("vdb-kms");
        assertThat(e.getValue()).containsExactly(
                new ResourceRow("kms/kms-crypto", 1976.0, 1.35, 3.22),
                new ResourceRow("isolation-probe", 1.0, null, null));
    }

    @Test
    void resourceReplyFallsBackToMarkdownTableInText() {
        String text = ":bar_chart: *Resource usage: vdb-client*\n\n"
                + "| service | memory peak (MiB) | CPU avg (cores) | CPU peak (cores) |\n"
                + "| --- | ---: | ---: | ---: |\n"
                + "| envector-compute | 164 | 2.31 | 11.68 |\n";
        SlackRawMessage reply = new SlackRawMessage("2.0", text, "B", null, "1.0", 0, OM.createArrayNode());

        assertThat(NightlyParser.resourceReply(reply).orElseThrow().getValue())
                .containsExactly(new ResourceRow("envector-compute", 164.0, 2.31, 11.68));
    }

    @Test
    void resourceColumnsAreFoundByHeaderNameNotPosition() {
        List<ResourceRow> rows = NightlyParser.resourceRows(List.of(
                List.of("CPU peak (cores)", "service", "memory peak (MiB)", "CPU avg (cores)"),
                List.of("4.0", "loki", "404", "0.21")));
        assertThat(rows).containsExactly(new ResourceRow("loki", 404.0, 0.21, 4.0));
    }

    @Test
    void oldPerPodReportAndUnknownTablesAreSkipped() {
        // 12월 중순까지 쓰던 "Resource usage per pod" 고정폭 표는 읽지 않는다
        SlackRawMessage oldFormat = new SlackRawMessage("2.0",
                ":bar_chart: *Resource usage per pod (dataset: random)*\n```\nservice pod vdb-client\n```",
                "B", null, "1.0", 0, OM.createArrayNode());
        assertThat(NightlyParser.resourceReply(oldFormat)).isEmpty();
        // 머리글에 service 가 없는 표
        assertThat(NightlyParser.resourceRows(List.of(List.of("a", "b"), List.of("1", "2")))).isEmpty();
        // 머리글만 있는 표
        assertThat(NightlyParser.resourceRows(List.of(List.of("service", "memory peak")))).isEmpty();
    }

    @Test
    void benchmarkReplyReadsEveryResultRowWithDataset() {
        SlackRawMessage reply = NightlyFixtures.benchReply("3.0", "1000000 vectors, 512D",
                "k3s-client | FLAT       | N/A   | N/A    | 3913.6210 | 30.8474  | 0.3068 | 0.2880 | 0.9919",
                "k3s-client | IVF_VCT    | 1024  | 64     | 7513.2693 | 152.2551 | 0.1586 | 0.1500 | 0.4073");

        List<BenchRow> rows = NightlyParser.benchmarkReply(reply);

        assertThat(rows).containsExactly(
                new BenchRow("k3s-client", "FLAT", "1000000 vectors, 512D", 3913.621, 30.8474, 0.3068, 0.288, 0.9919),
                new BenchRow("k3s-client", "IVF_VCT", "1000000 vectors, 512D", 7513.2693, 152.2551, 0.1586, 0.15,
                        0.4073));
        assertThat(rows.get(0).key()).isEqualTo("k3s-client · FLAT · 1000000 vectors, 512D");
    }

    @Test
    void benchmarkRepliesWithoutResultTableGiveNothing() {
        // 설정 파일·결과 JSON 첨부 답글은 본문이 비어 있다
        SlackRawMessage file = new SlackRawMessage("3.1", "", "B", null, "1.0", 0, OM.createArrayNode());
        assertThat(NightlyParser.benchmarkReply(file)).isEmpty();
        // db_label 은 있지만 qps 열이 없는 표
        ArrayNode blocks = OM.createArrayNode();
        blocks.addObject().put("type", "section").putObject("text").put("text", "```\ndb_label | recall\nx | 0.9\n```");
        assertThat(NightlyParser.benchmarkReply(new SlackRawMessage("3.2", "", "B", null, "1.0", 0, blocks))).isEmpty();
    }

    @Test
    void exportImportReadsSizesTimesAndIndexes() {
        ExportImport ei = NightlyParser.exportImport(
                NightlyFixtures.exportImportText("11", "abc12345", 26, 35, "demo_index_flat"));
        assertThat(ei).isEqualTo(new ExportImport(1_234_567L, 26.0, 35.0, 0, "demo_index_flat"));
    }

    @Test
    void exportImportWithoutNumbersIsNull() {
        assertThat(NightlyParser.exportImport(":rotating_light: *Nightly k3s export/import test failed*")).isNull();
        assertThat(NightlyParser.exportImport(null)).isNull();
    }

    @Test
    void numberHandlesCommasDashesAndGarbage() {
        assertThat(NightlyParser.number("2,525")).isEqualTo(2525.0);
        assertThat(NightlyParser.number(" 0.91 ")).isEqualTo(0.91);
        assertThat(NightlyParser.number("-")).isNull();
        assertThat(NightlyParser.number("N/A")).isNull();
        assertThat(NightlyParser.number("")).isNull();
        assertThat(NightlyParser.number("abc")).isNull();
        assertThat(NightlyParser.number(null)).isNull();
    }

    @Test
    void tableCellsInRichTextFormAreJoined() {
        ArrayNode blocks = OM.createArrayNode();
        var table = blocks.addObject().put("type", "table");
        var rows = table.putArray("rows");
        var head = rows.addArray();
        head.addObject().put("type", "raw_text").put("text", "service");
        head.addObject().put("type", "raw_text").put("text", "memory peak (MiB)");
        var row = rows.addArray();
        var rich = row.addObject().put("type", "rich_text");
        rich.putArray("elements").addObject().put("type", "rich_text_section").putArray("elements")
                .addObject().put("type", "text").put("text", "tempo");
        row.addObject().put("type", "raw_text").put("text", "1,168");

        assertThat(NightlyParser.tableBlockRows(blocks)).containsExactly(
                List.of("service", "memory peak (MiB)"), List.of("tempo", "1,168"));
    }
}
