package com.jirabot.slack.client.dto;

import com.fasterxml.jackson.databind.JsonNode;

// STUDY: Slack 메시지를 블록(JSON)까지 그대로 담는다 (v0.0.110). 표(table 블록)·코드 블록처럼 text 필드에 없는 내용을
//        파서가 직접 읽어야 할 때 쓴다. blocks 는 없으면 빈 배열 노드(MissingNode 아님)라 null 검사가 필요 없다.
public record SlackRawMessage(String ts, String text, String botId, String subtype, String threadTs,
                              int replyCount, JsonNode blocks) {
}
