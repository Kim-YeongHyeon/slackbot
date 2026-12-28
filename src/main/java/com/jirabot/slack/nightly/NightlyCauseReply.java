package com.jirabot.slack.nightly;

import com.jirabot.slack.cialert.CiReplyRenderer;
import com.jirabot.slack.nightly.NightlyCauseAnalyzer.Group;
import com.jirabot.slack.nightly.NightlyCauseAnalyzer.Pick;
import com.jirabot.slack.nightly.NightlyPrCollector.Candidates;
import com.jirabot.slack.nightly.NightlyShift.Range;
import com.jirabot.slack.nightly.NightlyShift.State;
import com.jirabot.slack.nightly.NightlyShift.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// STUDY: 원인 PR 댓글의 글자를 만든다 (v0.0.113). 모델이 쓴 글과 PR 제목은 escape 해서 <!channel> 같은
//        멘션이나 링크가 되지 않게 한다.
final class NightlyCauseReply {

    // Slack 이 권하는 글 길이(4,000자)보다 조금 작게.
    static final int MAX_CHARS = 3_800;
    private static final int MAX_NAMES = 6;
    private static final String NOISE_NOTE = "측정할 때마다 생기는 차이나 서버 상태의 영향일 수 있어요.";

    private NightlyCauseReply() {}

    /** 바뀐 값이 모두 같은 버전 사이에서 바뀐 날. */
    static String sameVersion(List<Step> steps) {
        Set<String> commits = new LinkedHashSet<>();
        steps.forEach(s -> commits.add(s.range().after().commit()));
        String commit = commits.size() == 1 ? "(`" + commits.iterator().next() + "`)" : "";
        return ":mag: 크게 바뀐 값은 모두 바로 앞 nightly와 같은 commit" + commit
                + "에서 나왔어요. 그 사이에 들어간 PR이 없어서 PR로는 설명되지 않아요. " + NOISE_NOTE;
    }

    /** groups 가 null 이면 모델이 답하지 못한 것 — 어떤 PR 이 있었는지 볼 수 있게 비교 링크만 남긴다. */
    static String render(List<Step> steps, List<Group> groups, Map<Range, Candidates> pulls) {
        StringBuilder sb = new StringBuilder();
        if (groups == null) {
            sb.append(":mag: 관련 있어 보이는 PR을 고르지 못했어요 (AI 응답 실패). 그 사이에 들어간 PR은 아래 링크에서 볼 수 있어요.\n");
        } else if (groups.isEmpty()) {
            sb.append(":mag: 크게 바뀐 값과 맞아 보이는 PR을 찾지 못했어요.\n");
        } else {
            sb.append(":mag: *관련 있어 보이는 PR* — 바뀐 시점과 PR 내용으로 추정한 것이라 확정된 원인은 아니에요\n");
        }
        section(sb, ":large_green_circle: *좋아진 것*", true, steps, groups);
        section(sb, ":red_circle: *나빠진 것*", false, steps, groups);
        String footer = footer(pulls);
        return cutLines(sb.toString().stripTrailing(), MAX_CHARS - footer.length()) + footer;
    }

    private static void section(StringBuilder sb, String title, boolean better, List<Step> steps, List<Group> groups) {
        List<Step> mine = steps.stream().filter(s -> s.change().better() == better).toList();
        if (mine.isEmpty()) {
            return;
        }
        List<Step> rest = new ArrayList<>(mine);
        StringBuilder body = new StringBuilder();
        for (Group g : groups == null ? List.<Group>of() : groups) {
            if (g.steps().get(0).change().better() == better) {
                group(body, g);
                rest.removeAll(g.steps());
            }
        }
        if (groups != null) {
            names(body, rest, State.CHANGED, "맞는 PR을 못 찾은 것", "");
        }
        names(body, rest, State.SAME, "PR로 설명되지 않는 것", " — 바로 앞 nightly와 같은 commit이에요. " + NOISE_NOTE);
        names(body, rest, State.UNKNOWN, "확인하지 못한 것", " — 버전 기록을 읽을 수 없었어요.");
        if (!body.isEmpty()) {
            sb.append(title).append('\n').append(body);
        }
    }

    private static void group(StringBuilder sb, Group g) {
        String label = g.label().isBlank() ? String.join(", ", labels(g.steps())) : text(g.label(), 80);
        sb.append("• *").append(label).append("* (")
                .append(NightlyTrendAnalyzer.day(g.steps().get(0).range().afterAt())).append("부터)\n");
        for (Pick p : g.picks()) {
            sb.append("    ◦ <").append(p.pull().url()).append("|").append(p.pull().ref().replace("#", " #"))
                    .append("> ").append(text(p.pull().title(), 100)).append(p.pull().removed() ? " (빠진 PR)" : "")
                    .append(" · 가능성 ").append(p.confidence()).append('\n');
            String why = (text(p.change(), 250) + " " + text(p.why(), 250)).strip();
            if (!why.isEmpty()) {
                sb.append("       ").append(why).append('\n');
            }
        }
    }

    private static void names(StringBuilder sb, List<Step> steps, State state, String title, String note) {
        List<String> names = labels(steps.stream().filter(s -> s.range().state() == state).toList());
        if (names.isEmpty()) {
            return;
        }
        sb.append("• ").append(title).append(": ")
                .append(String.join(", ", names.subList(0, Math.min(MAX_NAMES, names.size()))));
        if (names.size() > MAX_NAMES) {
            sb.append(" 외 ").append(names.size() - MAX_NAMES).append("개");
        }
        sb.append(note).append('\n');
    }

    // 같은 대상의 지표는 한 이름으로 묶는다. 예) "k3s-kms-decrypt FLAT latency p95·latency p99"
    static List<String> labels(List<Step> steps) {
        Map<String, List<String>> metrics = new LinkedHashMap<>();
        for (Step s : steps) {
            String subject = s.change().series().subject().replaceFirst("^벤치마크 ", "")
                    .replaceFirst(" · \\d+ vectors.*$", "").replace(" · ", " ");
            metrics.computeIfAbsent(subject, k -> new ArrayList<>())
                    .add(s.change().series().metric().replaceFirst("\\([^)]*\\)$", ""));
        }
        List<String> out = new ArrayList<>();
        metrics.forEach((subject, m) -> out.add(text(subject + " " + String.join("·", m)
                .replace("·latency ", "·"), 120)));
        return out;
    }

    private static String footer(Map<Range, Candidates> pulls) {
        StringBuilder sb = new StringBuilder();
        pulls.entrySet().stream().sorted(Comparator.comparing(e -> e.getKey().afterAt())).forEach(e -> {
            Range r = e.getKey();
            Candidates c = e.getValue();
            sb.append("\n_").append(NightlyTrendAnalyzer.day(r.beforeAt())).append(" → ")
                    .append(NightlyTrendAnalyzer.day(r.afterAt())).append(" 사이 PR ").append(c.total()).append("개");
            List<String> notes = new ArrayList<>();
            if (c.excluded() > 0) {
                notes.add("문서·테스트·CI·서브모듈 번호만 바꾼 " + c.excluded() + "개 제외");
            }
            if (c.notRead() > 0) {
                notes.add(c.notRead() + "개는 너무 많아 보지 못함");
            }
            if (!c.unreadableRepos().isEmpty()) {
                notes.add(String.join(", ", c.unreadableRepos()) + " 레포는 읽지 못함");
            }
            sb.append(notes.isEmpty() ? "" : " (" + String.join(", ", notes) + ")").append("_");
            // 같은 레포의 링크가 둘이면(server 와 commit 이 다른 밤) 앞의 것, 곧 서버 쪽만 보여 준다.
            Set<String> shown = new LinkedHashSet<>();
            for (String url : c.compareUrls()) {
                if (shown.add(repoOf(url))) {
                    sb.append(" · <").append(url).append("|").append(repoOf(url)).append(" 비교>");
                }
            }
        });
        return sb.toString();
    }

    // https://github.com/org/repo/compare/a...b → repo
    private static String repoOf(String url) {
        String head = url.replaceFirst("/compare/.*$", "");
        return head.substring(head.lastIndexOf('/') + 1);
    }

    private static String text(String s, int max) {
        String one = s == null ? "" : s.replaceAll("\\s+", " ").replace("*", "").strip();
        return CiReplyRenderer.escape(one.length() <= max ? one : one.substring(0, max - 1) + "…");
    }

    // 줄 중간에서 자르면 링크가 깨지므로 줄 단위로 자른다.
    private static String cutLines(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        int nl = s.lastIndexOf('\n', max - 2);
        return s.substring(0, Math.max(0, nl)) + "\n…";
    }
}
