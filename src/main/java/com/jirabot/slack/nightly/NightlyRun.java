package com.jirabot.slack.nightly;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

// STUDY: 하룻밤 nightly 한 번의 파싱 결과 (v0.0.110). 그 run 의 마지막 글을 기준으로 같은 밤의
//        벤치마크·export/import 결과를 묶는다. 값이 없으면(표의 "-", 글 없음) null 이다.
public record NightlyRun(
        // 이 run 을 대표하는 글: resource report, 그 글이 없으면 export/import (v0.0.111)
        String postTs,
        boolean hasReport,
        Instant at,
        String runUrl,
        String commit,
        String versions,
        // 머리줄의 "vdb-k3s: success" 같은 결과 (없으면 "")
        String status,
        List<String> benchHeadlines,
        List<BenchRow> bench,
        ExportImport exportImport,
        // 시나리오(vdb-client, vdb-kms, export-import …) → 서비스별 자원 사용량. 순서 유지(LinkedHashMap)
        Map<String, List<ResourceRow>> resources
) {
    // 벤치마크 결과 표의 한 줄. dataset 은 "10000 vectors, 512D" 처럼 Configs 의 Dataset 값.
    public record BenchRow(String label, String indexType, String dataset, Double loadDur, Double qps,
                           Double p99, Double p95, Double recall) {
        public String key() {
            return label + " · " + indexType + " · " + dataset;
        }
    }

    public record ResourceRow(String service, Double memPeakMib, Double cpuAvg, Double cpuPeak) {}

    // indexes 는 "[search_snapshot] hits match for [...]" 의 인덱스 목록 (데이터셋 크기를 드러낸다).
    public record ExportImport(Long bundleBytes, Double exportSec, Double importSec, Integer failedIndexes,
                               String indexes) {}

    public boolean hasData() {
        return !bench.isEmpty() || exportImport != null || !resources.isEmpty();
    }

    // STUDY: 비교 조건 — 데이터셋 크기가 다른 밤끼리는 속도·자원 비교가 의미 없다 (1M vectors vs 10k vectors).
    //        벤치마크의 Dataset 값을 우선 쓰고, 없으면 export/import 인덱스 목록, 둘 다 없으면 "unknown".
    public String condition() {
        TreeSet<String> datasets = new TreeSet<>();
        bench.forEach(b -> datasets.add(b.dataset()));
        if (!datasets.isEmpty()) {
            return String.join(" + ", datasets);
        }
        if (exportImport != null && exportImport.indexes() != null && !exportImport.indexes().isBlank()) {
            return exportImport.indexes();
        }
        return "unknown";
    }
}
