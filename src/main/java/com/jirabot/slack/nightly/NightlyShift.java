package com.jirabot.slack.nightly;

import com.jirabot.slack.nightly.NightlyTrend.Change;
import com.jirabot.slack.nightly.NightlyTrend.Point;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// STUDY: "언제 바뀌었고, 그때 버전도 바뀌었나"를 정한다 (v0.0.113). 순수 함수만 둔다.
//        같은 commit 으로 돈 두 밤 사이의 변화에는 PR 을 붙일 수 없다 — 모델에게 물으면 그럴듯한 PR 을 골라 버리므로
//        이 판단은 Java 가 먼저 하고, 버전이 실제로 바뀐 경우만 PR 을 찾는다.
final class NightlyShift {

    private static final Pattern SDK = Pattern.compile("sdk\\s+([0-9a-fA-F]{7,40})");
    private static final Pattern SERVER = Pattern.compile("server\\s+([0-9a-fA-F]{7,40})");

    private NightlyShift() {}

    // commit: nightly 를 돌린 커밋(벤치마크 스크립트·배포 설정·sdk). server: 서버 이미지의 커밋 — 둘은 다를 수 있다.
    // 읽을 수 없으면 "".
    record Versions(String commit, String server) {
        static Versions of(NightlyRun run) {
            String commit = run.commit() == null || run.commit().isBlank() ? find(SDK, run.versions()) : run.commit();
            return new Versions(commit, find(SERVER, run.versions()));
        }
    }

    enum State { SAME, CHANGED, UNKNOWN }

    // 바뀌기 직전 밤과 바뀐 밤.
    record Range(Instant beforeAt, Instant afterAt, Versions before, Versions after) {
        State state() {
            if (differs(before.commit(), after.commit()) || differs(before.server(), after.server())) {
                return State.CHANGED;
            }
            boolean blank = before.commit().isEmpty() || after.commit().isEmpty()
                    || before.server().isEmpty() || after.server().isEmpty();
            return blank ? State.UNKNOWN : State.SAME;
        }
    }

    record Step(Change change, Range range) {}

    /** 기준을 넘은 변화마다 바뀐 시점을 찾는다. 순서는 significant() 그대로다. */
    static List<Step> steps(NightlyTrend.Result result) {
        Map<Instant, NightlyRun> runs = new HashMap<>();
        result.comparable().forEach(r -> runs.put(r.at(), r));
        runs.put(result.latest().at(), result.latest());
        List<Step> out = new ArrayList<>();
        for (Change c : result.significant()) {
            List<Point> points = c.series().points();
            int first = firstShifted(points, c.baseline());
            NightlyRun before = runs.get(points.get(first - 1).at());
            NightlyRun after = runs.get(points.get(first).at());
            out.add(new Step(c, new Range(before.at(), after.at(), Versions.of(before), Versions.of(after))));
        }
        return out;
    }

    // STUDY: 최신 밤에서 거꾸로 보며, 값이 "기준값과 최신 값의 중간"보다 최신 쪽에 있는 동안 계속 거슬러 간다.
    //        하루 튀었다가 돌아온 밤에서 멈추므로, 지금 수준이 끊기지 않고 이어진 첫 밤이 나온다.
    //        기준값은 이전 밤들의 중앙값이라, 이전 밤 중 적어도 하나는 중간선의 반대쪽에 있다 → 결과는 늘 1 이상이다.
    static int firstShifted(List<Point> points, double baseline) {
        int last = points.size() - 1;
        double latest = points.get(last).value();
        double middle = (baseline + latest) / 2;
        int first = last;
        while (first > 1 && onLatestSide(points.get(first - 1).value(), middle, latest)) {
            first--;
        }
        // 이틀에 걸쳐 바뀌었으면(49 → 35 → 31) 중간선을 넘은 밤이 아니라 더 크게 움직인 앞의 밤을 고른다.
        while (first > 1 && biggerMoveBefore(points, first)) {
            first--;
        }
        return first;
    }

    private static boolean biggerMoveBefore(List<Point> points, int i) {
        double move = points.get(i).value() - points.get(i - 1).value();
        double earlier = points.get(i - 1).value() - points.get(i - 2).value();
        return Math.signum(earlier) == Math.signum(move) && Math.abs(earlier) > Math.abs(move);
    }

    private static boolean onLatestSide(double value, double middle, double latest) {
        return latest > middle ? value > middle : value < middle;
    }

    // 짧은 sha(8자)와 긴 sha(12자)가 섞여 있어 앞부분으로 비교한다. 한쪽을 모르면 "다르다"고 하지 않는다.
    static boolean differs(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        String x = a.toLowerCase();
        String y = b.toLowerCase();
        return !x.startsWith(y) && !y.startsWith(x);
    }

    private static String find(Pattern p, String text) {
        Matcher m = p.matcher(text == null ? "" : text);
        return m.find() ? m.group(1) : "";
    }
}
