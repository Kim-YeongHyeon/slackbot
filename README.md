# Jira Slack Bot

Slack 채널에서 자연어로 메시지를 보내면 AI가 자동 분류하여 Jira 이슈를 생성하는 봇.

## 주요 기능

| 기능 | 설명 |
|---|---|
| AI 이슈 자동 생성 | 자연어 → Haiku 의도 분류 → Sonnet 상세화(제목/SP/타입) → Jira 등록 |
| 에픽 생성 | `에픽`/`epic` 키워드가 포함되면 AI 분류 없이 결정적으로 Epic 생성 (Story Point·워크플로 버튼 없음, 스토리/버그와 구별) |
| 스프린트 리포트 | 담당자별 진행 상황, SP 집계 |
| 작업 조회 | 내 작업 / 팀원 작업 조회 |
| 스레드 액션 | 이슈 스레드에서 하위작업 생성, 댓글 추가, 설명 수정, 완료 처리 |
| 중복 감지 | 이슈 생성 시 DB에서 유사 이슈 검색 후 경고 |
| 이슈 검색 | 키워드로 이슈 제목 검색 (모든 상태 포함) |
| 이슈 키 조회 카드 | `@지라 ES2-123` → 유형/상태/담당자/보고자/SP/스프린트/설명 카드 + 상태 전환 버튼 (로컬 DB 미보유 시 Jira 라이브 조회 폴백) |
| 담당자 지정 | `@지라 할당 ES2-123 홍길동`(또는 `@멘션`), 이슈 스레드에서는 `@지라 담당자 홍길동` 단축형 |
| 개인 할당 DM 알림 | Jira에서 이슈가 본인에게 할당되면 즉시 DM (등록 사용자 대상, 기본 ON, `@지라 할당알림 off` 로 끄기, 셀프할당 제외) |
| 리마인더 | opt-in 사용자에게 미해결 이슈 DM. **일일**(평일 09:00, 현재 스프린트) + **격주**(월 09:30, 전체 미해결). 소유 기준 = 담당자, 없으면 보고자 |
| 인터랙티브 버튼 | 이슈 생성 알림에 "진행 중" / "완료" 버튼 → 클릭으로 Jira 상태 전환 |
| 브랜치 만들기 | "진행 중" 전환 시 **repo 선택 버튼**을 띄워 클릭하면 봇이 GitHub API로 브랜치 직접 생성(브랜치명은 Claude가 한글 요약→영어 슬러그, `feature/`·`bugfix/`). 브랜치명에 이슈키가 있어 Jira 개발 패널에 자동 연결. `github.token` 미설정 시 Jira 개발 패널 링크 안내로 폴백 |
| Notion 버그 동기화 | 버그 완료 시 원인/해결방법(Claude 요약)을 Notion '버그 해결 기록' DB에 적재. 전체 버그는 '버그 현황' DB에 해결/미해결 구분해 동기화 (`@지라 notion백필`) |
| CI 실패 알림 분석 | 알림 채널의 main CI·SBOM 실패 알림에 멘션 없이 원인 분석 스레드 답글 (반복 알림은 이전 분석 링크) — v0.0.91. SBOM 취약점은 grype 아티팩트로 레포별 "패키지 → 고칠 버전" 표 — v0.0.92, 수정 PR 자동 생성(Claude 에이전트) — v0.0.94, nightly·벤치마크 글은 무시 — v0.0.95, 분석·수정 모델 Sonnet 5 — v0.0.96, 서브모듈은 팀 PR 링크 — v0.0.97, 이미 반영된 수정은 건너뜀 — v0.0.98, 3번 이상 연속 실패하면 수정 PR 링크·자동 생성(Opus) — v0.0.100, 그 뒤 올라온 워크플로 수정 PR 링크 — v0.0.101, envector 의 "SBOM pipeline and Go checks"·"Go checks" 알림 인식 — v0.0.102, Go 버전·govulncheck 실패는 첫 알림부터 수정 PR — v0.0.103 |
| 문서 질문 | `@지라 질문 <소스> <질문>` → 미리 조각내 임베딩해 둔 문서에서 찾아 Claude 가 출처와 함께 답변 — v0.0.99 |
| 대시보드 임베드 탭 | 서버 `.env` 에 적은 같은 출처 화면(예: 같은 서버의 Grafana)을 대시보드 상위 탭 iframe 으로, `/grafana/` 는 로그인 뒤 프록시 — v0.0.104 |
| 기동 시 프롬프트 점검 | 작업 폴더에 `prompts/` 나 설정한 프롬프트 파일이 없으면 기동을 멈춤(엉뚱한 폴더에서 띄운 봇이 조용히 실패하던 문제) — v0.0.105 |
| 분류기 시스템 오류 안내 | 분류기(claude CLI)가 결과를 못 내면 "이해하지 못했어요" 대신 "잠시 후 다시 시도해 주세요" + 운영자 태그(`OPS_NOTIFY_USER`) — v0.0.106 |
| Safari 에서 ngrok 경고 페이지 재등장 방지 | ngrok 무료 도메인으로 들어온 요청에 Go 봇이 경고 통과 쿠키를 일반 쿠키(Lax·Secure·1년)로 다시 심어, Safari 의 iframe·fetch 요청(임베드 Grafana 등)도 통과 — v0.0.107 |
| 리뷰 화면 시리즈 이동 | 리뷰 화면에서 다른 아티팩트 링크(시리즈 목차)를 누르면 그 편의 리뷰 화면으로 넘어가, 댓글이 단 편에서만 보이고 그 편에 저장됨 — v0.0.108 |
| scrum 변경 리포트 | `@지라 scrum` 은 직전 평일 11:00 ~ 오늘 10:15 에 바뀐 이슈만 사람별로(Jira 변경 기록 기준), 전체 목록은 `@지라 scrum 전체` — v0.0.109 |
| envector nightly 추이 리포트 | 매일 09:00 #sol-dev-alarm 의 지난 7일 nightly(속도·CPU·메모리)를 같은 데이터셋끼리 비교해, 크게 바뀐 것과 추세를 Opus 5.6(effort medium)이 정리해 같은 채널에 올림 — v0.0.110, 수치는 표로·resource report 가 없는 밤도 비교 — v0.0.111, 크게 바뀐 값과 관련 있어 보이는 PR 을 스레드 댓글로 — v0.0.113 |
| 아티팩트 다운로드·Markdown | 올린 원본을 ⋯ 메뉴·리뷰 화면에서 내려받고(자산이 있으면 zip), `.md` 도 올려 문서로 보고 댓글을 달 수 있음 — v0.0.112 |
| 채널 제한 | 허용된 채널에서만 봇 동작 |

### 성능/안정성 (v0.0.21)

- **검색 선행 sync TTL**: 검색 전 freshness 용 Jira sync(2~3초)를 60초 TTL로 게이트 — 연속 검색은 첫 번째만 지연.
- **활성 스프린트 캐시**: `getActiveSprint()` 를 Caffeine 5분 TTL 캐시로 — 호출마다 Jira 왕복 2회(보드+스프린트) 제거.
- **fullSync 공유 fetch**: sync 와 삭제-정리(prune)가 sprint/backlog 목록을 1회만 조회 (기존 2배 왕복 제거).
- **DB 쿼리 최적화**: `내작업`·시맨틱 검색의 `findAll()` 전체 로드 제거(전용 쿼리/상한 150건), 중복 감지 키워드별 N회 LIKE → 1회 조회 + 집계.
- **인덱스**: `issues(status_category)`, `issues(sprint_id)`, `issues(completed_at)`.
- **운영 설정**: `show-sql` off, 로깅 INFO(트러블슈팅 시 `LOG_LEVEL_APP=DEBUG`), HikariCP `maximum-pool-size: 15`.

### 웹 대시보드 (v0.0.26, 외부 접근 v0.0.30)

- 사내망/SSH 포워딩: `http://<호스트IP>:8080/dashboard/` (인증 없음)
- **외부(인터넷)**: `https://<ngrok-domain>/dashboard/` — Go봇이 :8080 으로 리버스 프록시하며
  **Basic Auth**(`DASHBOARD_USER`/`DASHBOARD_PASSWORD`, 둘 다 설정 시에만 활성)로 보호.
  화이트리스트 경로만 노출: `/dashboard/`, `/api/dashboard/`, `/api/user-mappings`, `/actuator/health`, `/grafana/` (v0.0.104) 등 — 목록은 `bot/dashboard.go` `DashboardProxyPaths`
  — 그 외 Spring API 는 터널에서 계속 404.

| 탭 | 내용 |
|---|---|
| 개요 | KPI 카드(전체/미해결/진행 중/스프린트 SP 완료율/정체/등록 사용자) + 마지막 동기화 + [지금 동기화] |
| 스프린트 | 상태 분포 도넛 · 담당자별 미해결 SP · 정체(7일+) 이슈 목록 |
| 추이 | 주간 생성 vs 해결 라인(4~26주) · 주별 평균 해결 소요시간. **[히스토리 백필]** 버튼으로 Jira 전체 이슈를 1회 적재해 과거 기록 표시 (v0.0.35) |
| 담당자 부하 | 담당자별 미해결 수/SP/정체 (미배정 포함). **전체 / 현재 스프린트 토글** (v0.0.34) |
| 버그 | 버그 비율 · 주간 발생 vs 해결 · 미해결 버그 목록 (**전체 / 현재 스프린트 토글**). **해결된 버그**는 펼칠 때만 Jira 라이브 조회(완료일 최신순, 완료 버그 내 검색) — 완료 이슈는 로컬에서 prune 되므로 라이브가 진실. (v0.0.34) |
| 이슈 목록 | 상태/담당자/유형 필터 + 키워드 검색 (최근 갱신순 200건). **키 헤더 클릭으로 오름/내림 정렬** (v0.0.34) |
| 사용자 관리 | Slack↔Jira 매핑 등록(accountId·Slack 실명 자동 해석)/삭제, 리마인더·할당알림 토글 |
| PR 현황 | 설정된 repo 전체의 열린 PR + 작성자 + **연결 Jira 이슈**(브랜치명/제목의 이슈 키로 자동 조인 — 상태·담당자·링크). **레포/작성자 필터 + 생성·갱신일 정렬(↑↓)** (v0.0.31, 클라이언트 필터라 refetch 없음), 생성일 컬럼 표시. 5분 캐시. **토큰에 Pull requests: Read-only 권한 필요** (없으면 탭에 안내 표시) |
| 봇 상태 | 서버 health · 최근 의도분류 실패 로그 |
| 기능요청 | 게시판 (v0.0.32) — 누구나 제목/내용/이름으로 요청 등록 → **관리자에게 Slack DM** (`FEATURE_REQUEST_NOTIFY_USER`, 비우면 DM 생략). 구현 후 완료 처리(되돌리기 가능, 완료일 기록). `feature_requests` 테이블(Flyway V3), API `/api/feature-requests` (GET/POST/PATCH) |

API: `/api/dashboard/*` (summary·sprint·trends·workload·bugs·issues·intent-failures·actions/sync),
`/api/user-mappings` (GET/POST/DELETE/PATCH — POST 는 Jira accountId 자동 해석).
데이터는 전부 로컬 DB — 새로고침해도 Jira API 호출 없음.

### 스키마 마이그레이션 — Flyway (v0.0.24)

- 스키마는 **`src/main/resources/db/migration/V<N>__*.sql` 마이그레이션으로만 변경**한다. `ddl-auto=validate` 라
  엔티티만 고치면 기동이 실패한다(의도된 동작 — 조용한 드리프트 차단).
- 컬럼/테이블 추가 절차: ① `V2__add_xxx.sql` 작성 ② 엔티티 동기 수정 ③ 테스트 ④ 배포(기동 시 자동 적용).
- 기존 운영 DB 는 `baseline-on-migrate` 로 V1(2026-06-11 스냅샷)이 적용된 것으로 처리됐고,
  신규(빈) DB 는 V1 부터 실행되어 전체 스키마가 만들어진다 (신규 설치 경로 검증 완료).
- 테스트(H2)는 Flyway 를 끄고 기존 create-drop 유지 (`application-test.yml`).
- 백업: 전환 직전 풀 백업 `~/backups/jirabot-pre-flyway-*.dump` (복원: `pg_restore -U jirabot -d jirabot <dump>`).

### Jira 웹훅 수신 경로 (v0.0.23, 등록 완료 v0.0.28)

Jira → ngrok 터널(:3000) → **Go 봇 `/api/jira/webhook` 프록시** → Spring `/api/jira/webhook`.
ngrok 이 Go 봇만 노출하므로 프록시가 필수다. 등록은 Jira **사이트 관리자**가 설정 → 시스템 → 웹훅에서
(또는 관리자 토큰으로 `POST /rest/webhooks/1.0/webhook`):

- URL: `https://<ngrok-domain>/api/jira/webhook?token=<JIRA_WEBHOOK_SECRET>`
- 이벤트: 이슈 → **업데이트됨** (`jira:issue_updated`)
- JQL 필터: `project = ES2`

**2026-06-12 등록 완료** (`webhooks/1.0/webhook/1`, 관리자 `JIRA_ADMIN_EMAIL` 계정) — 할당 DM·스레드
상태변경 알림·버그 완료 Notion 자동 동기화 라이브 활성. **ngrok 도메인이 바뀌면 웹훅 URL 재등록 필요.**
수신/할당 DM 판정(발송·생략 사유)은 INFO 로그로 남는다 (`Jira webhook received`, `Assign DM sent/skipped`).

### 분류 프롬프트 개선 (v0.0.33)

`claude -p`(headless) 분류 호출의 시스템 프롬프트(`prompts/*.md`)를 개선했다. 검증된 사실 기준:

- `--system-prompt-file` 은 시스템 프롬프트를 **대체**(append 아님)하므로 각 파일은 자기완결적이어야 한다.
- `--bare`(CLAUDE.md/skill/hook 스킵)는 이 호스트의 **구독 인증을 깨므로 사용 불가**(라이브 확인: "Not logged in").
  따라서 분류 호출마다 프로젝트 컨텍스트가 로드되지만, 시스템 롤은 prompt 파일이 덮어쓴다.
- `--json-schema` 는 구조화 출력을 **툴 호출**로 처리해 `--max-turns` 를 1 더 소비 → 현재 `max-turns 1/2` 와
  충돌(`error_max_turns`)하므로 채택하지 않음. 출력 견고성은 파서의 fence-strip 으로 보장.
- 개선 핵심: 흩어진 disambiguation 을 **우선순위 결정 절차(first-match-wins)**로 재구성, `skip`(봇과의 사회적/내용없는
  상호작용) vs `unknown`(Jira 무관 잡담·잡지식)의 경계를 명확화, 통계(숫자/집계) vs 스크럼(서술형 진행)의 경계 추가.
- **회귀 가드**: `IntentClassifierEvalTest`(90케이스, 실제 CLI 호출)로 전후 정확도를 측정.
  실행: `./gradlew test -Dintent.eval=true --tests "*IntentClassifierEvalTest"`.
- Story Point 기준을 [docs/story-point-guide.md](docs/story-point-guide.md) 와 정합(1·2·3·5·8, **8이 상한**, 13 출력 금지).
  `prompts/sonnet-classifier.md` 와 인라인 폴백 `ClaudeApiClientImpl.SYSTEM_PROMPT` 양쪽 정리.

### 터널 경유 대시보드 접근 (v0.0.30)

OCI 서버라 SSH 포워딩 없이는 대시보드를 못 보던 문제 해결 — 기존 ngrok 도메인을 재사용해
Go봇이 대시보드 경로만 Basic Auth 를 걸어 :8080 으로 프록시한다 (위 "웹 대시보드" 섹션 참고).
Slack/Jira webhook 경로는 기존과 동일하게 무인증(각자 서명/token 검증).

### 상태변경 알림 '변경자' 라인 제거 (v0.0.37)

웹훅 상태변경 스레드 알림에서 "변경자" 라인을 제거했다. 봇이 일으킨 전환(슬랙 버튼/명령)은 단일 Jira API
토큰으로 호출돼 webhook actor 가 항상 토큰 소유자로 기록되므로(실제 클릭자와 무관) "변경자: @토큰소유자"가
오해를 줬다. 버튼 클릭 시 원본 메시지는 `buildTransitionedBlocks` 가 실제 클릭자 이름으로 이미 갱신한다.

### Safari "The string did not match the expected pattern." 대시보드 오류 (v0.0.89)

ngrok 경고 통과 쿠키가 없는 요청(쿠키 만료·Safari 쿠키 정책·시크릿 창)에 ngrok 이 **200 + 경고 페이지 HTML**
을 돌려줘, 대시보드가 데이터(JSON)를 읽다 실패했다 (Safari 의 메시지가 위 문구). 대시보드·리뷰 페이지의
모든 API 요청(`apiFetch`)에 ngrok 공식 우회 헤더 `ngrok-skip-browser-warning` 를 붙여 쿠키와 무관하게 통과.
JSON 이 아닌 응답이 오면 알아보기 쉬운 한글 오류를 보여준다.
- 한계: 페이지 이동·스크립트·이미지 같은 브라우저가 직접 하는 요청에는 헤더를 붙일 수 없어, 그쪽은 여전히
  ngrok 쿠키에 의존한다 (근본 해결은 ngrok 경고 페이지 제거).

### Safari 아티팩트 미리보기·리뷰의 ngrok 경고 페이지 대응 (v0.0.90, PR #22)

Safari에서 접속 확인 쿠키가 iframe에 전달되지 않으면 아티팩트 HTML 대신 ngrok 경고 페이지가
보이거나 CSS·이미지가 누락될 수 있다. 갤러리 미리보기와 댓글 리뷰는
`GET /api/artifacts/{id}/embedded`를 `ngrok-skip-browser-warning` 헤더로 호출해
HTML을 가져오고, 저장된 자산을 data URI로 포함한 결과를 `sandbox="allow-scripts"`
iframe의 `srcdoc`으로 표시한다. 댓글 에이전트는 초기 postMessage 교환에서 부모
origin을 확인하여 srcdoc의 고유 origin에서도 작동한다.

- 대상: 갤러리 미리보기와 댓글 리뷰. 원본 보기 링크는 기존 URL을 유지한다.
- 제한: **ngrok 도메인 자체의 최초 접속 경고**는 남아 있다. 최초 방문 안내를
  제거하려면 ngrok 요금제·도메인 설정을 변경해야 한다.
- 제한: 저장된 정적 자산은 포함하지만, 실행 중 JavaScript가 새로 요청하는
  동적 자산이나 외부 CDN 리소스까지 오프라인으로 변환하지는 않는다.

### 문서 질문 — `@지라 질문 <소스> <질문>` (v0.0.99)

`@지라 질문 envector 롤백은 어떻게 해?` 처럼 물으면, 미리 조각내 둔 문서에서 관련 조각을 찾아 Claude 가 답하고 출처 링크를 단다.

```
Slack  @지라 질문 <소스> <질문>
  └ Spring (com.jirabot.slack.rag)
      1. POST http://127.0.0.1:8090/search      rag 사이드카에 검색 요청
      2. claude -p (prompts/doc-qa-answer.md)    찾은 조각만 근거로 답변
      3. 스레드 답글: 답변 + 출처(문서 › 제목, GitHub 링크 @커밋)
  └ rag 사이드카 (rag/, Python, docker-compose 의 rag 서비스)
      임베딩 모델(BAAI/bge-m3)과 조각 원문을 메모리에 올려 두고 검색
```

- **사이드카를 따로 두는 이유**: 임베딩 모델(메모리 약 2.6GB)을 질문마다 다시 올릴 수 없고, 다음 단계에서 붙일 envector SDK 가 Python 전용이다.
- **데이터는 repo 밖에 둔다**: `RAG_DATA_DIR`(기본 `/home/ubuntu/jirabot-rag`)에 소스 목록(`sources.yml`), 조각(`corpus/<소스>/chunks.jsonl`), 벡터, 임베딩 캐시, 평가 질문이 있다. repo 에는 코드와 `rag/sources.example.yml` 만 있다.
- **조각 번호**: 한 번 준 번호는 바뀌지 않는다. 다시 만들 때 내용이 같으면 번호를 유지하고, 새 조각은 다음 번호를 받고, 지워진 번호는 다시 쓰지 않는다.
- **임베딩 캐시**: 내용이 같은 조각은 다시 임베딩하지 않는다. 이 서버(2코어)에서 bge-m3 는 초당 0.5조각이라 전체를 다시 하면 조각 1,400개에 45분이 걸린다.
- **비밀값 가림**: 토큰·비밀번호처럼 보이는 값은 조각을 만들 때 `[가림]`으로 바꾼다. 자리 표시(`<token>`, `${VAR}`)와 경로·변수 이름은 그대로 둔다.
- **답변 규칙**: 조각에 없는 내용은 답하지 않는다. 답변 본문은 `& < >` 를 이스케이프해서 문서나 모델 출력에 섞인 `<!channel>` 같은 문자열이 멘션이 되지 않게 한다.
- **실패 처리**: 없는 소스면 쓸 수 있는 소스를 안내하고, 사이드카가 꺼져 있으면 연결 실패를 알린다. Claude 가 답을 못 만들면 찾은 문서 링크만 단다. 어느 경우에도 봇의 다른 기능은 그대로 돈다.

운영:

```bash
# 1) 소스 목록 준비 (한 번)
mkdir -p /home/ubuntu/jirabot-rag && chmod 700 /home/ubuntu/jirabot-rag
cp rag/sources.example.yml /home/ubuntu/jirabot-rag/sources.yml   # repo·경로를 고친다

# 2) 문서 받아 조각·임베딩 만들기 (--dry-run 은 조각 수만 센다)
scripts/rag-build.sh <소스> --dry-run
scripts/rag-build.sh <소스>

# 3) 검색 서버 띄우기 / 상태 보기
sudo docker-compose --profile rag up -d --build rag
curl -s http://127.0.0.1:8090/health

# 검색 품질 재기 (질문 파일: $RAG_DATA_DIR/eval/<소스>.json)
sudo docker-compose --profile rag run --rm --no-deps rag python -m app.evalcli <소스> --show-misses

# 사이드카 단위 테스트
sudo docker run --rm -v "$PWD/rag":/rag -w /rag python:3.12-slim \
  sh -c 'pip install -q -r requirements-dev.txt && python -m pytest -q -p no:cacheprovider'
```

설정(`application.yml` 의 `rag.*`): `RAG_ENABLED`(기본 true), `RAG_BASE_URL`, `RAG_TOP_K`(6), `RAG_SEARCH_TIMEOUT_SECONDS`(20), `RAG_ANSWER_TIMEOUT_SECONDS`(90), `RAG_MODEL`(비면 `claude.model`).

다음 단계: 검색 백엔드를 envector 로 바꾸고, 그다음 hybrid 검색을 붙인다(v0.0.101 이후). 지금은 `backend: local`(이 서버 메모리의 벡터)로 찾는다.

### 아티팩트 다운로드 + Markdown 올리기 (v0.0.112)

- **다운로드**: 카드 ⋯ 메뉴와 리뷰 화면의 `⬇ 다운로드` = `GET /api/artifacts/{id}/download` (로그인 필요).
  올린 원본 그대로 `제목.html` / `제목.md`, 자산 폴더가 있으면 본문과 폴더 구조를 담은 `제목.zip`. 댓글과 댓글 스크립트는 들어가지 않는다.
- **Markdown**: 파일·폴더·붙여넣기로 `.md` 를 올린다. 표·체크박스·취소선·자동 링크·코드 블록·제목 앵커(`#제목`)를 지원하고,
  맨 위 frontmatter 는 숨긴다. 제목은 직접 입력 → 첫 `# 제목` → 파일명 순서. 댓글·폴더·제자리 수정은 HTML 과 같다.
  Mermaid·코드 색칠·Obsidian 문법(`[[링크]]`)은 아직 지원하지 않는다.
- **API**: POST/PUT `/api/artifacts` 에 `html` 대신 `markdown` 필드(둘 중 정확히 하나, 5MB). 목록의 `sourceFormat` 이 `html`/`md`.
- **저장**: `artifacts.html` 에는 올린 원문을 두고 형식만 `source_format` 에 적는다(Flyway V12). 화면용 HTML 은 볼 때
  `MarkdownRenderer`(commonmark-java)가 만든다. 그래서 문서 모양(`markdown-document.css`)을 고치면 이미 올린 md 에도 적용된다.
- 변환한 문서도 HTML 아티팩트와 같은 CSP `sandbox allow-scripts` 로만 서빙한다.
- 대시보드는 자산과 함께 올릴 때 본문을 파일 파트로 보낸다. 글자 필드로 보내면 브라우저가 줄바꿈을 CRLF 로 바꿔 원본이 달라진다.

### envector nightly 추이 리포트 (v0.0.110, 표 v0.0.111, 원인 PR 댓글 v0.0.113)

envector nightly 는 하룻밤에 #sol-dev-alarm 에 글 4개를 올린다. 매일 09:00(KST, 주말 포함) 봇이 지난 7일치를 다시 읽어
가장 최근 nightly 를 이전 nightly 들과 비교하고, 그 결과를 같은 채널에 새 글로 올린다.

글은 머리말(비교 기간·데이터셋·링크·버전) → AI 요약(최대 6줄) → 표 3개 순서다(v0.0.111, 처음에는 줄글 목록이라 읽기 어려웠다).

| 표 | 행 × 열 | 칸 |
|---|---|---|
| 속도·정확도 | 벤치마크 × QPS·latency p95/p99·load_dur·recall | 값(이전 중앙값 대비 변화율). 기준을 넘으면 🔴 나빠짐 / 🟢 좋아짐 |
| 메모리 peak (MiB) | 서비스 × 시나리오 | 값. 기준을 넘은 칸만 변화율 |
| CPU 평균 / 최대 (cores) | 서비스 × 시나리오 | `평균 / 최대`. 기준을 넘은 칸만 변화율 |

자원 표에는 많이 쓰는 8개 서비스와 크게 바뀐 서비스만 넣는다. export·import 시간과 실패한 인덱스 수는 속도 표 아래 한 줄이다.
표는 Slack `table` 블록이고 숫자는 모두 Java(`NightlyReportBlocks`)가 채운다. 원본 글이 통째로 붙지 않게 링크 미리보기는 끈다.

| 알림 글 | 읽는 값 |
|---|---|
| `Run Success - ci-runner@…, k3s-client-decrypt` 스레드의 Benchmark Result | Dataset, QPS, latency p95/p99, load_dur, recall |
| `… k3s-kms-decrypt` 스레드 | 같음 |
| `Nightly k3s export/import test passed` | 번들 크기, export·import 소요 시간, failed_indexes |
| `Nightly k3s resource report … — vdb-k3s: success` 스레드 (table 블록) | 시나리오(vdb-client / vdb-kms / export-import)별 서비스의 memory peak, CPU avg/peak |

- **기록은 DB 에 쌓지 않는다.** 원본이 채널에 남아 있으니 매번 지난 7일치를 다시 읽는다(하루 Slack API 약 30회).
  새 테이블·보관 기간 정리가 없고, 배포 첫날부터 지난 기록이 채워진다.
- 한 nightly = resource report + 같은 run id 의 export/import + 그 앞 3시간 안의 벤치마크 글. **resource report 가 없는 밤은
  export/import 글을 기준으로 센다**(v0.0.111 — v0.0.110 은 이런 밤을 빠뜨렸다). run id 가 다른 글은 짝짓지 않고, 같은 날
  앞선 run 이 있으면(수동 재실행) 그 run 의 export/import 뒤부터만 벤치마크로 본다.
- **같은 데이터셋끼리만 비교한다.** 1,000,000 vectors 와 10,000 vectors 처럼 크기가 다른 run 은 서로 비교하지 않는다.
- 변화량은 Java 가 계산한다. 기준값은 이전 nightly 들의 **중앙값**(하루 튄 값에 끌려가지 않게)이고, 아래를 넘으면
  "크게 바뀜"이다. CPU·메모리는 작은 값의 잡음(0.00 → 0.01 core)을 거르려고 절대 차이 하한도 함께 본다.

  | 지표 | 기준 (설정 `nightly-report.thresholds.*`) |
  |---|---|
  | 속도 — QPS(높을수록 좋음), latency·load_dur·export/import 시간(낮을수록 좋음) | ±10% |
  | CPU avg/peak | ±20% 이면서 0.1 core 이상 |
  | memory peak | ±15% 이면서 50 MiB 이상 |
  | recall | ±0.01 |
- 요약은 `claude -p --model claude-opus-5-6 --effort medium` 이 쓴다(도구·MCP 없이 한 번만, `prompts/nightly-trend-report.md`).
  모델에는 계산을 시키지 않고 주어진 숫자만 쓰게 한다. 알림 글은 `<data>` 로 감싸 그 안의 지시를 따르지 않게 한다.
  실측: 7,983자 입력에 8초. CLI(2.1.322)가 새 모델 이름을 몰라 stderr 에 `unrecognized_model` 경고를 내지만 응답은 정상이다.
- 실패 처리
  - 지난 24시간 안에 nightly 결과가 없으면 `:warning: 지난밤 nightly 결과가 없어요 (마지막: …)` 한 줄.
  - 지난밤 자원 기록만 없으면 속도 표는 올리고, 메모리·CPU 표가 빠졌다고 머리말에 적는다.
  - 모델이 실패하면(180초 타임아웃, 2회) 요약 자리에 그 사실을 적고 표는 그대로 올린다.
  - Slack 이 표 블록을 거절하면(`ok:false`) 요약과 "기준을 넘은 변화" 목록을 텍스트 글로 다시 올린다.
  - Slack 읽기가 실패하면 경고 한 줄 — 아침에 글이 없으면 꺼진 건지 nightly 가 안 돈 건지 구분할 수 없어서.
- 수동 실행(관리자): `POST /api/admin/nightly-report/run` 에 `{"dryRunUser":"U…"}` 를 주면 그 사람 DM 으로만,
  본문 없이 부르면 채널에 올린다.
- 설정(`application.yml` 의 `nightly-report.*`): `NIGHTLY_REPORT_ENABLED`(true), `NIGHTLY_REPORT_CRON`(`0 0 9 * * *`),
  `NIGHTLY_REPORT_CHANNEL`·`NIGHTLY_REPORT_BOT_IDS`(비면 `ci-alert` 의 채널·알림 앱), `NIGHTLY_REPORT_MODEL`(`claude-opus-5-6`),
  `NIGHTLY_REPORT_EFFORT`(`medium`), `NIGHTLY_REPORT_LOOKBACK_DAYS`(7), `NIGHTLY_REPORT_TIMEOUT_SECONDS`(180).
- **관련 있어 보이는 PR 댓글 (v0.0.113)**: 크게 바뀐 값이 있으면 리포트 글의 스레드에 댓글 하나를 단다. 좋아진 것과 나빠진 것을
  나눠서 PR 링크, 어떤 수정이었는지, 왜 관련 있어 보이는지, 가능성(높음·보통·낮음)을 적는다. **추정이지 확정된 원인이 아니다.**
  1. `NightlyShift` — 지표마다 지금 수준이 시작된 밤을 찾고, 바로 앞 비교 대상 밤과 `commit`·`server` 버전을 비교한다.
     버전이 같으면 PR 때문일 수 없으므로 GitHub 과 모델을 부르지 않고 그렇게 적는다.
  2. `NightlyPrCollector` — GitHub compare 로 두 버전 사이의 PR 을 모은다. 서브모듈(HE-KMS, evi, HE-KMS 안의 evi)이 바뀌었으면
     그 레포의 PR 까지 따라간다. 문서·테스트·CI 만 바꾼 PR 은 뺀다(nightly 워크플로는 측정 조건을 바꿀 수 있어 남긴다).
  3. `NightlyCauseAnalyzer` — PR 설명과 diff 앞부분을 모델에 주고 JSON 으로 받는다(`prompts/nightly-cause.md`).
     후보에 없는 PR 은 버리고, 제목·링크는 GitHub 값을 쓴다. 맞는 PR 이 없으면 "못 찾음"으로 적는다.
  - 본문을 먼저 올리고 댓글을 만든다(실측 PR 60여 개에 약 80초). GitHub·모델이 실패해도 본문은 그대로이고, 댓글에 실패했다고 적는다.
  - GitHub 은 `GITHUB_ALERT_TOKEN` 으로 읽는다. license-manager·enword 레포는 따라가지 않는다.
  - 설정: `NIGHTLY_REPORT_CAUSES_ENABLED`(true), `…_REPO`(`envector`), `…_MAX_PULLS`(60), `…_MAX_CHARS`(120000), `…_PROMPT_FILE`.
- 함께 고친 것: Slack WebClient 의 응답 버퍼를 8MB 로 늘렸다. 블록이 든 `conversations.history` 200건 한 페이지가 기본 256KB 를
  넘어 `DataBufferLimitException` 이 났다.

### scrum 리포트를 변경분만 (v0.0.109)

`@지라 scrum` 이 사람별 진행 중·해야 할 일을 전부 나열해(현재 스프린트 기준 189줄) 스탠드업에서 읽기 어려웠다.
이제 **직전 평일 11:00 ~ 오늘 10:15**(KST) 사이에 바뀐 이슈만 사람별로 보여 준다(같은 날 실측 36줄).
- 기간: 월요일은 금요일 11:00부터. 10:15 전에 부르면 지금까지. 공휴일은 따로 계산하지 않는다.
  10:15~11:00(스탠드업 시간)의 변경은 어느 날 리포트에도 들어가지 않는다.
  `SCRUM_WINDOW_START`(기본 `11:00`), `SCRUM_WINDOW_END`(기본 `10:15`)로 바꿀 수 있다. 형식이 틀리면 기동이 멈춘다.
- 데이터: DB 에는 현재 상태만 있어 "무엇이 무엇으로" 바뀌었는지 모른다. Jira 변경 기록을 읽는다.
  - 스프린트 이슈 API 에 `jql=updated >= -Nm`, `expand=changelog` 를 붙여 기간 안에 수정된 이슈만 한 번에 받는다.
    상대 분이라 Jira 계정 시간대와 무관하다.
  - 상태는 **id** 로 비교하고, `/rest/api/3/status`(5분 캐시)로 분류와 이름을 찾는다. 이 사이트는 이슈 필드의 상태
    이름은 한국어(완료, 검토 중), 변경 기록의 상태 이름은 영어(Done, In Review)라 이름으로는 맞지 않는다.
- 보여 주는 변경 (이슈마다 기간 안 기록을 첫 값 → 마지막 값으로 접는다. 갔다가 돌아온 것은 빠진다)

  | 아이콘 | 뜻 |
  |---|---|
  | :white_check_mark: | 완료 분류로 이동 |
  | :hammer: | 해야 할 일 → 진행 중 분류 (시작) |
  | :arrows_counterclockwise: | 그 밖의 상태 이동 (예: 진행 중 → 검토 중) |
  | :new: | 기간 안에 생성됐거나 이 스프린트에 들어옴 |
  | :busts_in_silhouette: | 담당자 변경 |
  | :pencil2: | SP 변경 |
- 사람은 기간이 끝난 시점의 담당자로 묶는다. 미완료 이슈가 있는데 변경이 없는 사람은 "변경 없음:" 한 줄로 쓴다.
- 바닥 줄: 스프린트 완료/전체 SP(DB)와 기간 중 완료된 상위 이슈 SP.
- Jira 변경 기록을 못 가져오면 경고와 함께 전체 리포트로 대신한다(빈 목록을 "변경 없음"으로 보고하지 않는다).
  상태 목록만 못 가져오면 변경 리포트는 내되 상태 이름은 변경 기록 것으로, 아이콘은 일반 이동으로 보인다.
- 기존 전체 목록은 `@지라 scrum 전체`(`scrum all`, `스크럼 전체`)로 남겼다.

### 리뷰 화면에서 시리즈의 다른 편으로 넘어가기 (v0.0.108)

여러 편으로 나눠 올린 아티팩트(예: 1~7편, 각 편 상단에 `../44/` 같은 목차 링크)를 리뷰 화면에서 볼 때,
목차를 누르면 다른 편에서 단 댓글이 첫 편에 모이고 "⚠ 원문 위치를 찾을 수 없음"으로 보이던 문제.
- 원인: 목차를 누르면 리뷰 iframe 안 문서만 `/artifacts/view/44/` 로 바뀌었다. 리뷰 페이지는 계속 URL 의 id(43)로
  댓글을 읽어 44편 문서에 붙였고, 44편에서 새로 단 댓글도 43편으로 저장했다.
- 수정
  - 서버가 주입하는 댓글 에이전트 태그에 그 문서의 id 를 싣는다(`data-artifact-id`).
  - 에이전트는 같은 사이트의 다른 아티팩트 링크(`/artifacts/view/<n>/`) 클릭을 막고 리뷰 페이지에 알린다.
    리뷰 페이지는 그 편의 리뷰 화면(`?id=<n>`)으로 넘어간다. 뒤로가기로 이전 편에 돌아온다.
  - 안전망: iframe 문서가 어떤 경로로든 다른 아티팩트가 되면(에이전트의 `ready` 에 실린 id 가 다르면), 리뷰 페이지는
    댓글을 보내지 않고 그 편의 리뷰 화면으로 바로 넘어간다.
  - 작성 중인 댓글이 있으면 넘어가기 전에 확인한다.
  - 같은 편 링크, `#앵커`, 외부 링크, ⌘/Ctrl 클릭, 문서 자체 스크립트가 처리한 클릭은 그대로 둔다.
- 이미 한 편에 잘못 저장된 댓글은 운영 DB 에서 인용문으로 원래 편을 찾아 옮겼다(일회성, 저장소에는 없음).

### Safari 에서 임베드 Grafana 가 ngrok 경고 페이지에 막히던 문제 (v0.0.107)

Safari 26 에서 [CI 러너] 탭을 열면 iframe 안에 ngrok "Visit Site" 가 다시 뜨고, 누른 뒤에도 "Grafana has failed to
load its application files" 가 났다. ngrok 요청 기록(에이전트 인스펙터)으로 확인한 원인:
- ngrok 무료 플랜은 경고 통과 쿠키 `abuse_interstitial` 이 없는 브라우저 요청을 경고 페이지(ERR_NGROK_6024, 200
  text/html)로 바꾼다. 쿠키는 "Visit Site" 를 누를 때 ngrok 스크립트가 JS 로 심는다(`SameSite=None`, 7일).
- Safari 는 그 쿠키를 최상위 문서·스크립트에는 붙였지만 `fetch` 요청과 iframe 안 요청에는 붙이지 않았다.
  우리 코드의 요청은 v0.0.89 부터 `ngrok-skip-browser-warning` 헤더로 우회하지만, Grafana 가 직접 하는 요청에는
  헤더를 붙일 수 없어 JS 가 경고 HTML 로 바뀌었다. 401 은 없었다(인증 문제 아님).
- ngrok 엣지는 쿠키 **값이 호스트 이름인지만** 본다(값이 틀리면 경고).

수정: Go 봇(`DashboardProxy`)이 ngrok 무료 도메인(`*.ngrok-free.dev`, `*.ngrok-free.app`)으로 들어온 요청의 응답에
같은 이름의 쿠키를 `Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=1년` 으로 다시 심는다. 서버가 심은 1st-party
쿠키라 Safari 도 같은 사이트의 모든 요청에 붙인다. 도메인은 코드에 없고 요청의 Host 를 쓴다.
- 부수 효과: 한 번 들어온 브라우저는 7일마다 "Visit Site" 를 다시 누르지 않아도 된다.
- 한계: 브라우저의 맨 첫 요청은 이 서버에 오기 전에 ngrok 이 막으므로 경고 한 번은 남는다. ngrok 이 공식 문서화한
  우회(헤더·유료 플랜)가 아니라 쿠키 형식에 기대므로, ngrok 이 형식을 바꾸면 v0.0.106 이전 상태로 돌아간다.

### 분류기 시스템 오류 안내 (v0.0.106)

v0.0.105 이전에는 분류기가 결과를 못 내도(CLI 실패·타임아웃·응답 파싱 실패) "이해하지 못했어요"로 답해서, 사용자는
문장 문제로 생각했고 장애가 4일 동안 드러나지 않았다. 이제 두 경우를 나눈다.

| 경우 | 답 | `intent_failures.error_type` |
|---|---|---|
| 분류기가 답했지만 unknown·신뢰도 0.6 미만 | 지금처럼 "이해하지 못했어요" | `LOW_CONFIDENCE` / `UNKNOWN_INTENT` / `UNKNOWN_THREAD_ACTION` |
| 분류기가 결과를 못 냄(의도 분류는 3회 재시도 후) | ":warning: 지금 요청을 처리하지 못했어요(시스템 오류). 잠시 후 다시 시도해 주세요. `<@운영자>` 확인해주세요." | `CLASSIFIER_ERROR` |

- 의도 분류(`IntentClassifierImpl`)와 스레드 액션 분류(`ThreadActionClassifierImpl`) 둘 다 해당한다.
- 운영자: `OPS_NOTIFY_USER`(Slack user ID). 비우면 `FEATURE_REQUEST_NOTIFY_USER`(기능 요청 DM 관리자)를 쓰고, 둘 다 비면 태그 없이 안내만 한다.
  `NOTIFY_MENTION=PLAIN` 은 이슈 알림용이라 이 태그에는 적용하지 않는다.

### 기동 시 프롬프트 점검 (v0.0.105)

봇은 프롬프트(`prompts/*.md`)를 작업 폴더 기준 상대 경로로 찾는다. 2026-11-19 JDK 워치독이 cron(작업 폴더 = 홈)에서
봇을 재시작하자 모든 `claude` 호출이 `System prompt file not found` 로 바로 끝났다. health 는 UP 이어서 4일 동안
드러나지 않았고, `@지라` 자연어 요청은 "이해하지 못했어요"로만 답했다(lessons L27).
- `StartupEnvValidator` 가 필수 환경변수 다음으로 작업 폴더의 `prompts/` 와, 환경변수로 바꿀 수 있는 프롬프트 4개
  (`claude.intent.prompt-file`, `ci-alert.fix.prompt-file`, `ci-alert.code-fix.prompt-file`,
  `ci-alert.code-fix.go-check-prompt-file`)가 있는지 본다. 없으면 작업 폴더와 없는 파일을 적고 기동을 멈춘다.
  DB·Flyway 보다 먼저 실행된다.
- `scripts/jdk-watchdog.sh` 는 재시작 전에 앱 폴더로 `cd` 한다. `start.sh` 는 원래 그렇게 한다.
- Docker 이미지는 `WORKDIR /app` 에 `prompts` 를 복사하므로 영향 없다. 직접 띄울 때는 레포 루트에서 `java -jar build/libs/…` 로 실행한다.

### 대시보드 임베드 탭 + Grafana 프록시 (v0.0.104)

대시보드 상위 탭 [지라봇 | 아티팩트] 뒤에 **서버 `.env` 에 적은 화면을 iframe 탭으로** 붙인다. 이 레포에는 범용 기능만 있고,
어떤 화면을 붙일지는 서버 설정에만 둔다. 둘 다 비어 있으면 탭도 프록시도 없다.

```
DASHBOARD_EMBED_TABS="라벨|/경로;라벨|/경로"     # 같은 출처 경로만 (/ 로 시작, //·\·스킴 금지, 최대 10개)
DASHBOARD_GRAFANA_URL=http://127.0.0.1:3001     # /grafana/** 를 넘길 Grafana (비면 404)
```

- **탭**: 프런트가 `/api/dashboard/embed-tabs` 로 목록을 받아 상위 탭과 iframe 패널을 만든다. iframe 은 탭을 처음 열 때
  불러오고, 화면 높이에 맞추며, 본문 폭 제한을 푼다. 잘못된 항목은 기동 로그에 경고만 남기고 건너뛴다.
- **`/grafana/**` 프록시** (`GrafanaProxyController`): 대시보드 로그인 필수(관리자·일반 사용자 모두). 경로·쿼리·본문을 그대로
  스트리밍으로 넘기되 sol 로그인 자격 증명(`Authorization`)과 쿠키는 Grafana 로 보내지 않고, Grafana 의 `Set-Cookie` 도 버린다.
  리다이렉트는 따라가지 않고 브라우저로 돌려준다. Grafana 가 꺼져 있으면 502, 60초 넘게 응답이 없으면 504.
  Go 봇 터널 화이트리스트에 `/grafana/` 추가.
- **Grafana 쪽 설정**: `127.0.0.1` 에서만 열고, `root_url` 을 `https://<도메인>/grafana/` 로, `serve_from_sub_path`·
  `allow_embedding` 을 켜고 익명 Viewer 로 둔다(바깥 로그인은 대시보드가 맡는다). Tomcat 은 쿼리의 `[ ] { } |` 를 받아 주도록
  `relaxed-query-chars` 를 설정했다.

### 3번 이상 연속 실패하면 수정 PR 까지 (v0.0.100)

같은 워크플로가 같은 브랜치에서 3번 이상 연속 실패하면, 분석 답글(또는 "같은 실패예요" 답글) 뒤에 수정 단계가 돈다.

1. 봇이 올린 열린 PR 이 있으면(본문 표식 `sol-ci-fix key=<repo>/<workflowId>@<branch>`) 그 PR 을 링크한다.
2. 24시간 안에 같은 워크플로를 이미 시도했으면 그 결과(PR 링크, "레포 수정으로는 못 고침")를 한 줄로 다시 보여 준다. 에이전트는 돌지 않는다.
   단, 앞선 결과가 PR 이 아니었고("못 고침"·실패 등) 그 뒤 사람이 실패한 워크플로 파일을 바꾸는 PR 을 열었으면, 옛 결론 대신 그 PR 을 "이 실패를 고치는지 확인해 주세요"로 알린다(v0.0.101). 봇 PR 은 제외하고, 관련 여부는 파일 경로로만 본다.
3. 이 알림 뒤의 실행이 이미 성공했으면 건너뛴다.
4. 그 밖에는 Opus 에이전트(`claude-opus-5-5`, `--effort high`)가 격리 컨테이너에서 실패한 브랜치의 작업 사본을 보며 원인을 다시 분석한다. 답은 셋 중 하나다.
   - **이미 고치는 PR 이 있다**: 봇이 보여 준 열린 PR 목록(제목·본문 앞부분·변경 파일)에 있는 번호일 때만 링크한다.
   - **레포 수정으로 못 고친다**(시크릿 만료, 러너·외부 서비스 문제): PR 없이 원인과 사람이 할 조치를 단다.
   - **고쳤다**: `DiffGuard` 가 변경 범위를 검사하고, 통과하면 `bot/ci-fix-<워크플로>-<지문 8자>` 브랜치로 push 해 실패한 브랜치를 base 로 PR 을 만든다. 자동 머지는 없다.

- 변경 범위(`DiffGuard.Policy.code`): 삭제·심볼릭 링크·권한 변경·바이너리 거부. `.env*`·키 파일·`.claude/`·`CLAUDE.md`·`AGENTS.md`·`.gitmodules`·`CODEOWNERS` 거부. `.github/` 는 `workflows/` 와 `actions/` 만. 상한은 300줄·10파일.
  - 추가된 줄에 `continue-on-error: true` 나 `|| true` 가 있으면 거부한다. 실패를 숨기는 수정을 막기 위해서다.
- 워크플로 파일(`.github/workflows/*`)을 고친 브랜치는 `GITHUB_ALERT_TOKEN` 에 **Workflows: Read and write** 권한이 있어야 push 된다. 없으면 PR 대신 스레드에 원인과 diff 를 단다.
- SBOM 수정과 달리 이 서버에서 수정 결과를 다시 돌려 볼 수 없다. 검증은 그 PR 의 CI 가 하고, PR 본문에 그렇게 적는다.
- 수정 단계는 알림 처리 스레드에서 차례로 돈다(최대 30분). 그동안 온 알림은 줄을 선다.
- 에이전트 이미지에 `actionlint`·`python3`·`make` 를 넣었고 기본 태그를 `jirabot-fix-agent:2` 로 올렸다. 이미지가 없으면 봇이 처음 한 번 빌드한다.
- 설정(`ci-alert.code-fix.*`): `CI_ALERT_CODE_FIX_ENABLED`(true), `_MIN_STREAK`(3), `_MODEL`(`claude-opus-5-5`), `_EFFORT`(`high`), `_TIMEOUT_MINUTES`(30), `_MAX_TURNS`(100), `_MAX_DIFF_LINES`(300), `_MAX_FILES`(10), `_COOLDOWN_HOURS`(24), `_MAX_OPEN_PRS`(20). `CLAUDE_CODE_OAUTH_TOKEN` 이 비면 꺼진다.
- 재처리: `POST /api/admin/ci-alerts/replay {"runUrl"|"ts", "dryRunUser", "fix": true}` — `fix: true` 면 연속 횟수와 상관없이 수정 단계를 돌린다. dry-run 이면 push 없이 원인과 diff 만 DM 으로 온다.
- DB: `ci_alerts` 에 `fix_key`, `fix_status`, `fix_detail` 추가(V11).

### Go 검사 실패는 첫 알림부터 수정 PR (v0.0.103)

envector 의 `release.yaml` `Go checks` 잡에서 **`Go version check`** 나 **`Go vulnerability check (govulncheck)`** 가 실패하면, 연속 횟수와 상관없이 위 수정 단계를 "Go 검사 모드"로 돌린다.
판단은 알림 제목이 아니라 GitHub 의 실패 step 이름으로 한다. `gosec`·`go-licenses` 는 고치는 방법이 기계적이지 않아 대상이 아니다(지금처럼 분석 + 3번 연속 규칙).

- SBOM 실패와 같이 오면 SBOM 답글·SBOM 수정 뒤에, Go 검사만 실패하면 분석 답글 뒤에 돈다. 에이전트에게는 Go 검사 job 의 로그만 보여 준다.
- key 는 `<repo>/go-checks@<branch>` 라 워크플로 연속 실패 수정과 따로 센다. 24시간 재사용 중에 사람이 `go.mod` 를 바꾸는 PR 을 열면 그 PR 을 링크한다.
- 에이전트(Opus high, 프롬프트 `prompts/go-check-fix-agent.md`)는 먼저 워크플로의 검사 명령을 브랜치 HEAD 에서 다시 돌린다. 이미 통과하면 "이미 고쳐졌어요"로 끝난다.
  - Go 버전: 검사 스크립트가 보는 모든 고정값(go.mod, `ARG GO_VERSION`, `golang:<ver>@sha256:` 이미지)을 올린다. 이미지 digest 는 레지스트리 API 로 조회한다.
  - govulncheck: 모듈은 `go get <mod>@<fixed>` + `go mod tidy`, 표준 라이브러리는 Go 버전 올리기.
  - 바이너리 해시 같은 고정 결과물은 이전 버전으로 다시 빌드해 기존 해시가 그대로 나올 때만 갱신한다. 아니면 PR 본문 `## 남은 일` 에 적는다.
- 브랜치 `bot/go-checks-<지문 8자>`, 파일 상한 30개(Go 버전 하나 올리는 데 go.mod·Dockerfile·고정값이 20곳 가까이 바뀐다).
- 설정: `ci-alert.code-fix.go-check-steps`, `CI_ALERT_GO_CHECK_PROMPT_FILE`, `CI_ALERT_GO_CHECK_MAX_FILES`(30).
- 재처리에 `"atRunCommit": true`(dry-run 전용)를 주면 에이전트가 브랜치 HEAD 대신 실패한 run 의 커밋에서 돈다. 이미 고쳐진 뒤에 수정 경로를 시험할 때 쓴다.

### 이미 반영된 수정은 에이전트 없이 건너뜀 (v0.0.98)

- 에이전트를 돌리기 전에 기본 브랜치를 그대로 검사한다. Go 모듈은 grype, Go 자체는 Dockerfile 고정값으로 본다.
  - 대상이 이미 사라졌으면 "기본 브랜치에 이미 반영돼 있어요"로 건너뛴다. 알림 뒤에 수정 PR 이 머지된 경우다.
  - 예: envector #2791 머지 뒤의 재처리에서 에이전트가 6분 돌던 것을 없앴다.
  - 검사할 수 없는 대상이 하나라도 있으면 건너뛰지 않는다. deb 같은 이미지 패키지, require 하는 go.mod 가 없는 모듈, Go 고정값이 없는 레포가 그렇다.
- 에이전트가 "변경 없음"이라고 답하면 파일이 바뀌어 있어도 PR 을 만들지 않는다.
- DiffGuard 는 go.sum 만 바뀐 변경을 거부한다. 의존성 버전이 그대로라 수정이 아니다.

### 서브모듈은 팀의 업데이트 PR 을 찾아 알림 (v0.0.97)

- HE-KMS 같은 서브모듈 소유 취약점이 그 레포에서 이미 고쳐졌으면, 봇은 envector 의 서브모듈 PR 을 **만들지 않는다**.
  - 팀 워크플로(`update_submodule.yaml`)가 HE-KMS main push 때마다 `update_<component>_commit_<base>` PR 을 만들거나 갱신하고, proto 코드도 다시 생성한다.
  - 봇이 따로 만들면 그 PR 과 겹친다(#2796 ↔ #2744).
- 열린 PR 중 `external/<레포>` 핀이 수정 커밋을 포함하는 PR 을 찾는다(팀 PR 먼저, 사람 PR 도). 포함 여부는 compare API로 본다.
  - 찾으면 "🔁 서브모듈 업데이트 PR #N 에 수정이 들어 있어요"를 단다.
  - 없으면 "⏳ … 업데이트 PR 이 없어요"와 `update_submodule` 워크플로 링크만 단다.
- base 브랜치 핀에 이미 수정이 들어 있으면 건너뛴다(알림이 그 전 커밋의 빌드).
- 소유 레포의 수정 PR 은 봇 표식뿐 아니라 제목·본문에 취약점 ID 가 있는 사람 PR 도 인정한다.

### 알림 분석·SBOM 수정은 Sonnet 5 (v0.0.96)

- `ci-alert.model`(`CI_ALERT_MODEL`, 기본 `claude-sonnet-5`)을 새로 두었다. CI 실패 원인 분석과 SBOM 수정 에이전트가 이 모델을 쓴다.
  - 수정 에이전트만 다르게 하려면 `CI_ALERT_FIX_MODEL`을 준다. 주지 않으면 `ci-alert.model`을 따른다.
  - 둘 다 비면 봇 기본 모델(`claude.model`)을 쓴다.
- Jira 이슈 생성 같은 봇의 다른 기능은 `claude.model`(Sonnet 4.6) 그대로다. 그쪽은 20초 시간 제한이 그 모델에 맞춰져 있다.
- 봇의 모든 `claude -p` 호출(분류기·원인 분석)에 `--strict-mcp-config --mcp-config {"mcpServers":{}}`를 붙였다.
  - `--tools ""`는 내장 도구만 뺀다. 서버 계정의 claude.ai 커넥터(Jira·Slack 쓰기 등)와 플러그인 MCP 도구 88개는 그대로 노출되고 있었다.
  - 실측으로 호출당 프롬프트가 54,141 토큰에서 8,182 토큰으로 줄었다. CI 로그 같은 외부 입력이 도구를 부를 여지도 없어진다.
  - SBOM 수정 에이전트도 같은 플래그로 대상 레포의 `.mcp.json`을 무시한다.
- CI 분석이 실패하면 CLI가 stdout JSON으로 낸 오류(`subtype`·`result`)까지 로그에 남긴다.

### 알림 채널을 nightly·벤치마크 채널과 합침 (v0.0.95)

- 배경: 벤치마크 채널을 CI 알림 채널로 합쳤다. 각 레포의 `SLACK_CHANNEL_ID` 시크릿을 CI 알림 채널 ID로 바꿨고, 토큰은 그대로 쓴다.
  그래서 같은 알림 앱이 nightly 결과·러너 대기 알림도 이 채널에 올리고, 그 글에도 run 링크가 있다.
- 실패 알림 워크플로 두 개의 제목만 처리한다.
  - `main-ci-failure-alert.yaml`: `:rotating_light: *<workflow> failed on <branch>* (<org>/<repo>)`
  - `sbom-failure-alert.yaml`: `*SBOM pipeline failed on …*`, `*SBOM pipeline and Go checks failed on …*`, `*Go checks failed on …*` (v0.0.102), `…possible SBOM failure)*`. Go 검사만 실패한 알림은 `/fix-sbom-cve` 안내가 없어 일반 CI 실패로 분석한다.
  - nightly 실패·성공, 러너 대기 알림은 무시한다(DB에도 남기지 않음).
- 제목이 맞아도 GitHub에 실패한 job이 없고 run이 실패로 끝나지 않았으면(성공·진행 중) 답글 없이 `SKIPPED` 처리한다.
  실패한 run인데 job 정보가 없는 경우(`startup_failure` 등)는 예전처럼 분석한다.

### SBOM 취약점 자동 수정 PR (v0.0.94)

SBOM 취약점 표를 답한 뒤, 고칠 수 있는 항목이 있으면 **고칠 레포마다 수정 PR 을 자동으로 만들고** 스레드에 링크를 단다
(처음엔 "🔧 수정 PR 만드는 중" 답글을 달고, 끝나면 그 답글을 결과로 바꾼다).

1. **중복 확인**: 그 레포의 열린 PR(사람이 만든 것 포함) 제목·본문에 같은 취약점 ID 가 있으면 새로 만들지 않고 링크만 단다.
2. **작업 사본** (`FixWorkspace`): `clone --depth 1` → go.mod `replace` 가 가리키는 서브모듈은 토큰으로 받을 수 있으면 고정 커밋으로,
   비공개라 못 받으면 빈 go.mod 로 대신 → `.git` 을 뺀 작업 트리만 에이전트용으로 복사.
3. **에이전트** (`FixAgentRunner`, `docker/fix-agent`): 격리된 컨테이너에서 `claude -p`(Claude Code) 가 정해진 취약점만 최소 변경으로 고친다
   (`prompts/sbom-fix-agent.md` — Go 모듈 `go get`, Go 버전은 Dockerfile 고정값과 go.dev sha256, deb 는 레포의 fix-sbom-cve 스킬).
   컨테이너에는 작업 트리와 `CLAUDE_CODE_OAUTH_TOKEN` 만 들어간다 — GitHub 토큰·`.env`·`.git` 없음.
4. **봇 검증** (결정적): `DiffGuard`(go.mod·go.sum·Dockerfile 만 허용, 삭제·심볼릭 링크·권한 변경·400줄 초과 거부),
   `FixVerifier`(grype `dir:` 재검사로 대상 Go 모듈 취약점이 사라졌는지, Go 고정값 sha256 이 go.dev 와 같은지).
   남으면 남은 항목을 알려주고 에이전트를 한 번 더 돌린다(다른 버전 계열 문제 — 예: grpc 1.83.1 → 1.83.2).
5. **PR**: 봇이 커밋·push(`GITHUB_ALERT_TOKEN`)하고 팀 형식(문제/채택한 해결 방안/검증 방법) 본문으로 PR 을 연다. 자동 머지는 없다.
- KMS 이미지 취약점은 HE-KMS 에서 고치고, 그 PR 이 머지된 뒤에도 envector 알림에 남으면 envector 의 `external/HE-KMS` 서브모듈만
  올리는 PR 을 에이전트 없이(Git Data API) 만든다.
- 설정: `CLAUDE_CODE_OAUTH_TOKEN`(`claude setup-token` 으로 만든 CI 용 토큰 — 서버의 claude 로그인과 별개. 같은 로그인을 컨테이너가
  갱신하면 봇의 분류기가 끊길 수 있어 분리), 비면 자동 수정만 꺼진다. `CI_ALERT_FIX_*` 로 모델·시간·재시도 횟수 조정.
- 재처리: `POST /api/admin/ci-alerts/replay {"runUrl"|"ts", "dryRunUser", "fix": true}` — dry-run 이면 push 없이 diff 만 DM.

### grype 실패는 알림 제목과 관계없이 취약점 표로 (v0.0.93)

- 취약점 표를 낼지는 알림 제목("SBOM pipeline failed")이 아니라 **GitHub 가 알려준 실패 step 이름**으로 정한다.
  grype 단계(`Generate SBOM and Grype JSON`, `NVD CVSS gate (via Grype JSON)`)가 실패했으면 일반 CI 알림 제목
  (예: HE-KMS 의 `HE-KMS release failed on main`)으로 와도 아티팩트를 읽어 표로 답한다.
- 아티팩트 이름 `sbom`(HE-KMS release.yaml, grype JSON 과 SBOM 이 함께 들어 있음)도 읽는다.
- 재처리 API 에 `{"runUrl": "<run 링크>", "dryRunUser": "<Slack user id>"}` 추가 — 알림 메시지가 없는 run 도
  DM 으로 미리 돌려볼 수 있다.
- 짝 PR: HE-KMS `main-ci-failure-alert.yaml` 감시 목록에 `HE-KMS release` 추가(그동안 release 실패는 알림이 없었음).
- heracles 도 같은 경로: 배포 tar.gz 를 `scripts/ci/sbom/scan_archives.sh`(syft+grype, envector 와 같은 옵션)로 검사해
  `grype-<product>` 아티팩트로 올리고, 실패하면 기존 `heracles main push` 알림 → 봇이 같은 표로 답한다(heracles PR, 봇 변경 없음).

### SBOM 취약점 상세 답글 (v0.0.92)

SBOM 알림 중 grype 스캔 단계(`Generate SBOM and Grype JSON`, `NVD CVSS gate (via Grype JSON)`)가 실패한 run 이면,
run 의 `grype-*` 아티팩트(grype JSON)를 받아 **고칠 레포별로 "패키지를 몇 버전으로 올리면 되는지"** 를 답글로 단다.

- 기준: grype `matches`(`.grype.yaml` 로 무시된 항목 제외) 중 High/Critical — CI 게이트와 같은 기준.
- 묶음: (패키지, 현재 버전)마다 취약점들의 고칠 버전 중 가장 높은 것을 목표로 한 줄. 목표·취약점이 같은 deb
  패키지(openssl·libssl3t64 등)는 한 줄로 합친다. 고칠 버전은 설치 버전과 메이저.마이너가 같은 것을 우선한다
  (예: openjdk 17.0.19 → 17.0.20, Go stdlib go1.26.2 → 1.26.x).
- 고칠 레포: 이미지 → 레포 매핑(`CI_ALERT_SBOM_IMAGE_OWNERS`, 기본 KMS 이미지 → HE-KMS), 없으면 알림이 온 레포.
- 고칠 버전이 없으면 fix-sbom-cve 스킬의 결정 트리대로 NVD(출처가 NVD 인 점수만) < 7 은 `.grype.yaml` 예외 후보,
  그 외는 사람 판단 필요로 표시.
- 반복: 같은 취약점 집합이면 24시간 안에는 첫 분석 링크만 단다(새 취약점이 생기면 다시 분석).
- 아티팩트가 없거나(워크플로 변경 전 run·만료) 빌드 단계가 실패한 SBOM 알림은 기존 로그 분석으로 처리한다.
- 아티팩트는 envector `release.yaml` 의 `Upload Grype JSON as artifact` step(별도 PR)이 올린다.
- 다음 단계: 수정 PR 자동 생성(v0.0.93).

### CI·SBOM 실패 알림 자동 분석 (v0.0.91)

알림 채널(`CI_ALERT_CHANNEL`)에 알림 앱(`CI_ALERT_BOT_IDS`)이 main CI 실패나 SBOM 실패 알림을 올리면,
**멘션 없이** 봇이 그 알림의 스레드에 원인 분석 답글을 단다.

- 흐름: 알림 본문의 run 링크 → GitHub Actions API로 실패 job·step·로그(마지막 2MB, `##[error]` 주변 발췌),
  커밋 변경 파일, 같은 워크플로의 최근 실행 상태(새로 깨짐 / N번 연속 실패) → `claude -p`(도구 없음,
  `prompts/ci-failure-analysis.md`) → 분류(코드·불안정한 테스트·인프라·설정·외부 의존성·취약점)와 원인·근거·다음 조치.
- 처리 중 👀, 끝나면 ✅ / 반복 🔁 / 실패 ⚠️ 리액션 (`reactions:write` 권한이 없으면 리액션만 건너뜀).
- **반복 알림**: 24시간 안에 같은 원인(레포+워크플로+실패 step+정규화한 에러 줄의 지문)으로 분석한 알림이 있으면
  Claude를 다시 부르지 않고 이전 분석 링크만 단다.
- 중복 방지: `ci_alerts`(Flyway V10)의 `(channel, message_ts)` 유니크 — Slack 재전송·재시작에도 한 번만 처리.
  1시간보다 오래된 알림은 처리하지 않는다. 처리는 전용 단일 스레드(`ciAlertExecutor`)에서 돌아 일반 봇 명령을 막지 않는다.
- 보안: 로그·커밋 메시지는 신뢰할 수 없는 입력으로 `<data>`에 감싸 넘기고, Claude는 도구 없이 한 번만 응답한다.
  답글 형식과 Slack 이스케이프는 Java가 처리한다. 로그 다운로드의 302 대상(서명된 저장소 URL)에는 GitHub 토큰을 보내지 않는다.
- 재처리(관리자): `POST /api/admin/ci-alerts/replay {"ts":"<알림 ts>","dryRunUser":"<Slack user id>"}` —
  `dryRunUser` 를 주면 팀 채널 대신 그 사람 DM으로만 결과를 보낸다(과거 알림으로 분석 품질 확인용).
- 설정: `GITHUB_ALERT_TOKEN`(대상 레포 전용 fine-grained PAT — Actions: Read, 이후 단계용 Contents·Pull requests: Read and write).
  비어 있으면 이 기능만 꺼진다. Slack 앱에는 `message.channels` 이벤트와 `channels:history` 권한이 필요하다.
- 다음 단계: SBOM 취약점 상세(grype 아티팩트) 분석(v0.0.92), 수정 PR 자동 생성(v0.0.93).

### 리뷰 페이지가 시크릿 창에서 잘리던 문제 (v0.0.88)

리뷰 페이지의 아티팩트가 맨 위 150px 만 보이고 댓글(드래그)이 안 되던 문제. 원인: 댓글 에이전트를 외부
`<script src>` 로 불러왔는데, 보안 격리 문서 안의 요청은 타사 요청이라 **시크릿 창(타사 쿠키 차단)** 에서는
ngrok 경고 통과 쿠키가 빠지고 ngrok 이 스크립트 대신 경고 페이지를 돌려줬다.
- 에이전트를 HTML 에 **인라인** 주입 (`<script data-sol-comment-agent>`) — 요청이 없어 쿠키·인증·광고차단 무관.
- 남은 한계: 자산 폴더(page_files)가 있는 아티팩트의 이미지·CSS 는 여전히 별도 요청이라, 타사 쿠키 차단
  브라우저에서는 ngrok 경고 페이지 때문에 빠질 수 있다 → 근본 해결은 ngrok 경고 페이지 제거(유료/자체 도메인).

### 아티팩트 카드 정리 — ⋯ 메뉴 (v0.0.87)

카드 아래 버튼 줄(🔗 링크 복사 · 💬 · ✏️ · 🗑 · 📁 폴더 드롭다운)을 없애고, 카드에는 미리보기·제목·정보와
제목 옆 **⋯ 하나**만 둔다. ⋯ 메뉴: 링크 복사 / 내용 수정 / 폴더 이동(현재 폴더 ✓) / 삭제.
- 댓글은 카드 클릭으로 열리는 리뷰 페이지에서 (💬 개수 배지는 카드에서 제거).
- 폴더 이동은 ⋯ 메뉴 또는 왼쪽 폴더로 드래그 앤 드롭.

### 아티팩트 주제별 폴더 (v0.0.86)

아티팩트 탭 왼쪽에 주제 폴더 목록(📚 전체 / 📥 미분류 / 📁 폴더들)을 두고 폴더별로 정리한다.
- 한 단계 폴더, 아티팩트는 한 폴더에만 속함 (`artifacts.folder_id`, NULL = 미분류). Flyway V9.
- 옮기기: 카드의 ⋯ 메뉴(v0.0.87~, 초기엔 [📁] 드롭다운) 또는 카드를 왼쪽 폴더로 **드래그 앤 드롭** (`PATCH /api/artifacts/{id}/folder`).
- 특정 폴더를 보고 있을 때 업로드하면 그 폴더로 바로 올라감 (업로드 선택 파라미터 `folderId`).
- 폴더 만들기·이름 변경은 로그인한 누구나, **삭제는 관리자만** — 삭제 시 안의 아티팩트는 DB FK
  (`ON DELETE SET NULL`)로 미분류 복귀. 이름은 대소문자 무시 중복 금지, 1~50자.
- 폴더별 개수·필터는 이미 받아온 목록으로 브라우저에서 계산 (추가 요청 없음). 마지막 선택 폴더 기억.

### 기억된 옛 로그인 일괄 무효화 — realm 변경 (v0.0.85)

브라우저는 Basic 로그인 정보를 "사이트 + realm 이름" 단위로 기억해, 폐지된 공용 `sol/sol` 이 남아 있는
사람이 있었다. realm 을 `sol dashboard` → `sol dashboard 2` 로 바꿔 **모든 브라우저에 로그인 창이 새로
뜨게** 했다 (전원 1회 재로그인).
- `.env` `DASHBOARD_AUTH_REALM` 으로 설정 가능 — 앞으로 계정 정책이 바뀌면 값만 바꿔 재시작하면 전원 재로그인.
- Basic 방식 특성상 "접속할 때마다 로그인" 은 불가 (브라우저를 닫을 때까지 기억).

### 대시보드 접속 문제 수정 (v0.0.84)

다른 사람들에게 대시보드가 깨지거나 막혀 보이던 원인 수정 (ngrok 접속 기록으로 확인).
- **`/dashboard`(끝 `/` 없음) 화면 깨짐**: forward 라 주소가 그대로 남아 상대경로 `style.css`·`app.js`
  가 `/style.css`·`/app.js` 로 풀려 404 → CSS·JS 없는 화면. `/dashboard/` 로 redirect 하도록 수정.
- **도메인만 입력하면 "404 page not found"**: Go 봇이 루트 `/` 를 `/dashboard/` 로 redirect (루트 정확
  일치 `/{$}` — 다른 미등록 경로는 계속 404).
- **업로드 스킬**: 폐지된 `sol:sol` 기본값 제거, 본인 계정(`ARTIFACT_SERVER_AUTH`) 필수로 안내.
- 코드로 못 고치는 것: 무료 ngrok 의 첫 방문 경고 페이지 — "Visit Site" 클릭 안내 필요.
  공용 `sol` 계정 폐지 후 계정이 없는 사람은 관리자가 회원 관리 탭에서 만들어 줘야 함.

### 아티팩트 올린 사람 = 로그인 계정 (v0.0.83)

아티팩트 업로드 시 올린 사람을 로그인 계정 이름으로 자동 기록한다 (댓글 v0.0.81 과 같은 규칙).
- 요청의 `author` 는 무시 — 같은 사람이 "김영현"/"yhkim"/"YeongHyeonKim"/빈 값으로 제각각
  기록되던 문제 해소, 사칭 방지.
- 수정(PUT)은 최초 업로더를 유지. 올린 사람이 비어 있던 옛 데이터만 수정한 사람으로 채운다.
- 리뷰 페이지 상단 제목 옆에 "· 올린 사람 이름" 표시 (갤러리 카드에는 기존대로 표시).
- 기존 아티팩트 9건은 실제로 모두 관리자가 올린 것이라 DB 에서 "김영현" 으로 일괄 정리(1회성 데이터 수정).

### 사용자 관리 탭 관리자 전용 (v0.0.82)

대시보드 "사용자 관리" 탭(Slack↔Jira·GitHub↔Jira 매핑, 리마인더/할당알림 토글)을 관리자만 볼 수 있다.
- 탭은 관리자에게만 표시되고, 서버도 `/api/user-mappings/**`·`/api/github-mappings/**` 를 ROLE_ADMIN
  으로 막는다 (일반 사용자 조회·변경 모두 403).
- 일반 사용자의 본인 리마인더 on/off 는 기존처럼 Slack 명령(`@지라 리마인더 on/off`)으로 가능.
- `scripts/register-user-mapping.sh`: v0.0.73 이후 인증이 없어 실패하던 것을 `.env` 관리자 계정으로 인증하도록 수정.

### 댓글 작성자 = 로그인 계정 (v0.0.81)

아티팩트 댓글/답글의 작성자를 직접 입력하지 않는다 — 서버가 로그인 계정의 이름(회원 관리에 등록한 이름,
관리자는 `DASHBOARD_ADMIN_NAME`)으로 정한다. 요청 body 의 `author` 는 무시해 사칭을 막는다.
- 리뷰 페이지의 이름 입력칸·localStorage 제거, 상단에 "👤 내 이름" 표시.
- 이름은 작성 시점 스냅샷으로 저장 — 이후 계정 이름 변경·삭제와 무관하게 과거 댓글 작성자 유지.
- 기존 댓글(이 버전 이전, 작성자 미입력)은 그대로 "익명" 으로 표시된다 (작성자를 알 수 없어 소급 불가).

### 관리자 표시 이름 설정 (v0.0.80)

관리자 계정의 헤더 이름이 "관리자" 고정이던 것을 `.env` `DASHBOARD_ADMIN_NAME` 으로 설정 가능하게 함
(기본 "관리자"). 관리자 아이디/비밀번호는 `DASHBOARD_USER/PASSWORD` — 바꾸면 Spring·Go 봇 재시작 필요.

### 대시보드 사용자 계정 — 관리자가 직접 생성 (v0.0.79)

sol 하나뿐이던 대시보드 계정을 사람별로 나눈다. 가입 페이지 없이 **관리자(sol)가 "회원 관리" 탭에서
이름/아이디/비밀번호로 계정을 만들고**, 본인은 그 아이디로 로그인한다 (로그인 방식은 기존 브라우저
팝업 = HTTP Basic 그대로).
- 관리자: `.env` `DASHBOARD_USER/PASSWORD`(sol) = ROLE_ADMIN. 일반 사용자: `dashboard_users`
  (Flyway V8) = ROLE_USER — 기능은 관리자와 동일, **회원 관리(`/api/admin/**`)만 관리자 전용(403)**.
- 회원 관리 탭: 생성, 비밀번호 초기화, 비활성화/활성화(다음 요청부터 즉시 반영), 삭제.
  "평소 사용하지 않는 간단한 비밀번호" 경고 표시. 헤더에 로그인 사용자 이름 표시(`/api/dashboard/me`).
- 비밀번호: BCrypt 해시 저장(`DelegatingPasswordEncoder`, 관리자는 `{noop}`). Basic 인증은 매 요청
  검증하므로 `CachingPasswordEncoder` 가 **성공한 검증만** 10분 캐시 — 비밀번호를 바꾸면 해시가
  달라져 자동 무효, 실패는 캐시하지 않음.
- Go 프록시: sol/sol 비교 인증 제거 → 순수 전달 (인증은 Spring 전담). `/api/admin/` 경로 추가.
- 한계: Basic 인증 특성상 **로그아웃이 없다** — 다른 계정으로 바꾸려면 시크릿 창이나 브라우저 재시작.
  본인 비밀번호 변경은 미지원(관리자 초기화).

### 평일 아침 "오늘의 부탁" 채널 메시지 (v0.0.78)

평일(월~금) 09:30 KST 에 `C06702A7BPD` 채널로 "오늘의 부탁" 안내 메시지를 자동 발송한다.
- 문구: `src/main/resources/messages/daily-prompt.txt` (Slack mrkdwn). `DAILY_PROMPT_MESSAGE_FILE`
  로 외부 파일을 지정하면 재빌드 없이 파일만 고쳐 다음 발송부터 반영.
- 설정(env): `DAILY_PROMPT_CHANNEL`, `DAILY_PROMPT_CRON`(기본 `0 30 9 * * MON-FRI`),
  `DAILY_PROMPT_ZONE`, `DAILY_PROMPT_ENABLED=false` 로 비상 차단. 채널이 비면 발송 생략.
- 공휴일은 구분하지 않는다(평일이면 발송).
- `SlackNotifier.postMessage` 가 Slack 의 `ok:false`(HTTP 200) 응답을 경고 로그로 남기도록 개선 —
  기존엔 not_in_channel 등이 조용히 누락됐다.

### 리뷰 탭 제목 = 아티팩트 제목 (v0.0.77)

리뷰 페이지의 브라우저 탭 제목이 "아티팩트 리뷰" 고정이던 것을 아티팩트 제목으로 표시
(`document.title` 갱신 — 탭 여러 개 열었을 때 구분 가능).

### 리뷰 페이지가 기본 진입점 (v0.0.76)

- 대시보드 카드 클릭·🔗 링크 복사가 전부 **리뷰 페이지**(`/artifacts/review/{id}` — 문서+댓글)를
  가리킨다. 사용자들이 view 링크에서 댓글을 시도하는 혼란 제거.
- 리뷰 페이지 상단에 **[원본 보기]** 버튼 — 댓글 UI 없는 순수 뷰어(`/artifacts/view/{id}/`) 새 탭.
- artifact-upload 스킬의 공유 산출물도 리뷰 링크로 변경.

### 아티팩트 인라인 댓글 — 드래그 코멘트 (v0.0.75)

아티팩트 뷰어에서 텍스트를 드래그해 Google Docs 처럼 우측 레일에 댓글을 단다. 대댓글(1단계),
[완료]로 댓글+하이라이트 소멸, 완료 댓글은 토글로 다시 보기(되돌리기 가능).
- **진입점**: 갤러리 카드의 `💬 N`(미해결 루트 댓글 수) 버튼 → 새 탭 `/artifacts/review/{id}`
  (Spring 이 `index.html?id=` 로 302). 인증된 일반 origin 페이지가 사이드바+API 를 담당.
- **아키텍처(sandbox 유지)**: 아티팩트 HTML 은 여전히 CSP `sandbox allow-scripts`(고유 origin)로
  서빙되어 문서 스크립트가 API 를 못 부른다. 대신 뷰어 응답 `</body>` 앞에 **주입 에이전트**
  (`/artifacts/view/{id}/__comment-agent.js`)가 들어가 선택 캡처·앵커링·하이라이트를 하고,
  부모 리뷰 페이지와 **postMessage** 로만 통신한다(Hypothesis 패턴). 에이전트는 부모의 `init`
  이 오기 전엔 `ready` 만 보내고 휴면 — 일반 뷰어·카드 미리보기엔 영향 0.
- **앵커**: W3C TextQuoteSelector — quote(≤500자)+prefix/suffix(32자). `prefix+quote+suffix` 정확
  일치 → quote 후보 문맥점수 최고순. 하이라이트는 CSS Custom Highlight API(`::highlight`)로 DOM 무변조.
- **XFO 변경**: 뷰어/자산 응답에 `X-Frame-Options: SAMEORIGIN` 명시 — Security 기본 DENY 가
  리뷰 iframe 을 막던 것 + **갤러리 카드 미리보기 잠복 버그(v0.0.71~)도 함께 수정**.
- **API**: `/api/artifacts/{artifactId}/comments` (GET/POST/PATCH/DELETE). 테이블 `artifact_comments`
  (Flyway V7, `parent_id` 자기참조 CASCADE). 댓글 body/author/quote 는 리뷰 페이지에서 전부 `esc()`.
- **한계**: CSS Custom Highlight API 미지원 브라우저는 하이라이트만 없이 나머지는 동작.
  HTML 을 PUT 으로 수정해 인용 위치가 사라지면 "원문 위치를 찾을 수 없음" 고아 카드로 잔존.

### 아티팩트 제자리 수정 — 같은 링크 유지 (v0.0.74)

이미 올린 아티팩트를 새 URL 없이 수정할 수 있다 (`PUT /api/artifacts/{id}`, JSON/멀티파트 둘 다).
- **PUT = 전체 교체**: html·제목·작성자 교체, 자산은 보낸 것으로 통째 교체(안 보내면 삭제).
  제목 미지정 시 새 `<title>` → 파일명 → 기존 제목 유지. id/생성일/공유 링크 불변.
- 대시보드 카드에 ✏️ 버튼 — 클릭하면 업로드 폼이 수정 모드로 전환([수정하기]/[수정 취소]).
- 자산 응답의 `Cache-Control: max-age=3600` 제거 — 수정 직후 구버전 자산이 보이는 것 방지.
- 자산 교체는 `@Modifying` 벌크 삭제 후 saveAll — 파생 deleteBy 는 Hibernate flush 가
  INSERT 를 먼저 실행해 UNIQUE(artifact_id, path) 위반이 나는 함정 회피.
- artifact-upload 스킬에 "케이스 3 — 기존 아티팩트 수정" 추가.

### 대시보드 전면 로그인 필수화 (v0.0.73)

어느 경로로 접근하든(**ngrok 터널·사내망 :8080 직접 모두**) 대시보드는 로그인이 필요하다.
- Spring 에 httpBasic(realm "sol dashboard") 활성화 — 계정은 Go 프록시와 같은
  `.env` `DASHBOARD_USER`/`DASHBOARD_PASSWORD`. 터널 경유 시 Authorization 헤더가
  그대로 전달되므로 이중 입력 없음.
- **아티팩트 뷰어(`/artifacts/view/**`)도 로그인 대상** — 무인증 링크 공유는 중단
  (사용자 결정). Go `PublicProxy` 제거. CSP sandbox XSS 방어는 유지.
- `DASHBOARD_USER`/`DASHBOARD_PASSWORD` 는 이제 **기동 필수 env** (누락 시 fail-fast,
  6→8개). docker-compose 는 `env_file: .env` 로 이미 전달됨.
- 무인증 유지: `/health`·`/actuator/health`·`/actuator/info`(스크립트·워치독·봇상태 카드),
  `/api/slack/**`(HMAC), `/api/jira/**`(?token=).
- 알려진 한계: Basic 인증은 브라우저가 자동 첨부하므로 CSRF 성 form POST 가 이론상 가능
  (JSON 엔드포인트는 415 로 무해). 기존 무인증 LAN 모델보다 엄격히 개선된 것으로 수용.

### 아티팩트 폴더 업로드 — page_files 자산 지원 (v0.0.72)

웹페이지/아티팩트를 저장하면 나오는 `page.html` + 자산 폴더(`page_files/` — 이미지·CSS·JS)를 함께
올릴 수 있다. HTML 안의 상대 참조가 뷰어에서 그대로 동작한다.
- **URL 스킴 변경**: 정식 공개 링크는 `/artifacts/view/{id}/` (trailing slash — 상대 참조 기준).
  기존 형식 `/artifacts/view/{id}` 는 301 리다이렉트로 계속 동작. 자산은 `/artifacts/view/{id}/경로`.
- 업로드: 폴더 선택 input(webkitdirectory) 추가. html 파일 + `_files` 폴더를 각각 선택하거나,
  둘을 담은 상위 폴더 하나만 선택해도 됨(루트 .html 자동 감지). 멀티파트 전송, 경로는 `assetPaths`
  텍스트 필드로 전달(파일명 슬래시 보존이 서블릿 구현 의존적이라 불신).
- 저장: Postgres `artifact_assets` BYTEA (Flyway V6, 부모 삭제 시 CASCADE). 한도: 파일 5MB ·
  아티팩트당 합계 25MB · 200개.
- MIME 은 서버가 확장자로 결정(`MediaTypeFactory`, 클라이언트 타입 불신). 확장자 없는 자산은
  `application/octet-stream` + `nosniff` 라 브라우저가 CSS/JS 로 해석하지 않음(저장 페이지는
  확장자가 보존되므로 실사용 문제 없음).
- **XSS 방어 유지**: 자산 응답에도 `Content-Security-Policy: sandbox allow-scripts` + `nosniff` —
  직접 열리는 HTML/SVG 자산도 고유 origin. `Cache-Control: public, max-age=3600`.
- **다른 서버에서 업로드**: Claude Code 스킬
  [docs/claude-skills/artifact-upload/SKILL.md](docs/claude-skills/artifact-upload/SKILL.md) **파일 1개**를
  대상 서버 `~/.claude/skills/artifact-upload/` 에 복사하면 대시보드를 모르는 세션도 "아티팩트 올려줘"로 업로드 가능.

### sol dashboard 개편 2단계 — 공개 아티팩트 갤러리 (v0.0.71)

아티팩트 탭 구현: HTML을 올리면 **공개 링크**(`/artifacts/view/{id}`)가 생겨 Claude 팀플랜/대시보드
계정이 없는 사람도 링크만으로 열람 가능. Claude 아티팩트 스타일 카드 그리드(iframe 미리보기+제목+
링크복사+삭제), 클릭 시 새 탭 상세보기.
- 저장: Postgres TEXT (Flyway V5, 5MB/건 제한). 제목 미입력 시 HTML `<title>`→파일명 자동.
- **XSS 방어**: 뷰어는 `Content-Security-Policy: sandbox allow-scripts` 로 서빙 — 업로드 HTML이
  고유 origin이 되어 대시보드 API 접근/폼 제출 불가(스크립트·차트는 동작). 카드 미리보기도 sandbox iframe.
- 인증 경계: 목록/업로드/삭제(`/api/artifacts`)는 기존 Basic Auth 뒤, 뷰어만 Go `PublicProxy`로 무인증
  (ngrok 무료 도메인 특성상 외부인 첫 방문 시 "Visit Site" 경고 1회 표시됨).
- Claude 공유 링크 직접 등록은 미지원(iframe 차단) — HTML 복사/다운로드 업로드 안내.

### sol dashboard 개편 1단계 — 이름 + 2단 탭 (v0.0.70)

- 대시보드 이름을 **sol dashboard** 로 변경(타이틀/헤더/Basic Auth realm).
- 탭 2단화: 상위 [지라봇 | 아티팩트] — 기존 11개 탭은 지라봇 하위 탭으로(동작 무변경, 마지막 하위 탭 기억).
  아티팩트 탭은 placeholder (2단계 v0.0.71 에서 공개 HTML 아티팩트 갤러리 제공 예정).

### JDK 워치독 — 자동 업데이트 후 봇 자동 재시작 (v0.0.69)

unattended-upgrades 가 openjdk 를 in-place 교체하면 실행 중인 JVM 이 서브프로세스(claude CLI)를 못
만들어("Failed to exec spawn helper … Incorrect Java version") 모든 LLM 기능이 죽는 반쪽 장애가
실발생(8/27, lessons L17). health 는 UP 이라 감지가 늦었다.
- `scripts/jdk-watchdog.sh`: 실행 중 java 프로세스의 `/proc/PID/exe` 가 "(deleted)" 면(=JDK 교체 시그니처)
  최신 jar 로 자동 재시작(기존 배포 패턴 동일: setsid + .env source + health 대기). 정상 시 no-op.
- crontab `*/10 * * * *` 등록, 로그 `/tmp/jdk-watchdog.log`.
- 2026-11-10 수정: 재시작한 봇이 cron PATH 를 물려받아 `claude`(`~/.local/bin`)를 못 찾던 문제(lessons L25) —
  스크립트가 PATH 에 `~/.local/bin` 을 넣고, 가장 최근 jar 가 아니라 실행 중이던 jar 를 다시 띄운다.
- 2026-11-23 수정: 재시작한 봇이 cron 작업 폴더(홈)를 물려받아 `prompts/` 를 못 찾던 문제(lessons L27) —
  스크립트가 앱 폴더로 `cd` 하고, 봇은 기동 시 프롬프트 점검으로 같은 실수를 바로 드러낸다(v0.0.105).
- 대안 B(apt-mark hold)는 보안 패치가 밀려 기각 — A(자동 재시작)로 보안 패치 유지 + 무인 복구.

### 자격증명 포함 URL에서 대시보드 fetch 실패 수정 (v0.0.68)

`https://id:pw@host/dashboard/` 형태로 열면 페이지는 로드되지만 모든 데이터가 비던 문제 수정.
원인: 문서 URL에 자격증명이 포함되면 브라우저가 상대경로 `fetch()`를
"Request cannot be constructed from a URL that includes credentials"로 거부(보안 규칙).
- `apiFetch(path, opts)` 래퍼: `new URL(path, location.origin)` — origin 은 자격증명을 포함하지 않아
  안전. Basic Auth 는 페이지 로드 시 realm 에 캐시돼 이후 요청에 자동 포함.
- app.js 의 fetch 호출 15곳 전부 래퍼로 교체, 캐시버스트 `?v=0.0.68`.

### 오타 문장 skip 오분류 수정 (v0.0.67)

"hybrid **serach** Index가 save load 되는 기능 추가 구현 **피료해** 이슈 만들어줘"가 `skip`("구체적인 내용을
포함해주세요")으로 거부되던 실사고 수정. 오타 수정 재전송("필요해")은 정상 분류됐던 것으로 확인 —
오타가 섞이면 Haiku 가 "내용 없음"으로 판정하던 문제.
- `haiku-classifier.md` skip 정의/판정 강화: **명령어구를 제거한 뒤 내용 단어가 하나라도 남으면 skip 금지**,
  "오타·철자 오류·한영 혼용은 내용을 모호하게 만들지 않는다" 명시. 실사고 문장 + "이슈 만들어줘"(진짜 skip)
  few-shot 추가.
- 라이브 검증 4/4 (실사고→story, 오타 버그 변형→bug, 진짜 skip 2종 유지) + **intent eval 101/101**
  (오타 케이스 2개 추가, L12). 프롬프트는 호출마다 로드되므로 재배포 없이 즉시 적용.

### 에픽 parent 추출을 스킬 계약으로 (v0.0.66)

"…를 X 에픽 아래에 만들어줘"의 에픽명 추출을 정규식(EPIC_BEFORE/AFTER)에서 **Sonnet 스킬 계약**으로 이전:
- `skill-bug.md`/`skill-story.md` JSON 에 **`parentEpicName`**(미언급 시 null, "에픽 발명 금지") 추가.
- `IssueClassification`에 nullable parentEpicName 필드(4-arg 위임 생성자로 하위호환).
- `resolveParentEpic`: 스킬이 추출한 이름 → `findEpicKeyByName`(정확→양방향 부분일치). 정규식 삭제.
- skill eval 22케이스(에픽 추출 2 + 발명 금지 20): **parentEpic 축 1.000**, 전 임계 통과.
- 라이브 스모크: 실사고 문장("GraphRAG … enword DBMS 에픽 아래에") → parentEpicName="enword DBMS" 확인.

### NL 이슈 조작을 스킬 기반으로 일원화 — issue_action (v0.0.65)

목표 아키텍처(Haiku 분류 → 분류별 Sonnet 스킬이 **원문 그대로** 수신) 완성. NL 조작 명령(담당자/SP/제목/
마감일/우선순위 변경, 링크 생성·해제·조회, 하위작업, 스프린트 이동)이 정규식 파싱이어서 표현 변형마다
핫픽스가 반복되던 문제(v0.0.61/64)의 구조적 해결:
- **Haiku 신규 인텐트 `issue_action`** (decision procedure 4단계 — 이슈 키 + 조작 동사; 조회는 search).
- **신규 `prompts/skill-issue-action.md`** (Sonnet): 원문 → 구조화 액션 JSON(action/키/슬롯/링크 방향/
  confidence). 링크 방향표(능/피동) 를 스킬 규칙으로 이전, 판별 불가 시 `directionConfident:false`.
- **`handleIssueAction` 디스패치**: 추출된 spec 을 **기존 실행부 그대로** 위임 — executeAssign(이름 해석
  체인), handleUpdateCommand(SP {1,2,3,5,8} 검증·날짜·우선순위), 링크 확인 버튼, 부모 에픽/서브태스크 거부.
  저신뢰/none → 안내 + intent_failures 기록. 검증·실행은 전부 Java (extract-then-execute).
- **NL 정규식 제거**: IssueCommandParser 를 명령형 prefix(`하위작업 ES2-1 …` — 0초 경로)와 커맨드 record
  들만 남기고 슬림화(~400줄 삭제). 키워드 명령(할당/검색/…)·이슈 카드·에픽 키워드는 즉시 경로 유지.
- **eval**: intent 99케이스(신규 issue_action 9 포함) **99/99**, 신규 SkillActionEvalTest 12케이스
  (링크 방향 능/피동, 실사고 문장 포함) **action/slot 정확도 1.000**. 이후 표현 개선은 스킬 파일 수정만으로.

### 봇 멘션 이후만 파싱 + 에픽 하위 오인 + 개행 제목 수정 (v0.0.64)

한 메시지("@박민석 님, … ?\n@지라 'X' 이슈를 관련 에픽 아래에 만들어줄래?")에서 겹친 실사고 3건 수정:
1. **봇 멘션 이후 텍스트만 명령으로** — Slack 은 메시지 전체를 보내는데 기존엔 "맨 앞 멘션 1개"만
   제거해, 봇 멘션이 문장 중간이면 앞 내용(다른 사람에게 한 말)이 분류에 섞였다.
   `envelope.authorizations[].user_id` 로 봇 자신을 식별해 그 멘션 **이후**만 사용(없으면 기존 폴백).
2. **"에픽 아래/밑/하위" · "under epic"은 에픽 생성 트리거에서 제외** — 에픽 "자체" 생성이 아니라
   "에픽 하위 이슈 생성" 요청이므로 일반 생성(+`resolveParentEpic` 연결) 경로로. v0.0.53의
   "X epic 아래에 task 생성" 실흐름도 이 수정으로 비로소 정합(기존엔 register_epic 강제로 에픽이 생성됨).
3. **제목 개행 sanitize (2중 방어)** — Sonnet 3연속 실패 시 폴백이 멀티라인 원문을 제목으로 써
   Jira 400("개행 문자를 포함…")이 났다. `cleanTitle` 개행 접기 + `buildRequest`/`createSubTask`
   최종 지점 `singleLine()`.

### 담당자 이름 자동 해석 확장 (v0.0.63)

"담당자를 최아록으로" 지정 시 "Jira에서 최아록 사용자를 찾을 수 없습니다"가 나오던 문제 수정.
원인: 매핑은 이미 있었지만(slack_display_name=최아록 / jira_display_name=choiahrok) 해석이
**jira_display_name 정확 일치 + Jira user search**만 시도 — 한국어 이름은 둘 다 실패.
- 해석 체인 확장(`resolveAssigneeByName`, sealed interface 결과형):
  ① jira 표시명 정확 → ② **slack 표시명 정확**(한국어 이름은 대개 여기) → ③ **두 컬럼 부분일치**
  ("아록", "Song Hyeop" — 유일할 때만 채택, 여럿이면 후보 나열 후 중단) → ④ Jira user search 폴백.
- 응답 표기는 한국어(slackDisplayName) 우선 — 사용자가 부른 이름과 일치.
- `할당 KEY 이름` 키워드/스레드 `담당자`/NL 어순 모두 같은 체인 사용(executeAssign 공유).

### 스킬 eval 하네스 + 도메인 글로서리 + 파싱 검증 (v0.0.62)

분류 스킬의 품질을 **측정 가능**하게 만들고 도메인 정확도를 올렸다:
- **스킬 eval 하네스**: `SkillClassifierEvalTest`(opt-in, `-Dskill.eval=true`) + 골든셋 20케이스
  (`src/test/resources/skill-eval/cases.json`, 실제 팀 도메인 어휘 사용). 검증 축 6개 — type 정확도(≥0.90),
  SP 스케일 {1,2,3,5,8}(100%), 제목 위생: 명령어구·이슈키 없음(100%), 도메인 토큰 보존(≥0.80),
  SP 기대범위(≥0.70), summary 구조 마커(≥0.70). 이후 스킬 수정 시 전/후 비교 필수(L12 확장).
  주의: test 프로파일은 cli-path=/bin/true 라 eval 테스트가 실값으로 오버라이드. build.gradle 에 skill.eval 포워딩.
- **도메인 글로서리**: 실제 이슈 1,744건에서 컴포넌트 태그([ES2M]/[EVI]/[SDK]/[Shaper]/evi-crypto/KMS…)와
  용어(HEaaN, IVF, VCT, shard, ctxt, proto, BatchEncrypt…)를 추출해 skill-bug/skill-story 에 `<domain_context>`
  추가 — 태그를 title 앞에 보존, 용어 번역/일반화 금지. 도메인 few-shot 각 1개 추가.
- **파싱 검증 수정**(실 버그): JSON 으로는 유효하지만 필수 필드가 빠진 모델 응답이 그대로 통과해
  "null" 제목 티켓이 생길 수 있었다(eval 에서 실측). type/title/SP∈{1,2,3,5,8} 검증 실패 시 재시도.
- **eval 결과: 20/20 전 축 1.000** (type/SP/제목위생/도메인토큰/SP범위/구조마커).

### 자연어 담당자 변경 (v0.0.61)

"@지라 ES2-1190 담당자를 최아록으로"가 **search로 오분류**돼 "검색 결과가 없습니다"로 응답하던 문제 수정.
담당자 변경 기능 자체는 있었으나(`할당 KEY 이름` 키워드, 스레드 `담당자 이름`) 이 자연어 어순은 어떤 결정적
파서에도 안 걸려 Haiku로 넘어갔었다.
- `IssueCommandParser.parseAssign`: 키 1개 + 담당자 키워드 + 이름 토큰(한/영/@멘션). 붙은 조사 분리
  ("최아록으로"→최아록, lazy+lookahead). 조회 어휘(누구야/알려줘)는 제외 → 변경 명령으로 오인 안 함.
- 기존 `executeAssign` 재사용(매핑→Jira user search 폴백 해석 포함). 라우팅 1.42차(키워드 `할당`의 NL 짝).
- "ES2-123 담당자 누구야"는 카드 필러에 담당자/누구 어휘를 추가해 **이슈 카드**(담당자 필드 표시)로 응답.

### 분류별 전용 스킬 분리 — skill-bug / skill-story / skill-pr-import (v0.0.60)

목표 아키텍처(Haiku 의도분류 → **분류별 전용 Sonnet 스킬**) 정합화. LLM 경로 전수 감사 결과
버그/스토리가 공용 스킬 1개를 쓰고, PR import 는 용도가 다른 스킬(Slack 신고문 분류)을 재사용하고 있었다.
- **`prompts/skill-bug.md`**: 버그 신고 특화 — summary 를 현상→재현 경로(없으면 "재현 경로 불명", 발명 금지)→영향
  범위→단서 구조로, 로그/에러코드/엔드포인트는 **원문 보존**. FEATURE-override few-shot 포함.
- **`prompts/skill-story.md`**: 스토리 특화 — 목적/배경→요구사항→**완료 조건(AC) 불릿**. 사용자가 말한 범위
  제한("로컬스토리지면 충분")을 AC 로 추출, 미언급 요구사항 발명 금지. BUG-override few-shot 포함.
- **`prompts/skill-pr-import.md`**: PR 회고 등록 특화 — 요청문이 아닌 완료 작업 서술(무엇을/왜/어떻게),
  PR 템플릿 잡음(체크리스트/헤더) 제거, conventional-commit prefix 제거. SP 는 기간 기반으로 대체되므로 형식만.
- 선택: `ClaudeApiClientImpl.classifierPromptFileFor(intentHint)` — register_bug→bug 스킬, register_story→story
  스킬, 에픽/무힌트→공용. **2단 폴백**(스킬 없음→공용→인라인) 으로 부분 배포 안전. `classifyPr` 신규.
- 스킬 작성 기법: XML 태그 섹션, few-shot 4개(경계 케이스 포함), JSON-only 계약 (Anthropic best practices +
  semantic parsing 문헌 조사 반영). 세 스킬 모두 라이브 스모크 검증 완료.
- 검색(`sonnet-issue-search.md`)·웹훅 요약/카테고리는 이미 전용 스킬 — 감사 결과 목표 부합 확인.

### 내 작업 미완료-한정 질의 수정 (v0.0.59)

"보고자가 나인데 완료 안된 task 뭐가 있는지 알려줘"에 **완료된 task까지 모두 나오던 버그** 수정.
원인: 의도 분류(my_tasks)까지는 정확했지만 `handleWithIntent`의 `case "my_tasks" -> handleMyWork(event)`가
**원문을 버려서** "완료 안된"이라는 조건이 소실 → `generateMyReport`가 상태 무관 전체를 출력했다.
- `wantsIncompleteOnly(원문)` 결정적 감지(완료 안/않/못, 미완료, 안 끝난, 끝나지 않, 남은, 미해결, not done…
  — 긍정 질의 "완료한 작업"은 미매칭) → `generateMyReport(user, excludeDone=true)`.
- excludeDone 모드: 완료 이슈 제외, 진행 중/해야 할 일 섹션만 + "미완료 N건 · X SP" 요약.
  전부 완료면 축하 메시지. 키워드 `내작업`은 기존대로 완료 섹션 포함(회귀 가드 테스트).

### 분류 호출 대폭 고속화 — thinking 차단 + CLI 경량화 (v0.0.58)

`claude -p` 분류가 느리던 병목을 실측으로 분해해 제거. **프롬프트(skill)가 아니라 런타임이 병목**이었다:
- **thinking 토큰 차단** (`MAX_THINKING_TOKENS=0`, DefaultProcessRunner에서 주입) — 분류 JSON은 ~60토큰이면
  되는데 thinking이 호출당 350~450토큰을 선생성해 지연의 60~70%를 차지했다.
  실측: **Haiku 6.5s→2.4s, Sonnet 10s→4.4s**. 프로덕션 DB 기준 분류 평균 26s/p90 45s였음.
  **되돌리기: `.env` 에 `CLAUDE_DISABLE_THINKING=false` 한 줄 + 재시작** (`claude.disable-thinking`).
- **CLI 경량화 플래그** (`ClaudeCliFlags.LEAN_FLAGS`, 3개 분류기 공통): `--tools ""`(도구 스키마 제거),
  `--exclude-dynamic-system-prompt-sections`(git 상태 등 동적 섹션 + **CLAUDE.md 자동 주입 차단** — 프로젝트
  지침이 분류 컨텍스트에 섞이던 간섭 제거), `--no-session-persistence`(세션 jsonl 누적 중단 — 기존 418개/35MB),
  `--disable-slash-commands`. 시스템 프롬프트 **~22k→~4k 토큰**, 프롬프트 캐시 적중 안정화.
- **타임아웃 하향**: 의도 40→15s, Sonnet 60→20s — 정상 호출이 2~4s가 되어 재시도 3회 예산이 최악 45s로 제한.
- 정확도 검증: `IntentClassifierEvalTest`(90케이스) 전/후 비교 실시 (L12).

### 이슈 링크 조회 / 해제 (v0.0.57)

"ES2-123 링크 보여줘"(조회), "ES2-1 ES2-2 링크 해제"(해제)를 자연어로 처리. 링크 생성(v0.0.55)의 짝.
- 신규 `IssueCommandParser.parseLinkList`(1키+링크+조회 동사)·`parseUnlink`(2키+링크+해제 동사).
- 신규 클라이언트 `getIssueLinks`(GET issuelinks)·`deleteIssueLink`(DELETE, 204).
  **조회자 상대적** 처리: outwardIssue 항목은 "this <outward> 상대", inwardIssue 항목은 "this <inward> 상대"로 렌더.
- 해제는 대상 이슈의 링크 중 상대 키가 일치하는 linkId 를 찾아 삭제(재연결이 싸므로 확인 버튼 없이 즉시 실행).
  두 이슈 사이 링크가 없으면 안내.

### 기존 이슈 필드 수정 + 스프린트 이동 (v0.0.56)

"ES2-123 SP 3으로 변경", "제목을 '..'로", "마감일 금요일로", "우선순위 높음", "ES2-123 스프린트로 옮겨줘"를
자연어로 처리(기존 미지원 — 생성 시에만 설정 가능했음). 결정적 파싱(키 정확히 1개 + 필드 키워드):
- 신규 `IssueCommandParser.parseUpdate`: SP/제목/마감일/우선순위. 키의 숫자(-123)를 값으로 오인하지 않도록 키 제거 후 파싱.
  **SP는 팀 스케일 {1,2,3,5,8} 검증**(docs/story-point-guide.md), 벗어나면 거부. 제목은 따옴표 필수. 마감일은 절대/상대(오늘·내일·요일).
- 신규 클라이언트 `updateIssueFields(key, fields)`(PUT /rest/api/3/issue/{key}, 204)·`getPriorities`(@Cacheable).
  우선순위는 사용자 표현(높음/긴급/보통/낮음)→정규 버킷→사이트 실제 name(getPriorities 매칭, 로컬라이즈 대비, L4)으로 해석.
- 마감일 상대어(오늘/내일/모레/글피/다음주/요일)는 KST 기준으로 ISO 날짜 해석(요일은 다음 도래일).
- 제목/SP 성공 시 로컬 IssueEntity 도 동기화(대시보드/카드 일관성). 스프린트 이동은 기존 `moveToActiveSprint` 재사용.
- 실측: 라이브 우선순위 목록(Highest/High/Medium/Low/Lowest) 확인.

### 이슈 링크 생성 — blocks/relates/duplicate (v0.0.55)

"ES2-1352가 ES2-1532에 block 되고 있으니 연결해줘" 같은 자연어로 이슈 링크를 생성한다(기존 미지원).
결정적 파싱(프롬프트 무변경):
- 신규 `IssueCommandParser.parseLink`: 이슈 키 정확히 2개 + 관계 동사(block/막/블락/의존/중복/duplicate/relate/연결)일 때만 발동.
  한/영 어순과 능동·피동을 구분해 Jira 방향(`inwardIssue <inward> outwardIssue`)을 결정 — "A가 B에 막힘"=A is blocked by B(inward=A),
  "A가 B를 막음"=A blocks B(inward=B), "A duplicates B"(outward=A) 등. 방향 판별 불가 시 `ambiguous`.
- 신규 클라이언트 `getIssueLinkTypes`(@Cacheable, 사이트 정의 Blocks/Relates/Duplicate…)·`linkIssues(inward, outward, typeName)`(POST /rest/api/3/issueLink).
  관계→실제 타입은 name/inward/outward 부분일치로 해석(로컬라이즈 대비), POST엔 API가 준 정확한 name 사용.
- 방향 모호 시 확인 버튼 카드(`ACTION_LINK_CONFIRM`, value `inward|outward|type`)로 사용자가 방향 선택 → SlackInteractionController가 확정.
- `관련/연관` 단독은 오탐 방지 위해 링크로 보지 않음(명시적 연결/링크/relate 필요). 링크 해제는 안내만(Phase 4 예정).
- 실측: 라이브 issueLinkType 조회로 Blocks(outward="blocks")/Duplicate/Relates 방향 확인.

### 특정 이슈 아래 하위작업 생성 — 키/이름 지정 (v0.0.54)

기존엔 하위작업이 **스레드 안에서만** 가능했다(스레드 root 이슈가 부모). 스레드 밖에서
"ES2-123에 하위작업으로 X 추가"라고 하면 Haiku가 register_story로 오분류해 **최상위 스토리**가
생성되던 문제 수정. 결정적(deterministic) 파싱을 라우팅에 추가(프롬프트 무변경 → eval 부담 없음):
- 신규 `util/IssueCommandParser.parseSubtask`: `하위작업 ES2-123 <내용>`(명령형), `ES2-123에 하위작업으로 '..' 추가`(NL 키형),
  `<이름> 스토리 아래에 하위작업 ..`(NL 이름형)을 파싱. 내용은 따옴표 우선, 나머지는 Sonnet이 제목화.
- 이름형은 신규 `JiraApiClient.findIssueKeyByName`(findEpicKeyByName의 매칭 로직 공용화, JQL `issuetype != Epic`)로 키 해석.
- 부모 검증: 없음→안내 / 부모가 서브태스크→거부(서브태스크 아래 서브태스크 불가) / 부모가 에픽→거부(에픽 직속 하위작업 불가, 스토리 연결 안내).
- 라우팅은 에픽 키워드 스테이지보다 **먼저** 실행돼 "에픽 아래 하위작업"을 에픽 생성으로 오인하지 않음. 스레드 안 키 없는 `하위작업 <내용>`은 기존 스레드 경로 유지.

### 에픽 하위 티켓 생성 (v0.0.53)

"'X' 라는 이름으로 `<에픽명>` epic 아래에 task로 생성해줘" 처럼 상위 에픽을 지정한 자연어 생성이
에픽에 연결되지 않던 문제 수정. 원인: `createIssue`/`buildRequest` 에 parent 필드 자체가 없었고
에픽명→키 조회 경로도 없었음. 조치:
- `createIssue(..., parentKey)` 오버로드 + `buildRequest` 에 `fields.parent.key` 세팅(에픽 타입 자신엔 미적용).
  (이 사이트는 company-managed classic 이지만 task→epic 연결에 `parent.key` 를 씀 — 실측 확인.)
- `findEpicKeyByName`: JQL `issuetype = Epic`(L7: 영문 정식명) 로 에픽 목록 조회 후 **정확 일치 우선,
  없으면 양방향 부분 일치**(요약이 추출 문구를 포함/피포함) 로 매칭. 못 찾으면 parent 없이 일반 생성(비치명적).
- `resolveParentEpic`: EPIC_BEFORE(`X epic 아래`) / EPIC_AFTER(`under epic X`) 두 정규식으로 에픽명 추출.
- 실측: "enword DBMS" → **ES2-2141** 매칭 확인. 테스트 2건 추가(연결/미발견 폴백), 전체 370건 통과.

### 분류 재시도 횟수 상향 (v0.0.50)

응답 즉시성보다 정확 분류를 우선(사용자 결정). 두 분류기(Haiku 의도 / Sonnet 상세) 모두 **최대 3회 재시도**
(`MAX_ATTEMPTS=3`)로 통일하고, **타임아웃도 재시도 대상**에 포함(이전엔 Sonnet 은 타임아웃 재시도 안 함).
Haiku 타임아웃 후 재시도는 짧은 타임아웃(15s) 유지로 최악 누적 지연 제한. 분류는 비동기라 Slack 3초 ack 와 무관.

### 버그 원인 자동분류 + 해결 지식 통합 (v0.0.51)

버그가 완료로 전환되면 Notion '버그 현황' DB **한 곳**에 다음을 자동 적재한다:
- **원인분류**(대분류 select) + **세부원인**(소분류 multi_select, 다중) — `prompts/bug-category.md` 체계(10/30)로
  Haiku 분류(`classifyBugCategory`). 소분류 추가는 `prompts/bug-category.md` + `BugCategory.java` 라벨맵만 고치면 됨.
- **근본원인 / 해결방법** — 기존 Claude 요약(`summarizeBugResolution`) 재활용
- **PR링크** — GitHub 이슈키 검색(`searchPullRequestUrls`)으로 해결 PR 링크(클릭 가능)
- 별도 '버그 해결 기록'(resolution) DB 적재 경로는 **제거** → 그 DB 안전하게 삭제 가능 (`.env` `NOTION_DATABASE_ID`도 불필요)
- 모든 enrich 단계는 실패해도 비치명적(해당 속성만 비고 진행). 분류는 비동기라 Slack ack 무관.

### 의도 분류기 타임아웃 재시도 + 상향 (v0.0.49)

v0.0.48 후에도 "보고자가 나인데 완료 안된 task?" 가 "이해하지 못했어요"로 응답. 원인은 exit≠0 이 아니라
**Haiku 호출 타임아웃**(25s) — Haiku 지연은 변동이 커 6~24s+ outlier 가 실측됨. v0.0.48 은 타임아웃을 재시도
안 했기에 즉시 unknown. 조치: (1) 의도분류 타임아웃 25→**40s**, (2) 타임아웃도 **1회 재시도하되 둘째는
짧은 타임아웃(15s)**으로 최악 지연 제한(타임아웃 outlier 는 보통 일시적이라 재시도가 빠르게 성공).

### 의도 분류기에도 재시도 적용 (v0.0.48)

"내가 아직 안한 일이 뭐가 있지?" 같은 정상 입력이 가끔 "이해하지 못했어요"로 응답되던 문제. 원인은 분류 능력이
아니라(직접 분류 시 my_tasks 0.96) **Haiku 의도분류 CLI 의 간헐적 실패 → unknown 으로 즉시 떨어짐**.
v0.0.47 을 의도분류기(`IntentClassifierImpl`)에도 적용: 비-타임아웃 실패는 **1회 재시도**, 타임아웃은 즉시 unknown.
의도분류기 단위 테스트도 신규 추가(이전엔 eval 만 있었음).

### 분류 호출 재시도 + 의도기반 fallback (v0.0.47)

Sonnet 분류 CLI 가 간헐적으로 exit≠0/빈출력/파싱실패로 떨어지던 문제(원문이 제목 되는 fallback 유발)에 대응.
**타임아웃이 아닌 일시적 실패는 1회 재시도**(타임아웃은 지연 2배 방지 위해 재시도 안 함). 두 번 다 실패하면
**Haiku 의도로 type 추정**(register_bug→BUG, register_story→FEATURE)해 OTHER 로 뭉뚱그리지 않는다.
(기존 ES2-2077 은 제목/타입 수동 교정함.)

### 이슈 제목에서 명령어구 제거 (v0.0.46)

"…티켓 만들어줘"처럼 보낸 요청이 **제목에 그대로** 들어가던 문제. 원인은 프롬프트가 아니라(정상 동작),
**Sonnet 분류 호출 실패(예: CLI exit 1) 시 `IssueClassification.fallback()`이 원문을 제목으로 쓰던 것**.
fallback 제목을 정제(앞쪽 이슈키 `[ES2-123]`, 뒤쪽 요청/명령 어구 "만들어줘/등록해줘/추가해줘 …" 제거)하고,
프롬프트(skill + 인라인)에도 "제목에 명령어구·이슈키 금지" 규칙을 명시했다. 성능 영향 없음(실패 경로 한정).
※ Sonnet 호출이 간헐적으로 exit 1 로 실패하는 별개 이슈가 있으며, 이제 실패해도 제목이 깨끗하게 degrade 된다.

### PR 상태별 워크플로 전환 (v0.0.45)

PR-import 가 열린 PR 도 받는다. PR 상태에 따라 전환 목표를 달리한다: **merged → 완료**, **open(ready) → 검토 중**,
**open(draft) → 진행 중**. 어떤 상태든 현재 스프린트로 이동하고, SP 는 생성→(merge 또는 현재) 영업일로 산정한다.
완료가 아니면 `completedAt` 미설정(추이에서 미해결로 집계). (`importMergedPr` → `importPr` 로 이름 변경,
`PullRequestDetail.draft` 추가.)

### 자연어 PR 요청 라우팅 (v0.0.44)

`@지라 <PR URL> 관련 티켓 만들어줘` 처럼 PR URL 이 섞인 자연어가 일반 이슈 생성으로 빠져 문장 전체가 제목이
되던 문제. 메시지에 GitHub PR URL 이 있으면(unfurl `<url|label>` 포함) `pr ` 명령이 아니어도 PR-import 로
라우팅한다. URL 은 정규식으로 추출. (PR-import 는 PR 내용을 읽어 분류/제목/요약 생성 + 기간 기반 SP + 현재
스프린트로 전환.)

### PR 현황 누락 수정 — githubWebClient 버퍼 (v0.0.43)

PR 이 많은 repo(envector-msa, 열린 PR 20개 ≈ 470KB)가 PR 탭에서 통째로 빠지던 버그. githubWebClient 의
기본 인메모리 버퍼(256KB)를 응답이 넘겨 `DataBufferLimitException` → `listOpenPullRequests` 가 빈 목록 반환
(에러 아닌 200 OK 라 inaccessible 로도 안 잡힘). 버퍼 8MB 로 상향(jiraWebClient 와 동일, v0.0.34 와 같은 부류).

### Safari 빈 화면 — 캐시 무력화 + 전역 에러 노출 (v0.0.41)

v0.0.40 후에도 Safari 빈 화면이 지속 보고됨. 두 가지 추가 조치: (1) 정적 자산에 버전 쿼리(`app.js?v=…`)로
**캐시 무력화** — Safari 가 옛 JS 를 들고 있을 가능성 차단. (2) `window.onerror`/`unhandledrejection` +
초기/탭 로더 catch 를 **화면 상단 빨간 배너로 노출** — 100% JS 렌더라 조용히 throw 하면 빈 화면이 되는데,
이제 원인(예: API 401, 미정의 참조)이 화면에 보여 진단 가능. 빈 화면 대신 에러 메시지가 뜬다.

### Safari 대시보드 빈 화면 수정 (v0.0.40)

Safari 에서 대시보드가 통째로 안 보이던 문제 — 대시보드는 100% JS 렌더라 `fmtDate` 가 throw 하면 모든 패널이
빈다. 두 Safari 특이사항을 회피: (1) `Instant` 가 ISO 소수점 **나노초(9자리)** 로 직렬화돼(`...18.672182191Z`)
Safari `new Date` 가 Invalid Date 처리 → 밀리초 3자리로 잘라낸 뒤 파싱. (2) `toLocaleString({dateStyle,timeStyle})`
은 Safari 14.1 미만에서 RangeError → 직접 포맷으로 대체. 날짜 정렬도 동일 정규화(`toDate`) 적용.

### 완료 PR → 티켓 회고 등록 (v0.0.36)

merge된 PR URL 하나로 Jira 티켓을 만들고 현재 스프린트에 완료 상태로 올린다.

- **흐름**: PR 조회(GitHub) → 내용 분석(Claude: BUG/FEATURE/OTHER + 제목/요약) → **PR 생성~merge 영업일**(주말 제외)로
  Story Point 산정(≤0.5→1, ≤1→2, ≤2→3, ≤3→5, >3→8) → 티켓 생성 → 현재 스프린트로 이동 →
  해야 할 일→진행 중→검토 중→완료까지 한번에 전환. 로컬 DB 에 완료일=merge 시각으로 적재(추이 반영).
- **보고자/담당자 = PR 작성자** (v0.0.38): 해결 우선순위 — ① **명시적 GitHub↔Jira 매핑**(`github_user_mappings`,
  v0.0.39) → ② GitHub 프로필 이름으로 Jira user search → ③ 실행자(슬랙) → ④ 토큰 소유자. 해결된 accountId 를
  createIssue 에 넘기면 reporter+assignee 가 모두 그 사람으로 지정된다.
  매핑 관리: `/api/github-mappings` (GET/POST/DELETE — POST 는 `jiraDisplayName`으로 accountId 자동 해석).
  ※ 한글팀처럼 GitHub 이름 ≠ Jira 영문 표시명이라 이름검색이 실패하는 사용자는 이 매핑으로 등록.
- **슬랙**: `@지라 pr <PR URL>`.
- **대시보드**: PR 현황 탭 상단 입력칸 + [PR → 티켓 등록]. `POST /api/dashboard/actions/import-pr {url}`.
- merge 안 된 PR/잘못된 URL/조회 실패는 사유와 함께 거부. PR 출처는 티켓 댓글로 기록.

### 히스토리 백필 + 날짜 파싱 수정 (v0.0.35)

추이/통계가 과거 기록을 못 보여주던 두 원인을 해결:
- **`parseInstant` 버그**: Jira Cloud 의 날짜 오프셋이 `+0900`(콜론 없음)인데 `Instant.parse` 는 `Z` 형식만 받아
  예외 → 동기화로 들어온 모든 이슈의 생성일/완료일이 **null 로 저장**되고 있었다. 콜론 유무 오프셋과 `Z` 를 모두
  파싱하도록 수정 → 이후 동기화부터 날짜가 정상 적재된다.
- **히스토리 부재**: 동기화는 현재 스프린트+백로그만 유지(완료분 prune)하므로 과거가 없다.
  `POST /api/dashboard/actions/backfill-history`(대시보드 추이 탭 **[히스토리 백필]** 버튼)로 Jira 전체 이슈를
  1회 upsert(생성일/완료일 포함)한다. 완료 시각은 `resolutiondate`(비면 `statusCategoryChangedDate`) 사용.
- **완료 이슈 보존**: 백로그 prune 이 `completedAt IS NOT NULL` 이슈는 삭제하지 않게 변경 → 백필분과 이후 완료분이
  히스토리로 누적된다.

### 응답 시간 계측 (v0.0.29)

이슈 생성 응답이 느릴 때 원인 구간을 바로 짚을 수 있도록 매 건 계측한다.

- **DB 적재**: `response_metrics` 테이블 (Flyway V2) — Slack 메시지 ts 기준 **end-to-end total_ms** +
  Spring 내부 단계별(`classify`/`duplicate`/`jira`/`db`/`notify`) ms, 실패 건도 errorType 과 함께 기록.
  total 과 단계 합의 차이 ≈ Haiku 의도분류 + Go봇/터널 전달 + async 큐 대기 (Spring 밖 구간).
- **Slack 표기**: 이슈/에픽 생성 메시지 맨 끝에 `⏱ 응답 시간 N.N초` context 라인.
- **대시보드**: 봇 상태 탭에 7일 통계 카드(건수/평균/p50/p95/최대) + 최근 50건 단계별 테이블
  (`GET /api/dashboard/response-metrics`).

### 버그 수정 (v0.0.28)

- Slack 발 이슈 생성 시 DB `issues.reporter` 에 Slack ID 가 저장되던 버그 수정 — Jira displayName 으로 저장
  (할당 DM 의 `reporter:` 라인에 raw Slack ID 가 노출되던 원인).

### Claude CLI 최적화 (v0.0.22)

- **프롬프트 skill 파일 외부화**: 분류/검색/해결요약/브랜치슬러그 시스템 프롬프트를 디스크 `prompts/*.md` 로 분리하고
  `--system-prompt-file` 로 전달 (headless 권장 패턴, stdin 은 순수 사용자 입력만). 프롬프트 수정에 재빌드 불필요,
  파일 없으면 기존 인라인 방식으로 자동 폴백.
- **모델 계층화**: 브랜치 슬러그 같은 단순 변환은 `claude.fast-model`(기본 Haiku 4.5)로 — Sonnet 대비 수 초 단축.
  품질이 중요한 이슈 분류·시맨틱 검색·버그 해결 요약은 Sonnet 유지.
- **검색 컨텍스트 상한**: 시맨틱 검색이 Claude 에게 보내는 이슈 목록을 최근 갱신순 150건으로 제한 — 토큰/지연 절감.

## 아키텍처

```
Slack 메시지 → ngrok → Go Bot(:3000) → Spring Boot(:8080)
    → SlackSignatureFilter (HMAC 검증)
    → 키워드 매칭 (help/scrum/내작업/sync/완료/작업)
    → Haiku 의도 분류 (register_bug/register_story/search/...)
    → Sonnet 상세 분류 (제목/SP/타입)
    → Jira API (이슈 생성) + PostgreSQL (로컬 저장)
    → Slack 스레드 알림 (Block Kit + 인터랙티브 버튼)
    → 버튼 클릭 → Go Bot(/slack/interactions) → Spring Boot(/api/slack/interaction)
    → Jira 상태 전환 + 메시지 업데이트
```

## 사전 조건

| 항목 | 버전 |
|---|---|
| Java | 17+ |
| Go | 1.25+ |
| Docker | 28+ |
| ngrok | 3+ |
| Claude CLI | 2.1+ (`claude login` 완료) |

## 빠른 시작

### 1. 환경 변수 설정

`.env` 파일을 프로젝트 루트에 생성합니다:

```bash
# Slack
SLACK_SIGNING_SECRET=<Slack App Basic Information에서 복사>
SLACK_BOT_TOKEN=<xoxb-로 시작하는 Bot User OAuth Token>
SLACK_ALLOWED_CHANNELS=<허용 채널 ID 쉼표 구분>

# Jira
JIRA_BASE_URL=<https://your-site.atlassian.net>
JIRA_EMAIL=<Atlassian 계정 이메일>
JIRA_API_TOKEN=<Atlassian API Token>
JIRA_PROJECT_KEY=<프로젝트 키 (예: PROJ)>

# Postgres
POSTGRES_DB=jirabot
POSTGRES_USER=jirabot
POSTGRES_PASSWORD=<임의 비밀번호>

# GitHub 브랜치 생성 (선택) — 비우면 "진행 중" 시 Jira 개발 패널 링크 안내로 폴백
GITHUB_BRANCH_TOKEN=<fine-grained PAT, 대상 repo Contents: Read & Write>
GITHUB_ORG=<조직 (기본 CryptoLabInc)>
GITHUB_BRANCH_REPOS=<버튼에 띄울 repo, 콤마 구분 (기본 envector-msa,evi)>

# CI·SBOM 실패 알림 자동 분석 (선택, v0.0.91) — 비우면 기능만 꺼짐
GITHUB_ALERT_TOKEN=<fine-grained PAT, 알림 대상 repo — Actions: Read (+ Contents/Pull requests: Read and write, 워크플로 수정 PR 은 Workflows: Read and write)>
CI_ALERT_CHANNEL=<알림 채널 ID>
CI_ALERT_BOT_IDS=<알림을 올리는 앱의 bot_id, 콤마 구분>
CI_ALERT_REPOS=<대상 repo, 콤마 구분>
CI_ALERT_SBOM_IMAGE_OWNERS=<SBOM 이미지 → 고칠 repo, "image=repo" 콤마 구분 (선택)>
CLAUDE_CODE_OAUTH_TOKEN=<SBOM·연속 실패 자동 수정 에이전트용, 별도 터미널에서 `claude setup-token` (선택, v0.0.94)>

# 터널 경유 대시보드 접근 (선택, v0.0.30) — 둘 다 설정해야 Go봇 프록시가 켜짐
DASHBOARD_USER=<대시보드 Basic Auth 아이디>
DASHBOARD_PASSWORD=<대시보드 Basic Auth 비밀번호 (강한 랜덤값)>

# 기능요청 게시판 (선택, v0.0.32) — 새 글 등록 시 DM 받을 Slack user ID (비우면 DM 생략)
FEATURE_REQUEST_NOTIFY_USER=<관리자 Slack user ID (예: U03L1TJ0EBB)>
```

> **GitHub 토큰 발급**: GitHub → Settings → Developer settings → Fine-grained tokens → Resource owner=조직, 대상 repo 선택, Repository permissions의 **Contents: Read and write**. 발급한 토큰을 `GITHUB_BRANCH_TOKEN`에 넣으면 "진행 중" 전환 시 repo 선택 버튼이 활성화됩니다.

### 2-A. 서비스 기동 — Docker Compose (권장, v0.0.25)

```bash
# 사전 조건: .env 작성 + 호스트에서 claude login (CLI 인증을 컨테이너 볼륨으로 재사용)
docker-compose --profile full up -d --build   # Postgres + Spring(:8080) + Go봇(:3000)
ngrok http 3000                                # 터널만 호스트에서
```

- `--profile full` 없이 `up -d` 하면 **Postgres만** 기동 (bare-metal 운영 호스트와 포트 충돌 방지용 안전장치).
- 필수 환경변수(SLACK_BOT_TOKEN, SLACK_SIGNING_SECRET, JIRA_BASE_URL/EMAIL/API_TOKEN/PROJECT_KEY)가 비어 있으면
  서버가 **기동 시점에 누락 키 목록과 함께 즉시 실패**합니다 (fail-fast — 모호한 첫-호출 실패 대신).
- bare-metal 운영 로그 로테이션: `sudo cp ops/logrotate-slackbot /etc/logrotate.d/slackbot` (일 1회, 7일 보관).

### 2-B. 서비스 기동 — 수동 (4개 터미널)

```bash
# Terminal 1: PostgreSQL
docker compose up -d postgres

# Terminal 2: Spring Boot (:8080)
set -a && source .env && set +a
./gradlew bootRun

# Terminal 3: Go Bot (:3000)
cd bot && set -a && source ../.env && set +a
go run .

# Terminal 4: ngrok
ngrok http 3000
```

### 3. Slack 설정

1. https://api.slack.com/apps → 앱 선택
2. **Event Subscriptions** → Enable Events → ON
3. **Request URL**: `https://<ngrok-url>/slack/events` (Verified 확인)
4. **Subscribe to bot events**: `app_mention`
5. Save Changes
6. **Interactivity & Shortcuts** → Interactivity → ON
7. **Request URL**: `https://<ngrok-url>/slack/interactions`
8. Save Changes

## 사용법

### 키워드 명령 (즉시 실행)

| 명령 | 설명 |
|---|---|
| `@지라 help` | 도움말 표시 |
| `@지라 안녕` | 인사 + 사용법 안내 (안녕/하이/hi/hello 등) |
| `@지라 scrum` | 직전 평일 11:00 ~ 오늘 10:15 에 바뀐 이슈 (사람별, v0.0.109) |
| `@지라 scrum 전체` | 사람별 진행 중·해야 할 일 전체 목록 |
| `@지라 통계` | 활성 스프린트 통계(담당자/상태별, SP 집계) |
| `@지라 내작업` | 내 진행 중인 작업 조회 |
| `@지라 작업 김영현` | 특정 팀원의 작업 조회 |
| `@지라 검색 <키워드>` | 이슈 제목·설명 의미 검색 (모든 상태 포함) |
| `@지라 ES2-123` | 이슈 키로 상세 카드 조회 (상태 전환 버튼 포함, `ES2-123 보여줘` 같은 접미어 허용) |
| `@지라 할당 ES2-123 홍길동` | 이슈 담당자 지정 (`@멘션` 도 가능 — 등록된 사용자만) |
| `@지라 할당알림 on` / `off` / `상태` | 본인 할당 시 DM 알림 토글 (기본 ON) |
| `@지라 버그` / `@지라 버그 YYYY.MM.DD` | 해결된 버그 조회(트러블슈팅) |
| `@지라 등록 <Jira 사용자명>` | 본인 Slack↔Jira 매핑 등록 |
| `@지라 리마인더 on` / `off` / `상태` | 미해결 이슈 DM 리마인더 토글 |
| `@지라 notion백필` | 전체 버그를 Notion '버그 현황' DB에 동기화 |
| `@지라 sync` | Jira → DB 수동 동기화 |
| `@지라 완료` | 이슈 스레드에서 → Jira 완료 처리 |

### 자연어 입력 (AI 분류 → Jira 이슈 생성)

```
@지라 로그인 페이지에서 500 에러 발생     → 버그로 등록
@지라 다크모드 지원해주세요               → 기능 요청으로 등록
```

AI가 자동으로 분류(BUG/FEATURE/OTHER), 제목, Story Point를 추정합니다.

### 리마인더 (opt-in)

미해결 이슈를 DM으로 알려주는 기능. 먼저 `@지라 등록 <Jira 사용자명>` 으로 매핑을 만든 뒤 켭니다.

| 명령 | 설명 |
|---|---|
| `@지라 리마인더 on` | 켜기 |
| `@지라 리마인더 off` | 끄기 |
| `@지라 리마인더 상태` | 현재 ON/OFF·스케줄 확인 (`status` 도 가능) |

- **일일 리마인더** — 평일 **09:00 KST**, **현재 활성 스프린트**의 미해결 이슈만. "진행 중"으로 `reminder.stale-days`(기본 7일) 이상 정체된 이슈는 ⚠️ + 경과 일수로 태그(진입 시각 `inProgressSince` 기준).
- **격주 리마인더** — **월요일 09:30 KST**, **전체 미해결 이슈**(스프린트+백로그). `reminder.biweekly-anchor`(기본 `2026-06-22`)를 기준으로 **격주(짝수 주차)** 월요일에만 발송.
- 중복 방지: 격주 리마인더가 나가는 월요일에는 그날의 일일 리마인더를 생략합니다.
- **소유 기준**: 이슈 담당자(assignee)에게 귀속, 담당자가 없으면 **보고자(reporter)** 에게 귀속.
- 미해결 0건인 사용자에게는 DM을 보내지 않습니다.
- 설정: `reminder.cron`(일일), `reminder.biweekly-cron`(격주 점화), `reminder.biweekly-anchor`(격주 기준 월요일), `reminder.stale-days`(정체 임계, 기본 7), `reminder.zone`, `reminder.enabled`(전역 차단).

### 에픽 생성 (`에픽`/`epic` 키워드)

```
@지라 에픽 GCP marketplace 배포 확장      → Epic으로 등록 (SP 없음)
@지라 create epic for billing revamp     → Epic으로 등록
```

메시지에 `에픽` 또는 `epic` 이 단어로 포함되면 **AI 분류를 거치지 않고 항상 Epic으로 생성**됩니다.
에픽은 컨테이너성 이슈라 Story Point를 부여하지 않으며, 스프린트 워크플로 버튼(해야 할 일/진행 중)도
표시하지 않아 일반 스토리/버그와 시각적으로 구별됩니다. Jira 이슈타입명은 `JIRA_ISSUE_TYPE_EPIC` 로 설정
(ES2는 `에픽`).

### 스레드 액션 (이슈 생성 스레드에서 댓글로 사용)

| 명령 | 설명 |
|---|---|
| `@지라 하위작업 <내용>` | 하위작업 생성 (Sonnet이 제목/SP 추정) |
| `@지라 댓글 <내용>` | Jira 이슈에 코멘트 추가 |
| `@지라 수정 <내용>` | Jira 설명에 내용 추가 (append) |
| `@지라 담당자 <이름>` | 이 스레드 이슈의 담당자 지정 (응답에 대상 이슈 키 명시) |
| `@지라 완료` | Jira 상태 완료로 전환 |
| 자연어 입력 | AI가 액션 자동 판단 (하위작업/댓글/수정) |

### 사용 예시

```
[채널]
나: @지라 결제 완료 후 금액이 0원으로 표시됩니다
봇: ✅ Jira 이슈가 등록되었습니다!
    [SLAC-15] 결제 금액 0원 표시 버그
    분류: BUG | Story Point: 5
    [🔨 진행 중]  [✅ 완료]    ← 인터랙티브 버튼

    [버튼 클릭]
    봇: 🔧 SLAC-15 → 진행 중 (by 김영현)

    [스레드에서]
    나: @지라 하위작업 프론트엔드 금액 표시 로직 수정
    봇: ✅ 하위작업 생성: SLAC-16 (상위: SLAC-15)

    나: @지라 댓글 재현 조건: 카드 결제만 해당
    봇: 💬 SLAC-15에 코멘트가 추가되었습니다.

    나: @지라 완료
    봇: ✅ SLAC-15 → 완료 처리되었습니다.
```

## 스크립트

### Jira 프로젝트 변경

다른 Jira 사이트/프로젝트로 전환할 때 사용합니다.

```bash
# 현재 설정 확인
./scripts/switch-jira-project.sh --show

# 대화형 변경 (URL, 이메일, 토큰, 프로젝트 키 입력)
./scripts/switch-jira-project.sh

# 직접 지정
./scripts/switch-jira-project.sh \
  --url https://company.atlassian.net \
  --email you@company.com \
  --token ATATT3x... \
  --project PROJ
```

변경 후 Spring Boot 재시작 + `@지라 sync` 필요.

### 유저 매핑 등록

Slack 이름과 Jira 이름이 다를 때 매핑을 등록합니다. 
등록하지 않으면 Slack API에서 실명을 자동 조회하여 매핑합니다.

```bash
# 대화형 등록
./scripts/register-user-mapping.sh

# 직접 등록
./scripts/register-user-mapping.sh U03L1TJ0EBB 김영현

# 등록된 매핑 목록 조회
./scripts/register-user-mapping.sh --list
```

Slack 유저 ID는 Slack에서 유저 프로필 → 더보기(⋯) → 멤버 ID 복사로 확인합니다.

## 테스트

```bash
./gradlew test        # Spring Boot 단위 테스트
cd bot && go test ./...  # Go Bot 테스트
```

## 기술 스택

| 컴포넌트 | 기술 |
|---|---|
| Spring Boot | 3.5, Java 17, Gradle |
| Go Bot | Go 1.25+, slack-go SDK |
| DB | PostgreSQL 16 (Docker) |
| AI 분류 | Claude CLI (Haiku: 의도 분류, Sonnet: 상세 분류) |
| 보안 | HMAC-SHA256 서명 검증, 채널 제한 |

## 프로젝트 구조

```
slackbot/
├── src/main/java/com/jirabot/slack/
│   ├── controller/     # SlackEventController, SlackInteractionController, HealthController, UserMappingController
│   ├── service/        # IssueCreateService, ScrumReportService, JiraSyncService, DuplicateDetectionService
│   ├── client/         # ClaudeApiClient, JiraApiClient, IntentClassifier, ThreadActionClassifier, SlackNotifier
│   ├── entity/         # IssueEntity, IntentFailureEntity, UserMappingEntity
│   ├── repository/     # JPA Repositories
│   ├── config/         # SecurityConfig, AsyncConfig, WebClientConfig, Properties
│   ├── filter/         # SlackSignatureFilter, CachedBodyFilter
│   ├── nightly/        # NightlyReportService, NightlyCollector, NightlyParser, NightlyTrend, NightlyTrendAnalyzer (v0.0.110), NightlyReportBlocks (v0.0.111)
│   └── dto/            # IssueCreateCommand, SlackEventEnvelope, SlackEventInner
├── bot/                # Go Slack Bot (프록시)
├── prompts/            # AI 프롬프트 파일
│   ├── haiku-classifier.md       # Haiku 의도 분류 프롬프트
│   └── haiku-thread-action.md    # Haiku 스레드 액션 분류 프롬프트
├── scripts/
│   ├── switch-jira-project.sh    # Jira 프로젝트 변경
│   └── register-user-mapping.sh  # 유저 매핑 등록
├── docs/
│   └── how-to-run.md             # 상세 실행 가이드
├── docker-compose.yml            # PostgreSQL
└── .env                          # 환경 변수 (gitignored)
```

## 트러블슈팅

| 증상 | 해결 |
|---|---|
| Docker `keychain` 에러 | `~/.docker/config.json`에서 `"credsStore": ""` 변경 |
| 포트 5000 충돌 (macOS) | AirPlay Receiver가 점유. 시스템 설정에서 끄기 |
| ngrok URL 변경 후 Slack 안 됨 | Slack Event Subscriptions에서 새 URL로 재등록 |
| Claude CLI 인증 만료 | `claude login` 재실행 |
| "이해하지 못했어요" 반복 | `intent_failures` 테이블 확인 (`docker exec jirabot-postgres psql -U jirabot -d jirabot -c "SELECT * FROM intent_failures ORDER BY failed_at DESC LIMIT 10;"`) |
| 봇이 특정 채널에서 무응답 | `.env`의 `SLACK_ALLOWED_CHANNELS`에 해당 채널 ID 추가 |
| `column ... does not exist` (예: `reminder_enabled`) | `ddl-auto=update`가 데이터 있는 테이블에 `NOT NULL` 컬럼을 DEFAULT 없이 ADD 하다 실패 → Hibernate가 WARN만 남기고 기동(컬럼 미생성). 엔티티에 `@Column(columnDefinition="... default ...")` 명시. 기존 DB는 `ALTER TABLE <t> ADD COLUMN IF NOT EXISTS <c> <type> NOT NULL DEFAULT <v>;` 수동 적용 |
