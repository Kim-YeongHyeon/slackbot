package com.jirabot.slack.nightly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jirabot.slack.cialert.GitHubActionsException;
import com.jirabot.slack.cialert.GitHubRepoClient;
import com.jirabot.slack.cialert.GitHubRepoClient.CommitInfo;
import com.jirabot.slack.cialert.GitHubRepoClient.Comparison;
import com.jirabot.slack.cialert.GitHubRepoClient.FileChange;
import com.jirabot.slack.cialert.GitHubRepoClient.PullInfo;
import com.jirabot.slack.nightly.NightlyPrCollector.Candidate;
import com.jirabot.slack.nightly.NightlyPrCollector.Candidates;
import com.jirabot.slack.nightly.NightlyReportProperties.Causes;
import com.jirabot.slack.nightly.NightlyShift.Range;
import com.jirabot.slack.nightly.NightlyShift.Versions;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// PR 번호·커밋·제목은 모두 가상이다 (공개 저장소).
class NightlyPrCollectorTest {

    private static final String A = "aaaaaaa1";
    private static final String B = "bbbbbbb2";

    private GitHubRepoClient github;

    @BeforeEach
    void setUp() {
        github = mock(GitHubRepoClient.class);
        when(github.submodulePin(anyString(), anyString(), anyString())).thenReturn(Optional.of("pin"));
    }

    private NightlyPrCollector collector(int maxPulls) {
        return new NightlyPrCollector(github, new NightlyReportProperties(true, "C", List.of("B"), null, null, null,
                null, null, null, null, new Causes(true, "vdb", maxPulls, null, null)));
    }

    private static Range range(Versions before, Versions after) {
        return new Range(NightlyShiftTest.day(0), NightlyShiftTest.day(1), before, after);
    }

    private static Range both(String from, String to) {
        return range(new Versions(from, from + "ffff"), new Versions(to, to + "ffff"));
    }

    private static Comparison cmp(int behind, String... titles) {
        List<CommitInfo> commits = Arrays.stream(titles)
                .map(t -> new CommitInfo("c0ffee1234", t, "https://example.invalid/c")).toList();
        return new Comparison("https://example.invalid/org/vdb/compare/x...y", titles.length, behind, commits);
    }

    private void pull(String repo, int n, String... paths) {
        when(github.pull(repo, n)).thenReturn(new PullInfo(n, "PR " + n, "본문 " + n,
                "https://example.invalid/" + repo + "/" + n, "h", true, "m"));
        when(github.pullChanges(repo, n)).thenReturn(
                Arrays.stream(paths).map(p -> new FileChange(p, 1, 1, "@@ " + p)).toList());
    }

    @Test
    void sameCommitAndServerRangeIsComparedOnce() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "perf: x (#1)\n\n(#99)"));
        pull("vdb", 1, "services/search.go");

        Candidates c = collector(40).collect(both(A, B));

        verify(github, times(1)).compare(anyString(), anyString(), anyString());
        assertThat(c.pulls()).singleElement().satisfies(p -> {
            assertThat(p.ref()).isEqualTo("vdb#1");
            assertThat(p.scopes()).containsExactly("server", "commit");
            assertThat(p.removed()).isFalse();
        });
    }

    @Test
    void differentServerAndCommitAreComparedSeparatelyAndMerged() {
        when(github.compare("vdb", "ccccccc3", B)).thenReturn(cmp(0, "a (#1)", "b (#2)"));
        when(github.compare("vdb", A, B)).thenReturn(cmp(0, "b (#2)"));
        pull("vdb", 1, "a.go");
        pull("vdb", 2, "b.go");

        Candidates c = collector(40).collect(range(new Versions(A, "ccccccc3"), new Versions(B, B)));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("vdb#1", "vdb#2");
        assertThat(c.pulls().get(0).scopes()).containsExactly("server");
        assertThat(c.pulls().get(1).scopes()).containsExactly("server", "commit");
        assertThat(c.total()).isEqualTo(2);
    }

    @Test
    void submoduleBumpIsReplacedByThePullsInside() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "automated change (#5)"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(A + "ffff"))).thenReturn(Optional.of("old"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(B + "ffff"))).thenReturn(Optional.of("new"));
        when(github.compare("HE-KMS", "old", "new")).thenReturn(cmp(0, "faster (#6)"));
        pull("vdb", 5, "external/HE-KMS");
        pull("HE-KMS", 6, "crypto/unwrap.go");

        Candidates c = collector(40).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("HE-KMS#6");
        assertThat(c.excluded()).isEqualTo(1);
        assertThat(c.total()).isEqualTo(2);
    }

    @Test
    void submoduleInsideASubmoduleIsFollowed() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "automated change (#5)"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(A + "ffff"))).thenReturn(Optional.of("old"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(B + "ffff"))).thenReturn(Optional.of("new"));
        when(github.compare("HE-KMS", "old", "new")).thenReturn(cmp(0, "automated evi (#6)"));
        when(github.submodulePin("HE-KMS", "external/evi", "old")).thenReturn(Optional.of("e1"));
        when(github.submodulePin("HE-KMS", "external/evi", "new")).thenReturn(Optional.of("e2"));
        when(github.compare("evi", "e1", "e2")).thenReturn(cmp(0, "faster decrypt (#7)"));
        pull("vdb", 5, "external/HE-KMS");
        pull("HE-KMS", 6, "external/evi");
        pull("evi", 7, "src/decrypt.cpp");

        Candidates c = collector(40).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("evi#7");
        assertThat(c.excluded()).isEqualTo(2);
    }

    @Test
    void unreadableSubmoduleKeepsTheBumpAndIsReported() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "automated change (#5)"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(A + "ffff"))).thenReturn(Optional.of("old"));
        when(github.submodulePin(eq("vdb"), eq("external/HE-KMS"), eq(B + "ffff"))).thenReturn(Optional.of("new"));
        when(github.compare("HE-KMS", "old", "new")).thenThrow(new GitHubActionsException(404, "HTTP 404"));
        pull("vdb", 5, "external/HE-KMS");

        Candidates c = collector(40).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("vdb#5");
        assertThat(c.unreadableRepos()).containsExactly("HE-KMS");
    }

    @Test
    void rolledBackVersionListsRemovedPulls() {
        when(github.compare("vdb", A + "ffff", B + "ffff")).thenReturn(cmp(1));
        when(github.compare("vdb", B + "ffff", A + "ffff")).thenReturn(cmp(0, "x (#1)"));
        pull("vdb", 1, "a.go");

        assertThat(collector(40).collect(both(A, B)).pulls()).singleElement()
                .satisfies(p -> assertThat(p.removed()).isTrue());
    }

    @Test
    void docsTestsAndCiOnlyPullsAreExcludedButNightlyWorkflowStays() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "a (#1)", "b (#2)", "c (#3)"));
        pull("vdb", 1, "docs/a.go", "README.md", "x/y_test.go", ".github/workflows/pr.yaml");
        pull("vdb", 2, ".github/workflows/nightly-k3s.yaml");
        pull("vdb", 3, "README.md", "a.go");

        Candidates c = collector(40).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("vdb#2", "vdb#3");
        assertThat(c.excluded()).isEqualTo(1);
    }

    @Test
    void noiseCoversTestsButNotLookalikes() {
        assertThat(List.of("scripts/test_report.py", "deploy/tests/a.yaml", "docs/x.yaml", "ui/a.test.tsx"))
                .allMatch(NightlyPrCollector::isNoise);
        assertThat(List.of("services/latest.go", "scripts/start_k8s.sh", "contest/a.go", "helm/values.yaml"))
                .noneMatch(NightlyPrCollector::isNoise);
    }

    @Test
    void commitWithoutNumberAndUnreadablePullStayAsTitles() {
        when(github.compare(eq("vdb"), anyString(), anyString())).thenReturn(cmp(0, "direct push", "gone (#8)"));
        when(github.pull("vdb", 8)).thenThrow(new GitHubActionsException(404, "HTTP 404"));

        Candidates c = collector(40).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("vdb@c0ffee1", "vdb#8");
        assertThat(c.pulls()).extracting(Candidate::title).containsExactly("direct push", "gone (#8)");
        assertThat(c.pulls()).allMatch(p -> p.url().equals("https://example.invalid/c"));
    }

    @Test
    void limitDropsDocsTitlesFirstAndCountsTheRest() {
        Comparison four = cmp(0, "docs: a (#1)", "b (#2)", "c (#3)");
        when(github.compare(eq("vdb"), anyString(), anyString()))
                .thenReturn(new Comparison(four.htmlUrl(), 10, 0, four.commits()));
        pull("vdb", 2, "b.go");
        pull("vdb", 3, "c.go");

        Candidates c = collector(2).collect(both(A, B));

        assertThat(c.pulls()).extracting(Candidate::ref).containsExactly("vdb#2", "vdb#3");
        assertThat(c.total()).isEqualTo(10);
        assertThat(c.notRead()).isEqualTo(8);
        verify(github, never()).pull("vdb", 1);
    }

    @Test
    void mainComparisonFailureIsThrown() {
        when(github.compare(any(), any(), any())).thenThrow(new GitHubActionsException(401, "HTTP 401"));
        assertThatThrownBy(() -> collector(40).collect(both(A, B))).isInstanceOf(GitHubActionsException.class);
        verify(github, never()).pull(anyString(), anyInt());
    }
}
