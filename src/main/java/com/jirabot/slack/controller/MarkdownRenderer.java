package com.jirabot.slack.controller;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.heading.anchor.HeadingAnchorExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.Heading;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.util.HtmlUtils;

// Markdown 아티팩트를 화면용 HTML 문서로 바꾼다 (v0.0.112). DB 에는 원문만 있고 볼 때마다 변환하므로,
// 문서 모양(markdown-document.css)을 고치면 이미 올린 md 에도 바로 적용된다.
// md 안의 HTML 은 막지 않는다 — HTML 아티팩트와 똑같이 CSP `sandbox allow-scripts` 로만 서빙된다.
final class MarkdownRenderer {

    // STUDY: commonmark 의 Parser/Renderer 는 불변·스레드 안전이라 요청마다 만들지 않고 공유한다.
    private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create(),
            StrikethroughExtension.create(), TaskListItemsExtension.create(), AutolinkExtension.create(),
            HeadingAnchorExtension.create());
    private static final Parser PARSER = Parser.builder().extensions(EXTENSIONS).build();
    private static final HtmlRenderer HTML = HtmlRenderer.builder().extensions(EXTENSIONS).build();
    private static final String CSS = readCss();

    // 문서 맨 앞의 "---" 블록. 닫는 줄이 있고 첫 줄이 "키:" 꼴일 때만 — 구분선으로 시작하는 본문을 지우지 않게.
    // STUDY: possessive(*+) 와 부정 전방탐색으로 한 줄씩만 전진해, 닫는 줄이 없는 긴 문서에서도 역추적이 폭발하지 않는다.
    private static final Pattern FRONT_MATTER = Pattern.compile(
            "\\A---[ \\t]*\\R(?=[^\\s:#-][^:\\r\\n]*:)(?:(?!(?:---|\\.\\.\\.)[ \\t]*(?:\\R|\\z))[^\\r\\n]*+\\R)*+"
                    + "(?:---|\\.\\.\\.)[ \\t]*(?:\\R|\\z)");

    private MarkdownRenderer() {}

    static String toDocument(String markdown, String title) {
        return "<!doctype html>\n<html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + HtmlUtils.htmlEscape(title, "UTF-8") + "</title><style>" + CSS + "</style></head>\n"
                + "<body><main>\n" + HTML.render(parse(markdown)) + "</main></body></html>\n";
    }

    // 문서의 첫 "# 제목" 글자. 없으면 null.
    static String firstHeading(String markdown) {
        for (Node n = parse(markdown).getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof Heading h && h.getLevel() == 1) {
                String text = plainText(h).replaceAll("\\s+", " ").strip();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return null;
    }

    // TextContentRenderer 는 `코드`를 따옴표로 감싸서 제목에 맞지 않는다 — 글자만 모은다.
    private static String plainText(Node node) {
        StringBuilder sb = new StringBuilder();
        node.accept(new AbstractVisitor() {
            @Override public void visit(Text t) { sb.append(t.getLiteral()); }
            @Override public void visit(Code c) { sb.append(c.getLiteral()); }
            @Override public void visit(SoftLineBreak b) { sb.append(' '); }
        });
        return sb.toString();
    }

    private static Node parse(String markdown) {
        String body = markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown;   // BOM
        Matcher m = FRONT_MATTER.matcher(body);
        return PARSER.parse(m.find() ? body.substring(m.end()) : body);
    }

    private static String readCss() {
        try {
            return new String(new ClassPathResource("markdown-document.css").getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("markdown-document.css 리소스를 읽지 못했습니다", e);
        }
    }
}
