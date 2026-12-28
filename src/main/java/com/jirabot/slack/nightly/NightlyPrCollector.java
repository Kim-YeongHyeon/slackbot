package com.jirabot.slack.nightly;

import com.jirabot.slack.cialert.GitHubActionsException;
import com.jirabot.slack.cialert.GitHubRepoClient;
import com.jirabot.slack.cialert.GitHubRepoClient.CommitInfo;
import com.jirabot.slack.cialert.GitHubRepoClient.Comparison;
import com.jirabot.slack.cialert.GitHubRepoClient.FileChange;
import com.jirabot.slack.cialert.GitHubRepoClient.PullInfo;
import com.jirabot.slack.nightly.NightlyShift.Range;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// STUDY: 두 밤의 버전 사이에 들어간 PR 을 모은다 (v0.0.113). GitHub compare 가 커밋 목록을 주고, squash merge 라서
//        커밋 제목 끝의 "(#번호)"가 곧 PR 번호다. envector 의 "[automated] Update HE-KMS Commit" 같은 PR 은 서브모듈
//        고정 커밋만 바꾸므로, 실제 수정이 있는 서브모듈 레포의 PR 까지 같은 방법으로 따라간다.
@Component
public class NightlyPrCollector {

    private static final Logger log = LoggerFactory.getLogger(NightlyPrCollector.class);

    // 서브모듈 경로 → 레포 (envector 의 .gitmodules). 토큰으로 읽을 수 있는 레포만 둔다.
    private static final Map<String, String> SUBMODULES = new TreeMap<>(Map.of(
            "external/evi", "evi",
            "sdk/python/external/evi", "evi",
            "external/HE-KMS", "HE-KMS"));
    // 서브모듈 안의 서브모듈: KMS 이미지는 HE-KMS 가 고정한 evi 로 빌드된다.
    private static final Map<String, Map<String, String>> NESTED = Map.of("HE-KMS", Map.of("external/evi", "evi"));

    private static final Pattern PR_NUMBER = Pattern.compile("\\(#(\\d+)\\)\\s*$");
    private static final Pattern LOW_PRIORITY_TITLE =
            Pattern.compile("^\\[?(docs?|ci|test)\\b.*", Pattern.CASE_INSENSITIVE);
    // 성능에 영향을 줄 수 없는 파일. nightly 워크플로는 측정 조건을 바꿀 수 있어 예외다.
    private static final Pattern NOISE = Pattern.compile(
            "(^|/)docs?/|\\.(md|pdf|png|svg)$|^\\.(claude|codex)/|(^|/)tests?/|_test\\.|(^|/)test_[^/]*$|\\.test\\.",
            Pattern.CASE_INSENSITIVE);

    private final GitHubRepoClient github;
    private final NightlyReportProperties props;

    public NightlyPrCollector(GitHubRepoClient github, NightlyReportProperties props) {
        this.github = github;
        this.props = props;
    }

    // ref: "envector#12", PR 번호가 없는 커밋은 "envector@abc1234".
    // scopes: 이 PR 이 들어간 쪽 — "server"(서버 이미지), "commit"(벤치마크 스크립트·배포 설정·sdk).
    // removed: 이전 밤에는 있었는데 바뀐 밤에는 빠진 PR (버전을 되돌린 경우).
    record Candidate(String ref, String title, String url, Set<String> scopes, boolean removed, String body,
                     List<FileChange> changes) {}

    // total: 찾은 PR 수, excluded: 문서·테스트·CI 만 바꿔서 뺀 수, notRead: 개수 제한으로 보지 못한 수.
    record Candidates(List<Candidate> pulls, int total, int excluded, int notRead, List<String> compareUrls,
                      List<String> unreadableRepos) {}

    /** @throws GitHubActionsException nightly 레포의 버전 비교 자체가 실패하면 */
    Candidates collect(Range range) {
        Found found = new Found();
        Set<String> expandedPaths = new LinkedHashSet<>();
        for (Map.Entry<Pair, Set<String>> e : versionPairs(range).entrySet()) {
            Pair pair = e.getKey();
            compare(props.causes().repo(), pair, e.getValue(), found);
            expandSubmodules(props.causes().repo(), SUBMODULES, pair, e.getValue(), found, expandedPaths);
        }

        // STUDY: 개수 제한에 걸리면 제목부터 문서·CI·테스트인 것이 먼저 밀려나게 한다. 정렬은 안정적이라 나머지는 머지 순서다.
        List<Entry> ordered = new ArrayList<>(found.entries.values());
        ordered.sort(Comparator.comparing(x -> LOW_PRIORITY_TITLE.matcher(x.title).matches()));
        int limit = Math.min(ordered.size(), props.causes().maxPulls());
        List<Candidate> pulls = new ArrayList<>();
        int excluded = 0;
        for (Entry entry : ordered.subList(0, limit)) {
            Candidate c = detail(entry);
            if (!c.changes().isEmpty() && c.changes().stream()
                    .allMatch(f -> isNoise(f.path()) || expandedPaths.contains(entry.repo + ":" + f.path()))) {
                excluded++;
            } else {
                pulls.add(c);
            }
        }
        return new Candidates(pulls, ordered.size() + found.truncated, excluded,
                ordered.size() - limit + found.truncated, List.copyOf(found.urls), List.copyOf(found.unreadable));
    }

    static boolean isNoise(String path) {
        if (NOISE.matcher(path).find()) {
            return true;
        }
        return path.startsWith(".github/") && !path.contains("nightly");
    }

    private record Pair(String from, String to) {}

    // commit 과 server 가 같은 두 버전 사이면 한 번만 비교한다.
    private static Map<Pair, Set<String>> versionPairs(Range r) {
        Map<Pair, Set<String>> out = new LinkedHashMap<>();
        boolean server = NightlyShift.differs(r.before().server(), r.after().server());
        boolean commit = NightlyShift.differs(r.before().commit(), r.after().commit());
        if (server) {
            out.computeIfAbsent(new Pair(r.before().server(), r.after().server()), k -> new LinkedHashSet<>())
                    .add("server");
        }
        if (commit) {
            boolean samePair = server && !NightlyShift.differs(r.before().server(), r.before().commit())
                    && !NightlyShift.differs(r.after().server(), r.after().commit());
            Pair key = samePair ? new Pair(r.before().server(), r.after().server())
                    : new Pair(r.before().commit(), r.after().commit());
            out.computeIfAbsent(key, k -> new LinkedHashSet<>()).add("commit");
        }
        return out;
    }

    // expandedPaths: PR 을 따라 들어간 서브모듈의 "레포:경로". 그 번호만 바꾼 PR 은 후보에서 뺀다.
    private void expandSubmodules(String parent, Map<String, String> submodules, Pair pair, Set<String> scopes,
                                  Found found, Set<String> expandedPaths) {
        submodules.forEach((path, repo) -> {
            try {
                Optional<String> from = github.submodulePin(parent, path, pair.from());
                Optional<String> to = github.submodulePin(parent, path, pair.to());
                if (from.isPresent() && to.isPresent() && !from.get().equals(to.get())) {
                    Pair pins = new Pair(from.get(), to.get());
                    compare(repo, pins, scopes, found);
                    expandedPaths.add(parent + ":" + path);
                    expandSubmodules(repo, NESTED.getOrDefault(repo, Map.of()), pins, scopes, found, expandedPaths);
                }
            } catch (GitHubActionsException e) {
                log.warn("nightly causes: cannot read submodule {}:{} ({}): {}", parent, path, repo, e.getMessage());
                found.unreadable.add(repo);
            }
        });
    }

    private void compare(String repo, Pair pair, Set<String> scopes, Found found) {
        Comparison forward = github.compare(repo, pair.from(), pair.to());
        found.add(repo, forward, scopes, false);
        if (forward.behindBy() > 0) {
            found.add(repo, github.compare(repo, pair.to(), pair.from()), scopes, true);
        }
    }

    // PR 하나를 못 읽어도 제목만으로 후보에 남긴다.
    private Candidate detail(Entry e) {
        if (e.number > 0) {
            try {
                PullInfo pull = github.pull(e.repo, e.number);
                List<FileChange> changes = github.pullChanges(e.repo, e.number);
                return new Candidate(e.ref, pull.title().isBlank() ? e.title : pull.title(), pull.htmlUrl(), e.scopes,
                        e.removed, pull.body() == null ? "" : pull.body(), changes);
            } catch (GitHubActionsException ex) {
                log.warn("nightly causes: cannot read {}: {}", e.ref, ex.getMessage());
            }
        }
        return new Candidate(e.ref, e.title, e.url, e.scopes, e.removed, e.message, List.of());
    }

    private static final class Entry {
        String repo;
        String ref;
        int number;
        String title;
        String message;
        String url;
        boolean removed;
        final Set<String> scopes = new LinkedHashSet<>();
    }

    private static final class Found {
        final Map<String, Entry> entries = new LinkedHashMap<>();
        final Set<String> urls = new LinkedHashSet<>();
        final Set<String> unreadable = new LinkedHashSet<>();
        int truncated;

        void add(String repo, Comparison c, Set<String> scopes, boolean removed) {
            if (!c.htmlUrl().isBlank()) {
                urls.add(c.htmlUrl());
            }
            truncated += Math.max(0, c.totalCommits() - c.commits().size());
            for (CommitInfo commit : c.commits()) {
                String title = commit.message().lines().findFirst().orElse("").strip();
                Matcher m = PR_NUMBER.matcher(title);
                int number = m.find() ? Integer.parseInt(m.group(1)) : 0;
                String ref = number > 0 ? repo + "#" + number
                        : repo + "@" + commit.sha().substring(0, Math.min(7, commit.sha().length()));
                Entry e = entries.computeIfAbsent(ref, k -> {
                    Entry n = new Entry();
                    n.repo = repo;
                    n.ref = ref;
                    n.number = number;
                    n.title = title;
                    n.message = commit.message();
                    n.url = commit.htmlUrl();
                    n.removed = removed;
                    return n;
                });
                e.scopes.addAll(scopes);
            }
        }
    }
}
