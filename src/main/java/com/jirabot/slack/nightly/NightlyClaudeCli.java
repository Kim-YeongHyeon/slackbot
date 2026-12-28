package com.jirabot.slack.nightly;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jirabot.slack.client.process.ClaudeCliFlags;
import com.jirabot.slack.client.process.ProcessRunner;
import com.jirabot.slack.config.ClaudeProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// STUDY: nightly 리포트가 claude -p 를 부르는 한 곳 (v0.0.113 — 요약과 원인 PR 추정이 함께 쓴다).
//        도구·MCP 없이(LEAN_FLAGS) 한 번만 응답하므로, 입력에 지시문이 섞여 있어도 아무것도 실행할 수 없다.
@Component
public class NightlyClaudeCli {

    private static final Logger log = LoggerFactory.getLogger(NightlyClaudeCli.class);
    private static final int ATTEMPTS = 2;

    private final ProcessRunner processRunner;
    private final ClaudeProperties claudeProps;
    private final NightlyReportProperties props;
    private final ObjectMapper objectMapper;

    public NightlyClaudeCli(ProcessRunner processRunner, ClaudeProperties claudeProps, NightlyReportProperties props,
                            ObjectMapper objectMapper) {
        this.processRunner = processRunner;
        this.claudeProps = claudeProps;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    /** 모델의 답 본문. 시간 초과면 바로, 그 밖의 실패는 한 번 더 해 보고 empty. */
    public Optional<String> ask(String promptFile, String stdin) {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            ProcessRunner.Result r = processRunner.run(command(promptFile), stdin,
                    Duration.ofSeconds(props.timeoutSeconds()));
            if (r.timedOut()) {
                log.warn("nightly claude call timed out prompt={} attempt={}", promptFile, attempt);
                return Optional.empty();
            }
            Optional<String> text = r.exitCode() == 0 ? parse(r.stdout()) : Optional.empty();
            if (text.isPresent()) {
                return text;
            }
            log.warn("nightly claude call failed prompt={} attempt={} exit={} stderr={}", promptFile, attempt,
                    r.exitCode(), r.stderr() == null ? "" : r.stderr().lines().findFirst().orElse(""));
        }
        return Optional.empty();
    }

    List<String> command(String promptFile) {
        List<String> cmd = new ArrayList<>(List.of(
                claudeProps.cliPath(), "-p",
                "--output-format", "json",
                "--permission-mode", "plan",
                "--max-turns", "1",
                "--model", props.model()));
        if (!props.effort().isEmpty()) {
            cmd.add("--effort");
            cmd.add(props.effort());
        }
        cmd.addAll(ClaudeCliFlags.LEAN_FLAGS);
        cmd.add("--system-prompt-file");
        cmd.add(promptFile);
        return cmd;
    }

    // STUDY: 새 모델 이름을 CLI 가 아직 모르면 stderr 에 "unrecognized_model" 경고를 내지만 stdout JSON 은 정상이다
    //        (실측 2026-12-22, CLI 2.1.322 + claude-opus-5-6). 그래서 stdout 만 본다.
    Optional<String> parse(String stdout) {
        try {
            JsonNode envelope = objectMapper.readTree(stdout);
            if (envelope.path("is_error").asBoolean(false)) {
                return Optional.empty();
            }
            String text = stripFence(envelope.path("result").asText("")).strip();
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        } catch (Exception e) {
            log.warn("nightly claude output parse failed: {}", e.toString());
            return Optional.empty();
        }
    }

    // 모델이 본문 전체를 ``` 로 감싸면 Slack 에서 코드 블록으로 보이므로 벗긴다.
    static String stripFence(String s) {
        String t = s.strip();
        if (t.startsWith("```") && t.endsWith("```") && t.length() >= 6) {
            int nl = t.indexOf('\n');
            return nl < 0 ? "" : t.substring(nl + 1, t.length() - 3);
        }
        return t;
    }
}
