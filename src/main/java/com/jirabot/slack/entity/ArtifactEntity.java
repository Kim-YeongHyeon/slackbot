package com.jirabot.slack.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

// 아티팩트 한 건 (v0.0.71). html 컬럼은 올린 원본이다 — sourceFormat 이 "md" 면 Markdown 원문 (v0.0.112).
// html 은 뷰어(/artifacts/view/{id})에서 raw 서빙되므로
// 목록 조회 시엔 ArtifactRepository 의 projection 으로 제외한다 (수 MB 가능).
@Entity
@Table(name = "artifacts")
public class ArtifactEntity {

    public static final String HTML = "html";
    public static final String MARKDOWN = "md";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 100)
    private String author;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String html;

    @Column(name = "source_format", nullable = false, length = 10)
    private String sourceFormat = HTML;

    @Column(nullable = false)
    private Instant createdAt;

    // 주제 폴더 (v0.0.86) — null 이면 미분류. 평문 FK (Asset/Comment 엔티티와 같은 스타일).
    @Column(name = "folder_id")
    private Long folderId;

    protected ArtifactEntity() {}

    public ArtifactEntity(String title, String author, String html) {
        this(title, author, html, HTML);
    }

    public ArtifactEntity(String title, String author, String source, String sourceFormat) {
        this.title = title;
        this.author = author;
        this.html = source;
        this.sourceFormat = sourceFormat;
        this.createdAt = Instant.now();
    }

    // 제자리 수정 (v0.0.74) — id/createdAt/공유 링크는 유지한 채 내용만 교체.
    public void update(String title, String author, String source, String sourceFormat) {
        this.title = title;
        this.author = author;
        this.html = source;
        this.sourceFormat = sourceFormat;
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public String getAuthor() { return author; }
    public String getHtml() { return html; }
    public String getSourceFormat() { return sourceFormat; }
    public boolean isMarkdown() { return MARKDOWN.equals(sourceFormat); }
    public Instant getCreatedAt() { return createdAt; }
    public Long getFolderId() { return folderId; }

    public void setFolderId(Long folderId) { this.folderId = folderId; }
}
