package com.jirabot.slack.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jirabot.slack.client.dto.SlackHistoryMessage;
import com.jirabot.slack.client.dto.SlackRawMessage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriBuilder;

// STUDY: Slack chat.postMessage API로 스레드 댓글을 남긴다.
//        thread_ts 파라미터를 보내면 해당 메시지의 스레드에 댓글이 달린다.
@Component
public class SlackNotifierImpl implements SlackNotifier {

    private static final Logger log = LoggerFactory.getLogger(SlackNotifierImpl.class);

    // STUDY: ObjectMapper를 필드로 보유하여 JSON body 생성 시 수동 escape 없이
    //        구조적으로 안전하게 JSON을 조립한다.
    private final ObjectMapper objectMapper;
    private final WebClient slackWebClient;
    // reactions:write 권한이 없을 때 경고를 한 번만 남긴다 (리액션은 부가 기능이라 실패해도 진행).
    private final AtomicBoolean reactionScopeWarned = new AtomicBoolean(false);

    // STUDY: 생성자가 둘이면 스프링이 어느 쪽을 쓸지 @Autowired 로 정해 준다. 다른 하나는 테스트가 가짜 서버를 넣는 용도.
    @Autowired
    public SlackNotifierImpl(@Value("${slack.bot-token:}") String botToken) {
        // STUDY: WebClient를 빈으로 분리하지 않고 로컬 생성 — Slack API 호출은 이 클래스만 사용.
        this(WebClient.builder()
                .baseUrl("https://slack.com/api")
                .defaultHeader("Authorization", "Bearer " + botToken)
                .defaultHeader("Content-Type", "application/json; charset=utf-8")
                // STUDY: WebClient 는 응답 본문을 기본 256KB 까지만 메모리에 모은다. 블록이 든 conversations.history
                //        한 페이지(200건)는 이를 넘어 DataBufferLimitException 이 났다 (실측 2026-12-22, v0.0.110).
                .codecs(c -> c.defaultCodecs().maxInMemorySize(MAX_RESPONSE_BYTES))
                .build());
    }

    SlackNotifierImpl(WebClient slackWebClient) {
        this.objectMapper = new ObjectMapper();
        this.slackWebClient = slackWebClient;
    }

    static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;

    @Override
    public void postThreadReply(String channel, String threadTs, String text) {
        try {
            String response = slackWebClient.post()
                    .uri("/chat.postMessage")
                    .bodyValue(Map.of(
                            "channel", channel,
                            "thread_ts", threadTs,
                            "text", text
                    ))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            log.debug("Slack reply sent channel={} threadTs={} response={}", channel, threadTs, response);
        } catch (Exception e) {
            // STUDY: 알림 실패가 Jira 이슈 생성 성공을 롤백하면 안 되므로 warn만 찍고 넘긴다.
            log.warn("Failed to send Slack thread reply: {}", e.toString());
        }
    }

    @Override
    public String getUserRealName(String userId) {
        try {
            // STUDY: Slack users.info API로 유저 정보 조회. real_name 필드가 실명.
            String response = slackWebClient.get()
                    .uri(uri -> uri.path("/users.info").queryParam("user", userId).build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response);
            if (node.path("ok").asBoolean(false)) {
                // STUDY: display_name이 Jira displayName과 일치할 가능성이 높다.
                //        display_name이 비어있으면 real_name fallback.
                String displayName = node.path("user").path("profile").path("display_name").asText("");
                if (!displayName.isBlank()) {
                    return displayName;
                }
                return node.path("user").path("real_name").asText(null);
            }
            log.warn("Slack users.info failed: {}", node.path("error").asText());
            return null;
        } catch (Exception e) {
            log.warn("Failed to get Slack user info: {}", e.toString());
            return null;
        }
    }

    @Override
    public List<String> getThreadMessages(String channel, String threadTs) {
        try {
            // STUDY: Slack conversations.replies API returns all messages in a thread.
            //        The first message is always the parent. Results are oldest-first by default.
            String response = slackWebClient.get()
                    .uri(uri -> uri.path("/conversations.replies")
                            .queryParam("channel", channel)
                            .queryParam("ts", threadTs)
                            .queryParam("limit", 50)
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response);
            if (!node.path("ok").asBoolean(false)) {
                log.warn("Slack conversations.replies failed: {}", node.path("error").asText());
                return List.of();
            }
            var messages = new ArrayList<String>();
            for (var msg : node.path("messages")) {
                String text = msg.path("text").asText("");
                if (!text.isBlank()) {
                    messages.add(text);
                }
            }
            log.debug("Read {} thread messages from channel={} ts={}", messages.size(), channel, threadTs);
            return messages;
        } catch (Exception e) {
            log.warn("Failed to read thread messages: {}", e.toString());
            return List.of();
        }
    }

    @Override
    public void postBlockMessage(String channel, String threadTs, String text, String blocksJson) {
        try {
            // STUDY: ObjectMapper.createObjectNode()로 JSON body를 구조적으로 생성.
            //        readTree(blocksJson)으로 이미 직렬화된 blocks 문자열을 JsonNode로 파싱 후 set.
            ObjectNode body = objectMapper.createObjectNode();
            body.put("channel", channel);
            body.put("thread_ts", threadTs);
            body.put("text", text);
            body.set("blocks", objectMapper.readTree(blocksJson));
            String bodyJson = objectMapper.writeValueAsString(body);
            String response = slackWebClient.post()
                    .uri("/chat.postMessage")
                    .bodyValue(bodyJson)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            log.debug("Slack block message sent channel={} threadTs={} response={}", channel, threadTs, response);
        } catch (Exception e) {
            log.warn("Failed to send Slack block message: {}", e.toString());
        }
    }

    @Override
    public Optional<PostedMessage> postNew(String channel, String text, String blocksJson) {
        try {
            Map<String, Object> body = new HashMap<>(Map.of("channel", channel, "text", text,
                    "unfurl_links", false, "unfurl_media", false));
            if (blocksJson != null) {
                body.put("blocks", objectMapper.readTree(blocksJson));
            }
            JsonNode node = callApi("/chat.postMessage", body);
            if (!node.path("ok").asBoolean(false)) {
                // STUDY: 블록 형식 오류는 error=invalid_blocks 이고, 어느 블록이 왜 틀렸는지는 response_metadata 에 있다.
                log.warn("Slack message rejected channel={} error={} detail={}", channel,
                        node.path("error").asText(), node.path("response_metadata").path("messages"));
                return Optional.empty();
            }
            return Optional.of(new PostedMessage(node.path("channel").asText(channel), node.path("ts").asText("")));
        } catch (Exception e) {
            log.warn("Failed to send Slack message: {}", e.toString());
            return Optional.empty();
        }
    }

    @Override
    public void updateMessage(String channel, String messageTs, String text, String blocksJson) {
        try {
            // STUDY: chat.update API로 기존 메시지를 수정한다.
            //        인터랙션 후 버튼을 제거하고 결과 텍스트로 교체할 때 사용.
            ObjectNode body = objectMapper.createObjectNode();
            body.put("channel", channel);
            body.put("ts", messageTs);
            body.put("text", text);
            if (blocksJson != null) {
                body.set("blocks", objectMapper.readTree(blocksJson));
            }
            String bodyJson = objectMapper.writeValueAsString(body);
            String response = slackWebClient.post()
                    .uri("/chat.update")
                    .bodyValue(bodyJson)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            log.debug("Slack message updated channel={} ts={} response={}", channel, messageTs, response);
        } catch (Exception e) {
            log.warn("Failed to update Slack message: {}", e.toString());
        }
    }

    @Override
    public void postMessage(String channel, String text) {
        try {
            String resp = slackWebClient.post()
                    .uri("/chat.postMessage")
                    .bodyValue(Map.of("channel", channel, "text", text))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            // STUDY: Slack Web API 는 실패해도 HTTP 200 + {"ok":false,"error":"not_in_channel"} 을 준다 —
            //        HTTP 상태만 보면 조용히 누락된다. 스케줄 발송(v0.0.78)의 실패가 로그에 남도록 ok 를 확인.
            if (resp != null && resp.contains("\"ok\":false")) {
                log.warn("Slack postMessage rejected channel={} response={}", channel, resp);
            } else {
                log.debug("Slack message sent channel={}", channel);
            }
        } catch (Exception e) {
            log.warn("Failed to send Slack message: {}", e.toString());
        }
    }

    @Override
    public void sendDirectMessage(String userId, String text) {
        if (userId == null || userId.isBlank()) {
            log.warn("Slack DM skipped: userId is blank");
            return;
        }
        try {
            // STUDY: conversations.open 으로 user ID → IM 채널 ID 를 받는다. user ID 를 chat.postMessage 의 channel
            //        파라미터에 직접 넘기는 동작이 일부 워크스페이스/스코프 조합에서 channel_not_found 로 실패하는
            //        사례가 보고되어, 우선 명시적으로 IM 채널을 여는 방식을 시도한다.
            //        단 conversations.open 은 im:write 스코프가 필요하고, 봇 토큰에 그 스코프가 없으면 missing_scope 로
            //        실패한다(2026-06-09 09:00 리마인더 미발송 원인). 이때는 chat.postMessage 에 user ID 를 직접
            //        넘기는 폴백으로 전송한다(chat:write 만으로 IM 전달 가능 — 검증됨).
            String channelId = openImChannel(userId);
            postMessage(channelId != null ? channelId : userId, text);
        } catch (Exception e) {
            // 예외 시에도 user ID 직접 전송으로 마지막 폴백.
            log.warn("Slack DM open failed for userId={}: {} — falling back to direct postMessage",
                    userId, e.toString());
            postMessage(userId, text);
        }
    }

    // STUDY: conversations.open 으로 IM 채널 ID 를 얻는다. 실패(missing_scope 등)하면 null 반환 → 호출부가 폴백.
    private String openImChannel(String userId) {
        try {
            String openResp = slackWebClient.post()
                    .uri("/conversations.open")
                    .bodyValue(Map.of("users", userId))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            var node = objectMapper.readTree(openResp);
            if (!node.path("ok").asBoolean(false)) {
                log.warn("conversations.open failed for userId={}: {} — will fall back to direct postMessage",
                        userId, node.path("error").asText());
                return null;
            }
            String channelId = node.path("channel").path("id").asText(null);
            return (channelId == null || channelId.isBlank()) ? null : channelId;
        } catch (Exception e) {
            log.warn("conversations.open errored for userId={}: {} — will fall back", userId, e.toString());
            return null;
        }
    }

    @Override
    public Optional<String> postThreadReplyTs(String channel, String threadTs, String text) {
        try {
            // STUDY: unfurl_links=false — 답글 속 GitHub run 링크가 큰 미리보기 카드로 펼쳐지지 않게 한다.
            JsonNode node = callApi("/chat.postMessage", Map.of(
                    "channel", channel, "thread_ts", threadTs, "text", text,
                    "unfurl_links", false, "unfurl_media", false));
            if (!node.path("ok").asBoolean(false)) {
                log.warn("Slack thread reply rejected channel={} error={}", channel, node.path("error").asText());
                return Optional.empty();
            }
            return Optional.ofNullable(node.path("ts").asText(null));
        } catch (Exception e) {
            log.warn("Failed to send Slack thread reply: {}", e.toString());
            return Optional.empty();
        }
    }

    @Override
    public boolean addReaction(String channel, String ts, String emoji) {
        return react("/reactions.add", channel, ts, emoji, "already_reacted");
    }

    @Override
    public void removeReaction(String channel, String ts, String emoji) {
        react("/reactions.remove", channel, ts, emoji, "no_reaction");
    }

    private boolean react(String path, String channel, String ts, String emoji, String okError) {
        try {
            JsonNode node = callApi(path, Map.of("channel", channel, "timestamp", ts, "name", emoji));
            if (node.path("ok").asBoolean(false) || okError.equals(node.path("error").asText())) {
                return true;
            }
            String error = node.path("error").asText();
            if ("missing_scope".equals(error)) {
                if (reactionScopeWarned.compareAndSet(false, true)) {
                    log.warn("Slack {} needs reactions:write scope — reactions are skipped", path);
                }
            } else {
                log.warn("Slack {} failed channel={} ts={} error={}", path, channel, ts, error);
            }
            return false;
        } catch (Exception e) {
            log.warn("Slack {} errored: {}", path, e.toString());
            return false;
        }
    }

    @Override
    public Optional<String> getPermalink(String channel, String ts) {
        try {
            String response = slackWebClient.get()
                    .uri(uri -> uri.path("/chat.getPermalink")
                            .queryParam("channel", channel).queryParam("message_ts", ts).build())
                    .retrieve().bodyToMono(String.class).block();
            JsonNode node = objectMapper.readTree(response);
            return node.path("ok").asBoolean(false)
                    ? Optional.ofNullable(node.path("permalink").asText(null)) : Optional.empty();
        } catch (Exception e) {
            log.warn("Slack chat.getPermalink errored: {}", e.toString());
            return Optional.empty();
        }
    }

    @Override
    public Optional<SlackHistoryMessage> getMessage(String channel, String ts) {
        try {
            // STUDY: latest=ts + inclusive=true + limit=1 → 정확히 그 ts 의 메시지 한 건 (채널 최상위 글만 해당).
            String response = slackWebClient.get()
                    .uri(uri -> uri.path("/conversations.history")
                            .queryParam("channel", channel).queryParam("latest", ts)
                            .queryParam("inclusive", true).queryParam("limit", 1).build())
                    .retrieve().bodyToMono(String.class).block();
            JsonNode node = objectMapper.readTree(response);
            if (!node.path("ok").asBoolean(false)) {
                log.warn("Slack conversations.history failed: {}", node.path("error").asText());
                return Optional.empty();
            }
            for (JsonNode m : node.path("messages")) {
                if (ts.equals(m.path("ts").asText())) {
                    return Optional.of(new SlackHistoryMessage(m.path("ts").asText(), m.path("text").asText(""),
                            m.path("user").asText(null), m.path("bot_id").asText(null),
                            m.path("subtype").asText(null), m.path("thread_ts").asText(null)));
                }
            }
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Slack conversations.history errored: {}", e.toString());
            return Optional.empty();
        }
    }

    // STUDY: oldest 는 정수 초로 보낸다. 실측(2026-12-22) — Instant 를 "1797312345.9159715" 처럼 소수 7자리로 보내면
    //        Slack 이 ok=true 에 빈 목록을 돌려줬다 (ts 형식은 소수 6자리까지). 정수 초면 하루 단위 조회에 충분하다.
    static final int HISTORY_PAGE_LIMIT = 200;
    static final int HISTORY_MAX_PAGES = 20;

    @Override
    public List<SlackRawMessage> getChannelHistory(String channel, Instant oldest) {
        List<SlackRawMessage> out = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < HISTORY_MAX_PAGES; page++) {
            String pageCursor = cursor;
            JsonNode node = getApi("/conversations.history", uri -> {
                uri.queryParam("channel", channel)
                        .queryParam("oldest", oldest.getEpochSecond())
                        .queryParam("limit", HISTORY_PAGE_LIMIT);
                if (pageCursor != null) {
                    uri.queryParam("cursor", pageCursor);
                }
            });
            node.path("messages").forEach(m -> out.add(toRaw(m)));
            cursor = node.path("response_metadata").path("next_cursor").asText("");
            if (!node.path("has_more").asBoolean(false) || cursor.isEmpty()) {
                return out;
            }
        }
        log.warn("Slack conversations.history stopped after {} pages channel={}", HISTORY_MAX_PAGES, channel);
        return out;
    }

    @Override
    public List<SlackRawMessage> getThreadReplies(String channel, String threadTs) {
        JsonNode node = getApi("/conversations.replies", uri -> uri.queryParam("channel", channel)
                .queryParam("ts", threadTs).queryParam("limit", 200));
        List<SlackRawMessage> out = new ArrayList<>();
        for (JsonNode m : node.path("messages")) {
            if (!threadTs.equals(m.path("ts").asText())) {
                out.add(toRaw(m));
            }
        }
        return out;
    }

    // ok=false 나 호출 실패를 예외로 바꾼다 — 읽기 결과를 "글 없음"으로 잘못 해석하지 않게.
    private JsonNode getApi(String path, Consumer<UriBuilder> params) {
        String response;
        try {
            response = slackWebClient.get()
                    .uri(uri -> {
                        uri.path(path);
                        params.accept(uri);
                        return uri.build();
                    })
                    .retrieve().bodyToMono(String.class).block();
        } catch (Exception e) {
            throw new IllegalStateException("Slack " + path + " call failed: " + e.getMessage(), e);
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(response == null ? "{}" : response);
        } catch (Exception e) {
            throw new IllegalStateException("Slack " + path + " returned unreadable JSON", e);
        }
        if (!node.path("ok").asBoolean(false)) {
            throw new IllegalStateException("Slack " + path + " failed: " + node.path("error").asText("unknown"));
        }
        return node;
    }

    private SlackRawMessage toRaw(JsonNode m) {
        JsonNode blocks = m.path("blocks").isArray() ? m.path("blocks") : objectMapper.createArrayNode();
        return new SlackRawMessage(m.path("ts").asText(), m.path("text").asText(""), m.path("bot_id").asText(null),
                m.path("subtype").asText(null), m.path("thread_ts").asText(null), m.path("reply_count").asInt(0),
                blocks);
    }

    private JsonNode callApi(String path, Map<String, Object> body) throws Exception {
        String response = slackWebClient.post().uri(path)
                .bodyValue(objectMapper.writeValueAsString(body))
                .retrieve().bodyToMono(String.class).block();
        return objectMapper.readTree(response == null ? "{}" : response);
    }
}
