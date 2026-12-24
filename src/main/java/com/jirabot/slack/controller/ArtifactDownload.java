package com.jirabot.slack.controller;

import com.jirabot.slack.entity.ArtifactAssetEntity;
import com.jirabot.slack.entity.ArtifactEntity;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

// 내려받을 파일 만들기 (v0.0.112) — 올린 원본 그대로. 자산이 있으면 본문과 폴더 구조를 zip 하나로 묶는다.
record ArtifactDownload(String filename, String contentType, byte[] body) {

    // 파일 시스템의 이름 한도(255바이트)에서 확장자와 " (2)" 자리를 뺀 값
    private static final int MAX_NAME_BYTES = 230;

    static ArtifactDownload of(long id, ArtifactEntity artifact, List<ArtifactAssetEntity> assets) throws IOException {
        String ext = artifact.isMarkdown() ? ".md" : ".html";
        String base = baseName(artifact.getTitle(), ext, id);
        byte[] source = artifact.getHtml().getBytes(StandardCharsets.UTF_8);
        if (assets.isEmpty()) {
            return new ArtifactDownload(base + ext,
                    (artifact.isMarkdown() ? "text/markdown" : "text/html") + ";charset=UTF-8", source);
        }
        String main = base + ext;
        for (int i = 2; collides(main, assets); i++) {
            main = base + " (" + i + ")" + ext;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // STUDY: ZipOutputStream 은 이름을 UTF-8 로 쓰고 그 표시(EFS 플래그)를 남긴다 — 한글 이름이 깨지지 않는다.
        //        자산 경로는 올릴 때 normalizeAssetPath 가 "..", 절대 경로를 막아 두어 zip-slip 이 생기지 않는다.
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, main, source);
            for (ArtifactAssetEntity asset : assets) {
                put(zip, asset.getPath(), asset.getData());
            }
        }
        return new ArtifactDownload(base + ".zip", "application/zip", out.toByteArray());
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    // macOS·Windows 는 대소문자를 구분하지 않으므로 무시하고 비교. 같은 이름의 폴더도 겹침이다.
    private static boolean collides(String name, List<ArtifactAssetEntity> assets) {
        String n = name.toLowerCase(Locale.ROOT);
        return assets.stream().map(a -> a.getPath().toLowerCase(Locale.ROOT))
                .anyMatch(p -> p.equals(n) || p.startsWith(n + "/"));
    }

    // 제목 → 확장자 없는 파일명. 못 쓰는 글자는 "_", 보이지 않는 서식 문자(글자 방향 뒤집기 등)는 뺀다.
    static String baseName(String title, String ext, long id) {
        String name = title.replaceAll("\\p{Cf}", "").replaceAll("[\\\\/:*?\"<>|\\p{Cc}]", "_").strip();
        if (name.toLowerCase(Locale.ROOT).endsWith(ext)) {
            name = name.substring(0, name.length() - ext.length());
        }
        while (name.getBytes(StandardCharsets.UTF_8).length > MAX_NAME_BYTES) {
            name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
        }
        name = name.replaceAll("^[.\\s]+|[.\\s]+$", "");
        return name.isEmpty() ? "artifact-" + id : name;
    }
}
