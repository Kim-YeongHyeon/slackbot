package com.jirabot.slack.nightly;

import com.jirabot.slack.nightly.NightlyCauseAnalyzer.Group;
import com.jirabot.slack.nightly.NightlyPrCollector.Candidates;
import com.jirabot.slack.nightly.NightlyShift.Range;
import com.jirabot.slack.nightly.NightlyShift.State;
import com.jirabot.slack.nightly.NightlyShift.Step;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// STUDY: 리포트 댓글 한 건을 만드는 순서 (v0.0.113): 바뀐 시점(NightlyShift) → 그 사이 PR(NightlyPrCollector)
//        → 고르기(NightlyCauseAnalyzer) → 글(NightlyCauseReply). 앞 단계에서 답이 정해지면 뒤 단계는 부르지 않는다.
@Component
public class NightlyCauseFinder {

    private static final Logger log = LoggerFactory.getLogger(NightlyCauseFinder.class);
    static final String FAILED = ":mag: 성능 변화와 관련 있는 PR을 확인하지 못했어요 (GitHub 조회 실패).";

    private final NightlyReportProperties props;
    private final NightlyPrCollector collector;
    private final NightlyCauseAnalyzer analyzer;

    public NightlyCauseFinder(NightlyReportProperties props, NightlyPrCollector collector,
                              NightlyCauseAnalyzer analyzer) {
        this.props = props;
        this.collector = collector;
        this.analyzer = analyzer;
    }

    /** 리포트 글에 달 댓글. 꺼져 있거나 크게 바뀐 값이 없으면 empty. 예외를 던지지 않는다. */
    public Optional<String> reply(NightlyTrend.Result result) {
        if (!props.causes().enabled() || result.significant().isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(build(result));
        } catch (RuntimeException e) {
            log.error("nightly causes failed", e);
            return Optional.of(FAILED);
        }
    }

    private String build(NightlyTrend.Result result) {
        List<Step> steps = NightlyShift.steps(result);
        if (steps.stream().allMatch(s -> s.range().state() == State.SAME)) {
            return NightlyCauseReply.sameVersion(steps);
        }
        Map<Range, Candidates> pulls = new LinkedHashMap<>();
        for (Step s : steps) {
            if (s.range().state() == State.CHANGED) {
                pulls.computeIfAbsent(s.range(), collector::collect);
            }
        }
        List<Step> open = steps.stream()
                .filter(s -> pulls.containsKey(s.range()) && !pulls.get(s.range()).pulls().isEmpty()).toList();
        Optional<List<Group>> groups = open.isEmpty() ? Optional.of(List.of()) : analyzer.find(open, pulls);
        log.info("nightly causes: {} changes, {} ranges with new versions, {} groups with PRs", steps.size(),
                pulls.size(), groups.map(List::size).orElse(-1));
        return NightlyCauseReply.render(steps, groups.orElse(null), pulls);
    }
}
