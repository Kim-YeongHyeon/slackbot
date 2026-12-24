package com.jirabot.slack.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.jirabot.slack.entity.ArtifactAssetEntity;
import com.jirabot.slack.entity.ArtifactEntity;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class ArtifactDownloadTest {

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }

    private static ArtifactAssetEntity asset(String path, byte... data) {
        return new ArtifactAssetEntity(7, path, "application/octet-stream", data);
    }

    @Test
    void withAssets_zipKeepsFolderStructure() throws IOException {
        ArtifactEntity md = new ArtifactEntity("설계", "a", "![](그림/a.png)", ArtifactEntity.MARKDOWN);

        ArtifactDownload d = ArtifactDownload.of(7, md, List.of(asset("그림/a.png", (byte) 1, (byte) 2)));

        assertThat(d.filename()).isEqualTo("설계.zip");
        assertThat(d.contentType()).isEqualTo("application/zip");
        Map<String, byte[]> files = unzip(d.body());
        assertThat(files.keySet()).containsExactly("설계.md", "그림/a.png");
        assertThat(files.get("설계.md")).isEqualTo("![](그림/a.png)".getBytes(StandardCharsets.UTF_8));
        assertThat(files.get("그림/a.png")).containsExactly(1, 2);
    }

    @Test
    void mainNameClashingWithAsset_isRenamed_assetKeepsItsPath() throws IOException {
        ArtifactEntity html = new ArtifactEntity("Page", "a", "<p>main</p>");

        ArtifactDownload d = ArtifactDownload.of(7, html, List.of(asset("page.html"), asset("page (2).html/x")));

        assertThat(unzip(d.body()).keySet()).containsExactly("Page (3).html", "page.html", "page (2).html/x");
    }

    @Test
    void baseName_isSafeForFileSystems() {
        assertThat(ArtifactDownload.baseName("a/b\\c:d*e?\"<f>|g\n", ".md", 7)).isEqualTo("a_b_c_d_e___f__g_");
        assertThat(ArtifactDownload.baseName("../../etc", ".md", 7)).isEqualTo("_.._etc");
        assertThat(ArtifactDownload.baseName("abc\u202Egnp", ".md", 7)).isEqualTo("abcgnp");
        assertThat(ArtifactDownload.baseName("notes.MD", ".md", 7)).isEqualTo("notes");
        assertThat(ArtifactDownload.baseName("...", ".md", 7)).isEqualTo("artifact-7");
        String longName = ArtifactDownload.baseName("가".repeat(199) + "😀", ".md", 7);
        assertThat(longName.getBytes(StandardCharsets.UTF_8).length).isBetween(200, 230);
    }
}
