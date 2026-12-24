package com.jirabot.slack.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

class MarkdownRendererTest {

    private static Document render(String md) {
        return Jsoup.parse(MarkdownRenderer.toDocument(md, "t"));
    }

    @Test
    void rendersGfmFeatures() {
        Document d = render("""
                | 이름 | 값 |
                |---|---:|
                | a | 1 |

                - [x] 끝
                - [ ] 남음

                ~~취소~~ https://example.invalid/x

                ```java
                if (a < b) {}
                ```
                """);
        assertThat(d.select("table td").eachText()).containsExactly("a", "1");
        assertThat(d.select("li input[type=checkbox]")).hasSize(2);
        assertThat(d.select("li input[checked]")).hasSize(1);
        assertThat(d.select("del").text()).isEqualTo("취소");
        assertThat(d.select("a").attr("href")).isEqualTo("https://example.invalid/x");
        assertThat(d.select("pre code").text()).isEqualTo("if (a < b) {}");
    }

    @Test
    void koreanHeadingCanBeLinkedFromToc() {
        Document d = render("[가기](#설계-개요)\n\n## 설계 개요\n");
        assertThat(d.select("h2").attr("id")).isEqualTo("설계-개요");
        assertThat(d.select("a").attr("href")).isEqualTo("#설계-개요");
    }

    @Test
    void frontMatterIsHidden_butRuleAndUnclosedBlockAreKept() {
        assertThat(render("\uFEFF---\ndate: 2026-01-01\ntags:\n  - a\n\n---\n본문").body().text()).isEqualTo("본문");
        assertThat(render("---\r\n제목: x\r\n---\r\n본문").body().text()).isEqualTo("본문");
        assertThat(render("---\n첫 문단\n\n---\n둘째").body().text()).contains("첫 문단", "둘째");
        assertThat(render("---\nkey: v\n본문만 이어짐").body().text()).contains("본문만 이어짐");
    }

    @Test
    void longUnclosedFrontMatterDoesNotBlowUp() {
        String md = "---\nkey: v\n" + "line of text\n".repeat(100_000);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> MarkdownRenderer.toDocument(md, "t"));
    }

    @Test
    void firstHeading_isFirstLevelOneOnly() {
        assertThat(MarkdownRenderer.firstHeading("## 둘\n\n# **굵은** `코드` 제목\n\n# 다음")).isEqualTo("굵은 코드 제목");
        assertThat(MarkdownRenderer.firstHeading("```\n# 주석\n```\n")).isNull();
        assertThat(MarkdownRenderer.firstHeading("---\na: 1\n# yaml 주석\n---\n본문")).isNull();
        assertThat(MarkdownRenderer.firstHeading("")).isNull();
    }

    @Test
    void titleIsEscaped_andEmptyDocumentIsValid() {
        String html = MarkdownRenderer.toDocument("", "</title><script>x</script>");
        assertThat(html).doesNotContain("<script>");
        assertThat(Jsoup.parse(html).title()).isEqualTo("</title><script>x</script>");
        assertThat(Jsoup.parse(html).select("main")).hasSize(1);
    }
}
