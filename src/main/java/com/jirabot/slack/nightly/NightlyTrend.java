package com.jirabot.slack.nightly;

import com.jirabot.slack.nightly.NightlyReportProperties.Thresholds;
import com.jirabot.slack.nightly.NightlyRun.BenchRow;
import com.jirabot.slack.nightly.NightlyRun.ResourceRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

// STUDY: 변화량은 Java 가 계산하고 모델은 설명만 한다 (v0.0.110). LLM 에 숫자 비교를 맡기면 퍼센트를 틀리게
//        쓰는 일이 생기므로, 직전 값·중앙값·변화율·연속 증감을 여기서 정해서 넘긴다.
//        기준값은 이전 nightly 들의 중앙값이다 — 하루 튄 값 하나에 기준이 끌려가지 않는다.
final class NightlyTrend {

    private NightlyTrend() {}

    enum Area {
        SPEED("속도"), CPU("CPU"), MEMORY("메모리"), QUALITY("정확도");

        final String label;

        Area(String label) {
            this.label = label;
        }
    }

    record Point(Instant at, double value) {}

    record Series(Area area, String subject, String metric, boolean higherIsBetter, List<Point> points) {
        double latest() {
            return points.get(points.size() - 1).value();
        }

        List<Point> earlier() {
            return points.subList(0, points.size() - 1);
        }
    }

    // previous·baseline·pct 는 비교할 이전 값이 없으면 null.
    record Change(Series series, Double previous, Double baseline, Double pctVsPrevious, Double pctVsBaseline,
                  boolean significant, boolean better, int streak) {
        double latest() {
            return series.latest();
        }
    }

    // comparable: 최신과 같은 조건(데이터셋)인 이전 nightly 들. otherConditions: 기간 안에 있던 다른 조건들.
    record Result(NightlyRun latest, String condition, List<NightlyRun> comparable, Set<String> otherConditions,
                  List<Change> changes) {
        List<Change> significant() {
            return changes.stream().filter(Change::significant).toList();
        }
    }

    /** runs 는 오래된 순, 마지막이 최신 nightly. */
    static Result analyze(List<NightlyRun> runs, Thresholds t) {
        if (runs.isEmpty()) {
            throw new IllegalArgumentException("no nightly runs");
        }
        NightlyRun latest = runs.get(runs.size() - 1);
        String condition = latest.condition();
        List<NightlyRun> comparable = new ArrayList<>();
        Set<String> others = new LinkedHashSet<>();
        for (NightlyRun r : runs.subList(0, runs.size() - 1)) {
            if (r.condition().equals(condition)) {
                comparable.add(r);
            } else {
                others.add(r.condition());
            }
        }
        List<NightlyRun> series = new ArrayList<>(comparable);
        series.add(latest);

        List<Change> changes = new ArrayList<>();
        for (Series s : buildSeries(series, latest, t)) {
            changes.add(change(s, t));
        }
        return new Result(latest, condition, comparable, others, changes);
    }

    private static List<Series> buildSeries(List<NightlyRun> runs, NightlyRun latest, Thresholds t) {
        List<Series> out = new ArrayList<>();
        Set<String> benchKeys = new LinkedHashSet<>();
        latest.bench().forEach(b -> benchKeys.add(b.key()));
        for (String key : benchKeys) {
            String subject = "벤치마크 " + key;
            add(out, runs, Area.SPEED, subject, "QPS", true, r -> bench(r, key, BenchRow::qps));
            add(out, runs, Area.SPEED, subject, "latency p95", false, r -> bench(r, key, BenchRow::p95));
            add(out, runs, Area.SPEED, subject, "latency p99", false, r -> bench(r, key, BenchRow::p99));
            // 적재 단계가 없는 벤치마크(kms-decrypt)는 load_dur 가 늘 0 이다 — 지표가 아니므로 뺀다 (v0.0.111).
            addIf(out, runs, Area.SPEED, subject, "load_dur", r -> bench(r, key, BenchRow::loadDur), Double.MIN_VALUE);
            add(out, runs, Area.QUALITY, subject, "recall", true, r -> bench(r, key, BenchRow::recall));
        }
        if (latest.exportImport() != null) {
            add(out, runs, Area.SPEED, "export/import", "export 소요(s)", false,
                    r -> r.exportImport() == null ? null : r.exportImport().exportSec());
            add(out, runs, Area.SPEED, "export/import", "import 소요(s)", false,
                    r -> r.exportImport() == null ? null : r.exportImport().importSec());
        }
        for (Map.Entry<String, List<ResourceRow>> e : latest.resources().entrySet()) {
            String scenario = e.getKey();
            for (ResourceRow row : e.getValue()) {
                String subject = scenario + " · " + row.service();
                String svc = row.service();
                // 항상 작은 값(유휴 사이드카 등)은 기준을 넘을 수 없으니 빼서 모델 입력을 줄인다.
                addIf(out, runs, Area.MEMORY, subject, "memory peak(MiB)",
                        r -> resource(r, scenario, svc, ResourceRow::memPeakMib), t.memMinMib());
                addIf(out, runs, Area.CPU, subject, "CPU avg(cores)",
                        r -> resource(r, scenario, svc, ResourceRow::cpuAvg), t.cpuMinCores());
                addIf(out, runs, Area.CPU, subject, "CPU peak(cores)",
                        r -> resource(r, scenario, svc, ResourceRow::cpuPeak), t.cpuMinCores());
            }
        }
        return out;
    }

    private static void add(List<Series> out, List<NightlyRun> runs, Area area, String subject, String metric,
                            boolean higherIsBetter, Function<NightlyRun, Double> value) {
        List<Point> points = points(runs, value);
        if (points != null) {
            out.add(new Series(area, subject, metric, higherIsBetter, points));
        }
    }

    // 낮을수록 좋은 지표용. 모든 값이 floor 미만이면 뺀다.
    private static void addIf(List<Series> out, List<NightlyRun> runs, Area area, String subject, String metric,
                              Function<NightlyRun, Double> value, double floor) {
        List<Point> points = points(runs, value);
        if (points != null && points.stream().anyMatch(p -> p.value() >= floor)) {
            out.add(new Series(area, subject, metric, false, points));
        }
    }

    // 최신 값이 없으면 null (그 지표는 비교하지 않는다). 이전 밤에 값이 없으면 그 점만 빠진다.
    private static List<Point> points(List<NightlyRun> runs, Function<NightlyRun, Double> value) {
        Double latest = value.apply(runs.get(runs.size() - 1));
        if (latest == null) {
            return null;
        }
        List<Point> points = new ArrayList<>();
        for (NightlyRun r : runs) {
            Double v = value.apply(r);
            if (v != null) {
                points.add(new Point(r.at(), v));
            }
        }
        return points;
    }

    private static Double bench(NightlyRun r, String key, Function<BenchRow, Double> f) {
        for (BenchRow b : r.bench()) {
            if (b.key().equals(key)) {
                return f.apply(b);
            }
        }
        return null;
    }

    private static Double resource(NightlyRun r, String scenario, String service, Function<ResourceRow, Double> f) {
        for (ResourceRow row : r.resources().getOrDefault(scenario, List.of())) {
            if (row.service().equals(service)) {
                return f.apply(row);
            }
        }
        return null;
    }

    static Change change(Series s, Thresholds t) {
        List<Point> earlier = s.earlier();
        double latest = s.latest();
        if (earlier.isEmpty()) {
            return new Change(s, null, null, null, null, false, false, 0);
        }
        double previous = earlier.get(earlier.size() - 1).value();
        double baseline = median(earlier.stream().map(Point::value).toList());
        Double pctBase = pct(latest, baseline);
        double diff = latest - baseline;
        boolean significant = switch (s.area()) {
            case SPEED -> exceeds(pctBase, t.speedPct());
            case CPU -> exceeds(pctBase, t.cpuPct()) && Math.abs(diff) >= t.cpuMinCores();
            case MEMORY -> exceeds(pctBase, t.memPct()) && Math.abs(diff) >= t.memMinMib();
            case QUALITY -> Math.abs(diff) >= t.recallAbs();
        };
        boolean better = s.higherIsBetter() ? latest > baseline : latest < baseline;
        return new Change(s, previous, baseline, pct(latest, previous), pctBase, significant, better,
                streak(s.points()));
    }

    // 기준이 0 이면 변화율을 정할 수 없다 (null = 무한대로 보고, 절대 차이 기준만 남는다).
    static Double pct(double latest, double base) {
        if (base == 0) {
            return latest == 0 ? 0.0 : null;
        }
        return (latest - base) / Math.abs(base) * 100.0;
    }

    private static boolean exceeds(Double pct, double threshold) {
        return pct == null || Math.abs(pct) >= threshold;
    }

    static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    // 끝에서부터 같은 방향으로 연속 몇 번 움직였는지. +3 = 3번 연속 증가, -2 = 2번 연속 감소, 0 = 직전과 같거나 점 1개.
    static int streak(List<Point> points) {
        int streak = 0;
        for (int i = points.size() - 1; i > 0; i--) {
            int dir = Double.compare(points.get(i).value(), points.get(i - 1).value());
            if (dir == 0 || (streak != 0 && Integer.signum(streak) != dir)) {
                break;
            }
            streak += dir;
        }
        return streak;
    }

    // ---- 사람이 읽는 문자열 (모델 입력·AI 실패 시 대체 문구 공용) ----

    static String fmt(double v) {
        double a = Math.abs(v);
        if (a >= 100) {
            return String.format(Locale.ROOT, "%,.0f", v);
        }
        if (a >= 10) {
            return String.format(Locale.ROOT, "%.1f", v);
        }
        if (a >= 1) {
            return String.format(Locale.ROOT, "%.2f", v);
        }
        // 1 미만은 latency(0.0515)·CPU(0.91) 가 섞여 있다 — 소수 4자리에서 반올림하고 뒤의 0 은 지운다.
        return new BigDecimal(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    static String fmtPct(Double pct) {
        if (pct == null) {
            return "새로 생김(기준 0)";
        }
        return String.format(Locale.ROOT, "%+.1f%%", pct);
    }

    // 예) "+22.4% 나빠짐" — 방향(좋아짐/나빠짐)은 지표마다 다르다 (QPS 는 높을수록, 나머지는 낮을수록 좋음).
    static String verdict(Change c) {
        return fmtPct(c.pctVsBaseline()) + " " + (c.better() ? "좋아짐" : "나빠짐");
    }

    static Map<Area, List<Change>> byArea(List<Change> changes) {
        Map<Area, List<Change>> out = new LinkedHashMap<>();
        for (Area a : Area.values()) {
            List<Change> list = changes.stream().filter(c -> c.series().area() == a).toList();
            if (!list.isEmpty()) {
                out.put(a, list);
            }
        }
        return out;
    }
}
