-- v0.0.112: 아티팩트 원본 형식 — 'html' 또는 'md'. html 컬럼에는 올린 원본을 그대로 두고(md 면 md 원문),
-- 화면용 HTML 은 읽을 때 변환한다. 기존 행은 기본값으로 모두 'html'.
ALTER TABLE artifacts ADD COLUMN source_format VARCHAR(10) NOT NULL DEFAULT 'html';
