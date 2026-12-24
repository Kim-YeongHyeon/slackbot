/* 지라봇 대시보드 — fetch + Chart.js 렌더링. 빌드체인 없는 바닐라 JS. */

// STUDY: 대시보드는 100% JS 렌더라, 어디서든 throw 하면 화면이 통째로 빈다(특히 Safari).
//        전역 에러/거부를 빨간 배너로 노출해 "빈 화면 + 원인 불명"을 없앤다. 진단에도 필수.
function showFatal(msg, detail) {
  try {
    let bar = document.getElementById('fatal-bar');
    if (!bar) {
      bar = document.createElement('div');
      bar.id = 'fatal-bar';
      bar.style.cssText = 'position:fixed;top:0;left:0;right:0;z-index:99999;background:#f85149;'
        + 'color:#fff;padding:10px 16px;font:12px/1.5 monospace;white-space:pre-wrap;max-height:50vh;overflow:auto';
      (document.body || document.documentElement).appendChild(bar);
    }
    bar.textContent = '대시보드 오류: ' + msg
      + (detail ? '\n위치: ' + detail : '')
      + '\n(이 메시지를 그대로 공유해주세요)';
  } catch (_) { /* 배너조차 못 그리면 콘솔만 */ }
}
// 스택의 첫 의미있는 프레임(app.js:line:col)을 뽑아 위치를 노출한다.
function firstFrame(err) {
  const st = err && err.stack ? String(err.stack) : '';
  const line = st.split('\n').map(s => s.trim()).filter(s => s.includes('app.js'))[0];
  return line || (st.split('\n')[1] || '').trim();
}
function reportErr(e) {
  console.error(e);
  showFatal(e && e.message ? e.message : String(e), firstFrame(e));
}
window.addEventListener('error', (e) =>
  showFatal(e.message || 'script error',
    (e.filename ? e.filename.replace(/.*\//, '') + ':' + e.lineno + ':' + e.colno : '') || firstFrame(e.error)));
window.addEventListener('unhandledrejection', (e) =>
  showFatal('promise: ' + (e.reason && e.reason.message ? e.reason.message : e.reason),
    firstFrame(e.reason)));

const API = '/api/dashboard';
// STUDY: 주소창에 자격증명이 포함된 채(https://id:pw@host/...) 열리면 상대경로 fetch 가
// "Request cannot be constructed from a URL that includes credentials" 로 거부된다 (v0.0.68 실사고).
// location.origin 은 자격증명을 포함하지 않으므로 이를 기준으로 절대 URL 을 만들어 우회한다.
// Basic Auth 는 페이지 로드 때 브라우저가 realm 에 캐시하므로 이후 요청에 자동으로 실린다.
// STUDY: ngrok 무료 플랜은 경고 통과 쿠키가 없는 요청에 200 + 경고 페이지 HTML 을 돌려준다(쿠키 만료·
// Safari 쿠키 정책·시크릿 창 등). 그러면 res.json() 이 Safari 에서 "The string did not match the expected
// pattern." 으로 터진다(v0.0.89 실사고). 스크립트가 보내는 요청에는 ngrok 공식 우회 헤더를 붙여 쿠키와 무관하게 통과.
const NGROK_SKIP = { 'ngrok-skip-browser-warning': '1' };
const apiFetch = (path, opts = {}) => fetch(new URL(path, location.origin),
  { ...opts, headers: { ...NGROK_SKIP, ...(opts.headers || {}) } });
const charts = {};   // canvasId → Chart 인스턴스 (탭 재방문 시 destroy 후 재생성)
const loaded = {};   // 탭별 1회 로드 플래그 (새로고침 버튼/탭 재클릭 시 갱신)

// STUDY: Safari 호환. (1) Safari 의 Date 파서는 ISO 소수점 4자리+(마이크로/나노초)를 Invalid Date 로 본다
//        → 밀리초(3자리)로 잘라낸다. (2) toLocaleString 의 dateStyle/timeStyle 은 Safari 14.1 미만에서
//        RangeError 를 던진다 → 직접 포맷한다. 대시보드가 100% JS 렌더라 여기서 throw 하면 화면이 통째로 빈다.
function toDate(iso) {
  // STUDY: 일부 WebKit 은 비정상 문자열에 new Date 가 throw 한다(표준은 Invalid Date 반환). 절대 throw 안 되게 감싼다.
  try {
    return new Date(String(iso == null ? '' : iso).replace(/(\.\d{3})\d+/, '$1'));
  } catch (_) {
    return new Date(NaN);
  }
}
function fmtDate(iso) {
  if (!iso) return '-';
  const d = toDate(iso);
  if (isNaN(d.getTime())) return String(iso);
  const p = (n) => String(n).padStart(2, '0');
  return `${String(d.getFullYear()).slice(2)}.${p(d.getMonth() + 1)}.${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}
const fmtDay = (d) => d ? d.slice(5).replace('-', '/') : '';
const esc = (s) => (s ?? '').toString().replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));

async function get(path) {
  const res = await apiFetch(API + path);
  if (!res.ok) throw new Error(`${path} → HTTP ${res.status}`);
  // JSON 이 아닌 응답(중간 프록시의 HTML 페이지 등)이면 Safari 의 알아보기 힘든 오류 대신 원인을 알려준다
  if (!(res.headers.get('content-type') || '').includes('json')) {
    throw new Error(`${path} → 데이터 대신 다른 페이지가 응답했습니다. 새로고침해 주세요 (ngrok 경고 페이지일 수 있음)`);
  }
  return res.json();
}

function makeChart(id, config) {
  if (charts[id]) charts[id].destroy();
  charts[id] = new Chart(document.getElementById(id), config);
}

function rows(tableId, html) {
  const tbody = document.getElementById(tableId) && document.getElementById(tableId).querySelector('tbody');
  if (tbody) tbody.innerHTML = html;
}

function card(label, value, cls = '') {
  return `<div class="card"><div class="label">${esc(label)}</div><div class="value ${cls}">${value}</div></div>`;
}

const PALETTE = ['#4493f8', '#3fb950', '#d29922', '#f85149', '#a371f7', '#79c0ff', '#ffa657'];

/* ---------- 탭별 로더 ---------- */

async function loadOverview() {
  const s = await get('/summary');
  document.getElementById('last-sync').textContent = '마지막 동기화: ' + fmtDate(s.lastSyncAt);
  document.getElementById('kpi-cards').innerHTML =
    card('전체 이슈', s.totalIssues) +
    card('미해결', s.openIssues, 'yellow') +
    card('진행 중', s.inProgress) +
    card(`스프린트 완료율${s.sprintName ? ' · ' + esc(s.sprintName) : ''}`,
         `${s.sprintCompletionRate}% <span class="muted">(${s.sprintSpDone}/${s.sprintSpTotal} SP)</span>`,
         s.sprintCompletionRate >= 70 ? 'green' : '') +
    card('정체 이슈 (7일+)', s.staleCount, s.staleCount > 0 ? 'red' : 'green') +
    card('등록 사용자', s.mappedUsers);
}

async function loadSprint() {
  const d = await get('/sprint');
  document.getElementById('sprint-title').textContent = '스프린트: ' + (d.sprintName ?? '없음');
  makeChart('chart-sprint-status', {
    type: 'doughnut',
    data: { labels: d.statusSlices.map(x => x.status),
            datasets: [{ data: d.statusSlices.map(x => x.count), backgroundColor: PALETTE }] },
    options: { plugins: { legend: { position: 'bottom' } } }
  });
  makeChart('chart-sprint-assignee', {
    type: 'bar',
    data: { labels: d.assigneeLoads.map(x => x.assignee),
            datasets: [{ label: '미해결 SP', data: d.assigneeLoads.map(x => x.openSp),
                         backgroundColor: '#4493f8' }] },
    options: { plugins: { legend: { display: false } } }
  });
  rows('table-stale', d.staleIssues.map(i =>
    `<tr><td><a href="${i.url}" target="_blank">${i.key}</a></td><td>${esc(i.summary)}</td>` +
    `<td>${esc(i.assignee ?? '미배정')}</td><td>${i.storyPoint ?? '-'}</td></tr>`).join('')
    || '<tr><td colspan="4" class="muted">정체 이슈 없음 🎉</td></tr>');
}

async function loadTrends() {
  const weeks = document.getElementById('trend-weeks').value;
  const d = await get('/trends?weeks=' + weeks);
  makeChart('chart-created-resolved', {
    type: 'line',
    data: { labels: d.weekly.map(w => fmtDay(w.weekStart)),
            datasets: [
              { label: '생성', data: d.weekly.map(w => w.created), borderColor: '#f85149', tension: .3 },
              { label: '해결', data: d.weekly.map(w => w.resolved), borderColor: '#3fb950', tension: .3 }] },
    options: { plugins: { legend: { position: 'bottom' } } }
  });
  makeChart('chart-resolution', {
    type: 'bar',
    data: { labels: d.resolution.map(w => fmtDay(w.weekStart)),
            datasets: [{ label: '평균 소요(시간)', data: d.resolution.map(w => w.avgHours),
                         backgroundColor: '#a371f7' }] },
    options: { plugins: { legend: { display: false } } }
  });
}

async function loadWorkload() {
  const scope = document.getElementById('wl-scope').value;
  const d = await get('/workload?scope=' + scope);
  makeChart('chart-workload', {
    type: 'bar',
    data: { labels: d.map(x => x.assignee),
            datasets: [
              { label: '미해결 이슈', data: d.map(x => x.openCount), backgroundColor: '#4493f8' },
              { label: '정체', data: d.map(x => x.staleCount), backgroundColor: '#f85149' }] },
    options: { plugins: { legend: { position: 'bottom' } } }
  });
  rows('table-workload', d.map(x =>
    `<tr><td>${esc(x.assignee)}</td><td>${x.openCount}</td><td>${x.openSp}</td>` +
    `<td>${x.staleCount > 0 ? '⚠️ ' + x.staleCount : '-'}</td></tr>`).join(''));
}

async function loadBugs() {
  const scope = document.getElementById('bug-scope').value;
  const d = await get('/bugs?weeks=8&scope=' + scope);
  const ratio = d.totalCount > 0 ? Math.round(d.bugCount * 100 / d.totalCount) : 0;
  const bugLabel = scope === 'sprint' ? '스프린트 버그' : '버그 (로컬 동기화분)';
  document.getElementById('bug-cards').innerHTML =
    card(bugLabel, d.bugCount) + card('미해결 버그', d.openBugCount, d.openBugCount > 0 ? 'red' : 'green')
    + card('버그 비율', ratio + '%');
  makeChart('chart-bugs-weekly', {
    type: 'line',
    data: { labels: d.weekly.map(w => fmtDay(w.weekStart)),
            datasets: [
              { label: '발생', data: d.weekly.map(w => w.created), borderColor: '#f85149', tension: .3 },
              { label: '해결', data: d.weekly.map(w => w.resolved), borderColor: '#3fb950', tension: .3 }] },
    options: { plugins: { legend: { position: 'bottom' } } }
  });
  rows('table-open-bugs', d.openBugs.map(i =>
    `<tr><td><a href="${i.url}" target="_blank">${i.key}</a></td><td>${esc(i.summary)}</td>` +
    `<td>${esc(i.status)}</td><td>${esc(i.assignee ?? '미배정')}</td></tr>`).join('')
    || '<tr><td colspan="4" class="muted">미해결 버그 없음 🎉</td></tr>');
}

// 해결된 버그 — Jira 라이브 조회라 펼칠 때 1회 lazy 로드, 검색은 재조회.
let resolvedLoaded = false;
async function loadResolvedBugs() {
  const q = document.getElementById('resolved-q').value.trim();
  const msg = document.getElementById('resolved-msg');
  msg.className = 'msg'; msg.textContent = '불러오는 중… (Jira 조회, 잠시만요)';
  try {
    const d = await get('/bugs/resolved' + (q ? '?q=' + encodeURIComponent(q) : ''));
    rows('table-resolved-bugs', d.map(b =>
      `<tr><td><a href="${b.url}" target="_blank">${b.key}</a></td><td>${esc(b.summary)}</td>` +
      `<td>${esc(b.assignee ?? '미배정')}</td><td class="muted">${fmtDate(b.resolutionDate)}</td></tr>`).join('')
      || `<tr><td colspan="4" class="muted">${q ? '검색 결과 없음' : '해결된 버그 없음'}</td></tr>`);
    msg.className = 'msg'; msg.textContent = `${d.length}건${q ? ` (검색: ${esc(q)})` : ''}`;
  } catch (e) {
    msg.className = 'msg err'; msg.textContent = '조회 실패: ' + e.message;
  }
}

let prData = [];   // 마지막 fetch 결과 — 필터/정렬 변경 시 refetch 없이 재렌더

async function loadPrs() {
  const d = await get('/prs');
  const msg = document.getElementById('pr-msg');
  if (!d.enabled) {
    msg.className = 'msg warn';
    msg.textContent = 'GITHUB_BRANCH_TOKEN 이 설정되지 않아 PR 조회가 비활성 상태입니다.';
    document.getElementById('pr-cards').innerHTML = '';
    rows('table-prs', '');
    return;
  }
  if (d.inaccessibleRepos.length > 0) {
    msg.className = 'msg warn';
    msg.textContent = `⚠️ 접근 불가 repo ${d.inaccessibleRepos.length}개 — 토큰에 "Pull requests: Read" 권한을 추가하세요: ${d.inaccessibleRepos.join(', ')}`;
  } else {
    msg.className = 'msg'; msg.textContent = '';
  }
  prData = d.prs;
  fillSelect('pr-repo', [...new Set(prData.map(p => p.repo))].sort());
  fillSelect('pr-author', [...new Set(prData.map(p => p.author))].sort());
  renderPrs();
}

// 데이터로 옵션을 다시 채우되, 기존 선택값은 가능하면 유지한다.
function fillSelect(id, values) {
  const sel = document.getElementById(id);
  const prev = sel.value;
  while (sel.options.length > 1) sel.remove(1);   // 첫 옵션("전체")만 남김
  values.forEach(v => sel.add(new Option(v, v)));
  if (values.includes(prev)) sel.value = prev;
}

function renderPrs() {
  const repo = document.getElementById('pr-repo').value;
  const author = document.getElementById('pr-author').value;
  const [field, dir] = document.getElementById('pr-sort').value.split('-');
  const key = field === 'created' ? 'createdAt' : 'updatedAt';

  const list = prData
    .filter(p => !repo || p.repo === repo)
    .filter(p => !author || p.author === author)
    .sort((a, b) => (toDate(a[key]) - toDate(b[key])) * (dir === 'asc' ? 1 : -1));

  const drafts = list.filter(p => p.draft).length;
  const linked = list.filter(p => p.issueKey).length;
  document.getElementById('pr-cards').innerHTML =
    card('열린 PR', list.length === prData.length ? list.length : `${list.length} <span class="muted">/ ${prData.length}</span>`) +
    card('Draft', drafts) + card('Jira 연결됨', linked);
  rows('table-prs', list.map(p =>
    `<tr><td class="muted">${esc(p.repo)}</td>` +
    `<td><a href="${p.url}" target="_blank">#${p.number}</a> ${p.draft ? '<span class="badge todo">draft</span> ' : ''}${esc(p.title)}</td>` +
    `<td>${esc(p.author)}</td><td class="muted">${esc(p.branch)}</td>` +
    `<td>${p.issueKey
        ? `<a href="${p.issueUrl}" target="_blank">${p.issueKey}</a> ${p.issueStatus ? badge(p.issueStatus) : ''} ${p.issueSummary ? '<span class="muted">' + esc(p.issueSummary) + '</span>' : ''}`
        : '<span class="muted">-</span>'}</td>` +
    `<td>${esc(p.issueAssignee ?? '-')}</td>` +
    `<td class="muted">${fmtDate(p.createdAt)}</td>` +
    `<td class="muted">${fmtDate(p.updatedAt)}</td></tr>`).join('')
    || '<tr><td colspan="8" class="muted">조건에 맞는 PR 없음</td></tr>');
}

function badge(cat) {
  const cls = cat === '완료' ? 'done' : cat === '진행 중' ? 'progress' : 'todo';
  return `<span class="badge ${cls}">${esc(cat ?? '-')}</span>`;
}

async function loadIssues() {
  const p = new URLSearchParams();
  const status = document.getElementById('f-status').value;
  const assignee = document.getElementById('f-assignee').value;
  const type = document.getElementById('f-type').value;
  const q = document.getElementById('f-q').value;
  if (status) p.set('status', status);
  if (assignee) p.set('assignee', assignee);
  if (type) p.set('type', type);
  if (q) p.set('q', q);
  const d = await get('/issues?' + p.toString());

  // 필터 옵션 채우기 (최초 1회 — 현재 결과 기반)
  if (!loaded.issueFilters) {
    loaded.issueFilters = true;
    const assignees = [...new Set(d.map(i => i.assignee).filter(Boolean))].sort();
    const types = [...new Set(d.map(i => i.issueType).filter(Boolean))].sort();
    document.getElementById('f-assignee').innerHTML +=
      assignees.map(a => `<option>${esc(a)}</option>`).join('');
    document.getElementById('f-type').innerHTML +=
      types.map(t => `<option>${esc(t)}</option>`).join('');
  }

  issueData = d;
  renderIssues();
}

let issueData = [];
let issueKeyDir = null;   // null=서버순(최근 갱신), 'asc'|'desc'=키 정렬

// 키의 끝 숫자로 정렬(ES2-9 < ES2-10). 키가 같은 프로젝트라는 전제.
function issueKeyNum(k) {
  const m = /(\d+)\s*$/.exec(k || '');
  return m ? parseInt(m[1], 10) : 0;
}

function renderIssues() {
  let list = issueData.slice();
  if (issueKeyDir) {
    list.sort((a, b) => (issueKeyNum(a.key) - issueKeyNum(b.key)) * (issueKeyDir === 'asc' ? 1 : -1));
  }
  document.getElementById('issues-sort-key').textContent =
    '키 ' + (issueKeyDir === 'asc' ? '▲' : issueKeyDir === 'desc' ? '▼' : '⇅');
  rows('table-issues', list.map(i =>
    `<tr><td><a href="${i.url}" target="_blank">${i.key}</a></td><td>${esc(i.summary)}</td>` +
    `<td>${esc(i.issueType ?? '-')}</td><td>${badge(i.statusCategory)}</td>` +
    `<td>${esc(i.assignee ?? '미배정')}</td><td>${i.storyPoint ?? '-'}</td>` +
    `<td class="muted">${esc(i.sprintName ?? '백로그')}</td></tr>`).join('')
    || '<tr><td colspan="7" class="muted">결과 없음</td></tr>');
}

async function loadUsers() {
  const res = await apiFetch('/api/user-mappings');
  const d = await res.json();
  rows('table-users', d.map(u =>
    `<tr><td>${esc(u.slackDisplayName ?? '')} <span class="muted">${esc(u.slackUserId)}</span></td>` +
    `<td>${esc(u.jiraDisplayName)}</td>` +
    `<td class="muted">${u.jiraAccountId ? '✓' : '<span style="color:var(--red)">미해석</span>'}</td>` +
    `<td><button class="toggle" data-user="${esc(u.slackUserId)}" data-field="reminderEnabled" data-val="${!u.reminderEnabled}">${u.reminderEnabled ? '🔔' : '🔕'}</button></td>` +
    `<td><button class="toggle" data-user="${esc(u.slackUserId)}" data-field="assignDmEnabled" data-val="${!u.assignDmEnabled}">${u.assignDmEnabled ? '🔔' : '🔕'}</button></td>` +
    `<td><button class="btn danger" data-del="${esc(u.slackUserId)}">삭제</button></td></tr>`).join('')
    || '<tr><td colspan="6" class="muted">등록된 사용자 없음</td></tr>');

  document.querySelectorAll('#table-users .toggle').forEach(b => b.onclick = async () => {
    await apiFetch('/api/user-mappings/' + b.dataset.user, {
      method: 'PATCH', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ [b.dataset.field]: b.dataset.val === 'true' })
    });
    loadUsers();
  });
  document.querySelectorAll('#table-users [data-del]').forEach(b => b.onclick = async () => {
    if (!confirm(b.dataset.del + ' 매핑을 삭제할까요?')) return;
    await apiFetch('/api/user-mappings/' + b.dataset.del, { method: 'DELETE' });
    loadUsers();
  });
}

async function loadFeatures() {
  const res = await apiFetch('/api/feature-requests');
  const d = await res.json();
  rows('table-features', d.map(f =>
    `<tr${f.done ? ' style="opacity:.55"' : ''}>` +
    `<td>${f.done ? '<span class="badge done">완료</span>' : '<span class="badge todo">대기</span>'}</td>` +
    `<td>${f.done ? '<s>' + esc(f.title) + '</s>' : esc(f.title)}</td>` +
    `<td class="muted" style="white-space:pre-wrap">${esc(f.content ?? '')}</td>` +
    `<td>${esc(f.author ?? '익명')}</td>` +
    `<td class="muted">${fmtDate(f.createdAt)}</td>` +
    `<td class="muted">${f.completedAt ? fmtDate(f.completedAt) : '-'}</td>` +
    `<td><button class="btn" data-fr="${f.id}" data-done="${!f.done}">${f.done ? '되돌리기' : '✅ 완료'}</button></td></tr>`).join('')
    || '<tr><td colspan="7" class="muted">아직 요청이 없습니다 — 첫 기능을 제안해보세요!</td></tr>');

  document.querySelectorAll('#table-features [data-fr]').forEach(b => b.onclick = async () => {
    await apiFetch('/api/feature-requests/' + b.dataset.fr, {
      method: 'PATCH', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ done: b.dataset.done === 'true' })
    });
    loadFeatures();
  });
}

async function addFeature() {
  const msg = document.getElementById('fr-msg');
  const title = document.getElementById('fr-title').value.trim();
  if (!title) { msg.className = 'msg warn'; msg.textContent = '제목을 입력해주세요.'; return; }
  const btn = document.getElementById('btn-fr-add');
  btn.disabled = true;
  try {
    const res = await apiFetch('/api/feature-requests', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        title,
        content: document.getElementById('fr-content').value.trim(),
        author: document.getElementById('fr-author').value.trim()
      })
    });
    if (!res.ok) {
      const e = await res.json().catch(() => ({}));
      msg.className = 'msg warn'; msg.textContent = '등록 실패: ' + (e.error ?? res.status);
      return;
    }
    msg.className = 'msg ok'; msg.textContent = '등록되었습니다 — 관리자에게 DM이 전송됐어요.';
    document.getElementById('fr-title').value = '';
    document.getElementById('fr-content').value = '';
    loadFeatures();
  } finally {
    btn.disabled = false;
  }
}

/* ---------- 버그 지식베이스 ---------- */
let kbData = [];

async function loadKnowledge() {
  kbData = await get('/bug-knowledge');
  fillSelect('kb-category', [...new Set(kbData.map(r => r.category).filter(Boolean))].sort());
  renderKnowledge();
}

function renderKnowledge() {
  const q = document.getElementById('kb-q').value.trim().toLowerCase();
  const cat = document.getElementById('kb-category').value;
  const st = document.getElementById('kb-status').value;
  const list = kbData
    .filter(r => !cat || r.category === cat)
    .filter(r => !st || r.status === st)
    .filter(r => !q || [r.key, r.title, r.rootCause, r.fix].some(
        v => (v || '').toLowerCase().includes(q)));

  // 카테고리 분포 카드 (현재 필터 반영)
  const byCat = {};
  list.forEach(r => { if (r.category) byCat[r.category] = (byCat[r.category] || 0) + 1; });
  const top = Object.entries(byCat).sort((a, b) => b[1] - a[1]).slice(0, 5);
  document.getElementById('kb-cards').innerHTML =
    card('표시 중', list.length === kbData.length ? list.length : `${list.length} <span class="muted">/ ${kbData.length}</span>`) +
    top.map(([c, n]) => card(c, n)).join('');

  rows('table-knowledge', list.map(r =>
    `<tr><td>${r.jiraUrl ? `<a href="${r.jiraUrl}" target="_blank">${esc(r.key)}</a>` : esc(r.key)}</td>` +
    `<td>${esc(r.title)}</td>` +
    `<td>${r.category ? `<span class="badge progress">${esc(r.category)}</span>` : '-'}</td>` +
    `<td class="muted">${r.subcategories.map(esc).join(', ')}</td>` +
    `<td style="max-width:260px">${esc(r.rootCause)}</td>` +
    `<td style="max-width:260px">${esc(r.fix)}</td>` +
    `<td>${r.prLinks.map(p => `<a href="${p.url}" target="_blank">${esc(p.label)}</a>`).join('<br>') || '-'}</td>` +
    `<td class="muted">${esc(r.resolvedDate || '-')}</td></tr>`).join('')
    || '<tr><td colspan="8" class="muted">결과 없음</td></tr>');
}

/* ---------- GitHub ↔ Jira 매핑 ---------- */
async function loadGhMappings() {
  const res = await apiFetch('/api/github-mappings');
  const d = await res.json();
  rows('table-gh', d.map(m =>
    `<tr><td>${esc(m.githubLogin)}</td><td>${esc(m.jiraDisplayName)}</td>` +
    `<td class="muted">${m.jiraAccountId ? '✓' : '-'}</td>` +
    `<td><button class="btn danger" data-ghdel="${esc(m.githubLogin)}">삭제</button></td></tr>`).join('')
    || '<tr><td colspan="4" class="muted">매핑 없음</td></tr>');
  document.querySelectorAll('#table-gh [data-ghdel]').forEach(b => b.onclick = async () => {
    if (!confirm(b.dataset.ghdel + ' 매핑을 삭제할까요?')) return;
    await apiFetch('/api/github-mappings/' + b.dataset.ghdel, { method: 'DELETE' });
    loadGhMappings();
  });
}

async function loadBot() {
  let health = '🔴 DOWN';
  try {
    const h = await (await apiFetch('/actuator/health')).json();
    if (h.status === 'UP') health = '🟢 UP';
  } catch (e) { /* keep DOWN */ }
  const s = await get('/summary');
  document.getElementById('bot-cards').innerHTML =
    card('서버 상태', health) +
    card('마지막 동기화', `<span style="font-size:15px">${fmtDate(s.lastSyncAt)}</span>`) +
    card('등록 사용자', s.mappedUsers);
  const m = await get('/response-metrics');
  const sec = ms => ms == null ? '-' : (ms / 1000).toFixed(1) + 's';
  document.getElementById('metric-cards').innerHTML =
    card('7일 건수', `${m.weekly.count}${m.weekly.failCount ? ` <span style="font-size:13px">(실패 ${m.weekly.failCount})</span>` : ''}`) +
    card('평균', sec(m.weekly.avgMs)) +
    card('p50', sec(m.weekly.p50Ms)) +
    card('p95', sec(m.weekly.p95Ms)) +
    card('최대', sec(m.weekly.maxMs));
  rows('table-metrics', m.recent.map(x =>
    `<tr><td class="muted">${fmtDate(x.startedAt)}</td><td>${esc(x.issueKey ?? '-')}</td>` +
    `<td><b>${sec(x.totalMs)}</b></td><td>${sec(x.classifyMs)}</td><td>${sec(x.duplicateMs)}</td>` +
    `<td>${sec(x.jiraMs)}</td><td>${sec(x.dbMs)}</td><td>${sec(x.notifyMs)}</td>` +
    `<td>${x.success ? '✅' : '❌ ' + esc(x.errorType ?? '')}</td></tr>`).join('')
    || '<tr><td colspan="9" class="muted">계측 기록 없음 (이슈 생성 시 자동 적재)</td></tr>');
  const f = await get('/intent-failures?limit=50');
  rows('table-failures', f.map(x =>
    `<tr><td class="muted">${fmtDate(x.failedAt)}</td><td>${esc(x.errorType)}</td>` +
    `<td>${esc(x.rawInput)}</td><td class="muted">${esc(x.slackUserId ?? '')}</td></tr>`).join('')
    || '<tr><td colspan="4" class="muted">실패 기록 없음 🎉</td></tr>');
}

/* ---------- 탭 전환 / 이벤트 ---------- */

const LOADERS = { overview: loadOverview, sprint: loadSprint, trends: loadTrends,
  workload: loadWorkload, bugs: loadBugs, prs: loadPrs, issues: loadIssues,
  users: async () => { await loadUsers(); await loadGhMappings(); },
  knowledge: loadKnowledge, bot: loadBot, features: loadFeatures, members: loadMembers };

function showTab(name) {
  document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === name));
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === 'panel-' + name));
  LOADERS[name]().catch(reportErr);
}

// ===== 아티팩트 갤러리 (v0.0.71) =====
// 카드 미리보기는 sandbox iframe (allow-scripts만 — same-origin 금지: 업로드 HTML의 XSS 방어)
// 주제 폴더 (v0.0.86) — 목록은 전부 받아와 브라우저에서 폴더별로 거른다 (추가 요청 없음).
// 선택 값: 'all'(전체) | 'none'(미분류) | 폴더 id 문자열. 마지막 선택은 브라우저에 기억.
let artList = [], artFolders = [], meIsAdmin = false;
let artSelected = (() => { try { return localStorage.getItem('art_folder') || 'all'; } catch (_) { return 'all'; } })();

async function loadArtifacts() {
  const [listRes, folderRes] = await Promise.all([apiFetch('/api/artifacts'), apiFetch('/api/artifact-folders')]);
  artList = await listRes.json();
  artFolders = folderRes.ok ? await folderRes.json() : [];
  // 선택해 둔 폴더가 지워졌으면 전체로
  if (!['all', 'none'].includes(artSelected) && !artFolders.some(f => String(f.id) === artSelected)) {
    selectArtFolder('all', false);
  }
  renderArtFolders();
  renderArtifacts();
}

function selectArtFolder(key, render = true) {
  artSelected = String(key);
  try { localStorage.setItem('art_folder', artSelected); } catch (_) {}
  if (render) { renderArtFolders(); renderArtifacts(); }
}

function folderName(id) {
  const f = artFolders.find(f => String(f.id) === String(id));
  return f ? f.name : null;
}

function renderArtFolders() {
  const count = key => key === 'all' ? artList.length
    : key === 'none' ? artList.filter(a => a.folderId == null).length
    : artList.filter(a => String(a.folderId) === String(key)).length;
  const item = (key, icon, name, actions) =>
    `<div class="art-folder${artSelected === String(key) ? ' active' : ''}" data-folder="${key}">
       <span>${icon}</span><span class="f-name" title="${esc(name)}">${esc(name)}</span>
       <span class="f-count">${count(key)}</span>${actions || ''}</div>`;
  const box = document.getElementById('art-folders');
  box.innerHTML = item('all', '📚', '전체') + item('none', '📥', '미분류') + '<hr>'
    + artFolders.map(f => item(f.id, '📁', f.name,
        `<button class="f-act" data-f-rename="${f.id}" title="이름 변경">✏️</button>`
        + (meIsAdmin ? `<button class="f-act" data-f-del="${f.id}" title="삭제 (관리자)">🗑</button>` : ''))).join('')
    + '<button id="art-folder-add" class="btn art-folder-add">+ 새 폴더</button>';

  box.querySelectorAll('.art-folder').forEach(el => {
    el.onclick = () => selectArtFolder(el.dataset.folder);
    // 카드 드롭 대상 — '전체'는 위치가 아니므로 제외
    if (el.dataset.folder === 'all') return;
    el.ondragover = e => { e.preventDefault(); el.classList.add('drop-target'); };
    el.ondragleave = () => el.classList.remove('drop-target');
    el.ondrop = e => {
      e.preventDefault(); el.classList.remove('drop-target');
      const id = e.dataTransfer.getData('text/plain');
      if (id) moveArtifact(id, el.dataset.folder === 'none' ? null : Number(el.dataset.folder));
    };
  });
  box.querySelectorAll('[data-f-rename]').forEach(b => b.onclick = async e => {
    e.stopPropagation();
    const name = prompt('새 폴더 이름', folderName(b.dataset.fRename) || '');
    if (!name || !name.trim()) return;
    await folderRequest('/api/artifact-folders/' + b.dataset.fRename, 'PATCH', { name });
  });
  box.querySelectorAll('[data-f-del]').forEach(b => b.onclick = async e => {
    e.stopPropagation();
    const n = artList.filter(a => String(a.folderId) === b.dataset.fDel).length;
    if (!confirm(`"${folderName(b.dataset.fDel)}" 폴더를 삭제할까요?\n안의 아티팩트 ${n}개는 미분류로 옮겨집니다.`)) return;
    await folderRequest('/api/artifact-folders/' + b.dataset.fDel, 'DELETE');
  });
  document.getElementById('art-folder-add').onclick = async () => {
    const name = prompt('새 폴더 이름 (예: 설계, 온보딩)');
    if (!name || !name.trim()) return;
    const created = await folderRequest('/api/artifact-folders', 'POST', { name });
    if (created && created.id) selectArtFolder(created.id);
  };

  // 업로드 대상 안내 — 특정 폴더를 보고 있으면 그 폴더로 올라간다
  const target = document.getElementById('art-target');
  const fname = folderName(artSelected);
  target.textContent = fname ? `→ 📁 ${fname} 에 올라갑니다` : '';
}

// 폴더 API 공통 — 실패하면 서버의 한글 메시지를 보여준다
async function folderRequest(url, method, body) {
  const res = await apiFetch(url, body ? {
    method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
  } : { method });
  const d = await res.json().catch(() => ({}));
  if (!res.ok) { alert(d.error || (res.status === 403 ? '폴더 삭제는 관리자만 할 수 있습니다.' : '실패 (HTTP ' + res.status + ')')); return null; }
  await loadArtifacts();
  return d;
}

async function moveArtifact(id, folderId) {
  const res = await apiFetch(`/api/artifacts/${id}/folder`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ folderId })
  });
  if (!res.ok) { alert('옮기기 실패 (HTTP ' + res.status + ')'); return; }
  await loadArtifacts();
}

let artPreviewObserver = null;
function loadArtPreview(frame) {
  if (frame.dataset.loaded) return;
  frame.dataset.loaded = 'true';
  apiFetch('/api/artifacts/' + frame.dataset.artId + '/embedded').then(res => {
    if (!res.ok) throw new Error('HTTP ' + res.status);
    if (res.headers.get('X-Sol-Artifact') !== 'embedded') {
      throw new Error('접속 확인 페이지가 응답했습니다.');
    }
    return res.text();
  }).then(html => {
    if (frame.isConnected) frame.srcdoc = html;
  }).catch(err => {
    if (frame.isConnected) frame.srcdoc = '<!doctype html><html><body style="font:14px sans-serif;color:#a00;padding:16px">'
      + '미리보기를 불러오지 못했습니다: ' + esc(err.message) + '</body></html>';
  });
}
function renderArtifacts() {
  if (artPreviewObserver) artPreviewObserver.disconnect();
  const grid = document.getElementById('art-grid');
  const list = artSelected === 'all' ? artList
    : artSelected === 'none' ? artList.filter(a => a.folderId == null)
    : artList.filter(a => String(a.folderId) === artSelected);
  if (!list.length) {
    grid.innerHTML = artList.length
      ? '<p class="muted">이 폴더는 비어 있습니다. 다른 폴더의 카드를 왼쪽 폴더로 끌어다 놓거나 [📁 이동]으로 옮겨보세요.</p>'
      : '<p class="muted">아직 아티팩트가 없습니다. 위에서 첫 HTML이나 Markdown을 올려보세요.</p>';
    return;
  }
  // 카드는 미리보기·제목·정보만 — 나머지 동작은 ⋯ 메뉴로 (v0.0.87). 댓글은 카드 클릭 → 리뷰 페이지.
  grid.innerHTML = list.map(a => `
    <div class="art-card" data-id="${a.id}" draggable="true">
      <div class="art-preview">
        <iframe data-art-id="${a.id}" sandbox="allow-scripts" scrolling="no" tabindex="-1"></iframe>
      </div>
      <div class="art-meta">
        <div class="art-title-row">
          <div class="art-title" title="${esc(a.title)}">${esc(a.title)}</div>
          <button class="art-more" data-more="${a.id}" title="더보기">⋯</button>
        </div>
        <div class="art-sub muted">${a.sourceFormat === 'md' ? '<span class="art-badge">MD</span> ' : ''}${fmtDate(a.createdAt)}${a.author ? ' · ' + esc(a.author) : ''} · ${(a.sizeBytes/1024).toFixed(0)}KB${a.assetCount ? ' · 파일 ' + a.assetCount + '개' : ''}</div>
      </div>
    </div>`).join('');
  // Loading only visible previews avoids fetching full HTML/assets for every gallery card.
  const frames = grid.querySelectorAll('.art-preview iframe');
  if ('IntersectionObserver' in window) {
    artPreviewObserver = new IntersectionObserver(entries => entries.forEach(entry => {
      if (!entry.isIntersecting) return;
      artPreviewObserver.unobserve(entry.target);
      loadArtPreview(entry.target);
    }), { rootMargin: '200px' });
    frames.forEach(frame => artPreviewObserver.observe(frame));
  } else {
    frames.forEach(loadArtPreview);
  }
  // 리뷰(댓글 포함)가 기본 진입점 (v0.0.76) — 순수 뷰어는 리뷰 페이지 상단 [원본 보기]로.
  grid.querySelectorAll('.art-card .art-preview, .art-card .art-title').forEach(el => {
    el.onclick = () => window.open('/artifacts/review/' + el.closest('.art-card').dataset.id, '_blank');
  });
  grid.querySelectorAll('.art-more').forEach(b => b.onclick = e => {
    e.stopPropagation();
    openArtMenu(b, artList.find(a => String(a.id) === b.dataset.more));
  });
  // 폴더 이동 — 카드를 왼쪽 폴더로 드래그 앤 드롭
  grid.querySelectorAll('.art-card').forEach(card => {
    card.ondragstart = e => { e.dataTransfer.setData('text/plain', card.dataset.id); card.classList.add('dragging'); };
    card.ondragend = () => card.classList.remove('dragging');
  });
}

// ⋯ 메뉴 (v0.0.87) — 링크 복사 / 다운로드(v0.0.112) / 내용 수정 / 폴더 이동 / 삭제. 화면에 하나만 띄우고, 바깥 클릭·Esc 로 닫힌다.
function closeArtMenu() {
  const m = document.getElementById('art-menu');
  if (m) m.remove();
}
function openArtMenu(btn, a) {
  const wasOpenForSame = document.getElementById('art-menu')?.dataset.for === String(a.id);
  closeArtMenu();
  if (wasOpenForSame) return;   // 같은 ⋯ 를 다시 누르면 닫기만
  const folderItems = [{ id: null, name: '미분류', icon: '📥' }]
    .concat(artFolders.map(f => ({ id: f.id, name: f.name, icon: '📁' })))
    .map(f => {
      const here = (a.folderId == null && f.id == null) || String(a.folderId) === String(f.id);
      return `<button class="art-menu-item sub" data-move-to="${f.id ?? ''}"${here ? ' disabled' : ''}>`
        + `${f.icon} ${esc(f.name)}${here ? ' ✓' : ''}</button>`;
    }).join('');
  const m = document.createElement('div');
  m.id = 'art-menu'; m.className = 'art-menu'; m.dataset.for = a.id;
  m.innerHTML = `<button class="art-menu-item" data-act="copy">🔗 링크 복사</button>`
    // download 속성은 일부러 안 쓴다 — 파일명은 서버가 정하고, 실패하면 오류가 파일로 저장되지 않고 화면에 보인다.
    + `<a class="art-menu-item" data-act="download" href="/api/artifacts/${a.id}/download">⬇ 다운로드</a>`
    + `<button class="art-menu-item" data-act="edit">✏️ 내용 수정</button>`
    + `<div class="art-menu-label">📁 폴더 이동</div>${folderItems}`
    + `<button class="art-menu-item danger" data-act="del">🗑 삭제</button>`;
  document.body.appendChild(m);
  // 버튼 아래(화면 아래로 넘치면 위)에 띄운다
  const r = btn.getBoundingClientRect();
  const top = (r.bottom + m.offsetHeight + 8 > window.innerHeight) ? r.top - m.offsetHeight - 4 : r.bottom + 4;
  m.style.top = Math.max(8, top) + 'px';
  m.style.left = Math.max(8, Math.min(r.right - m.offsetWidth, window.innerWidth - m.offsetWidth - 8)) + 'px';

  m.onclick = async e => {
    e.stopPropagation();
    const item = e.target.closest('.art-menu-item');
    if (!item || item.disabled) return;
    if (item.dataset.act === 'copy') {
      await navigator.clipboard.writeText(location.origin + '/artifacts/review/' + a.id);
      item.textContent = '✅ 복사됨';
      setTimeout(closeArtMenu, 700);
    } else if (item.dataset.act === 'download') {
      setTimeout(closeArtMenu, 0);   // 링크 기본 동작(다운로드)이 시작된 뒤에 닫는다
    } else if (item.dataset.act === 'edit') {
      closeArtMenu();
      startArtifactEdit(a.id, a.title);
    } else if (item.dataset.act === 'del') {
      closeArtMenu();
      if (!confirm('이 아티팩트를 삭제할까요? 공유된 링크도 함께 무효화됩니다.')) return;
      await apiFetch('/api/artifacts/' + a.id, { method: 'DELETE' });
      loadArtifacts().catch(reportErr);
    } else if ('moveTo' in item.dataset) {
      closeArtMenu();
      moveArtifact(a.id, item.dataset.moveTo ? Number(item.dataset.moveTo) : null).catch(reportErr);
    }
  };
}
document.addEventListener('click', closeArtMenu);
document.addEventListener('keydown', e => { if (e.key === 'Escape') closeArtMenu(); });
window.addEventListener('scroll', closeArtMenu, true);

// 제자리 수정 모드 (v0.0.74) — 같은 링크(id)를 유지한 채 내용 교체. PUT = 전체 교체라
// 자산이 있는 아티팩트는 수정 시에도 폴더를 다시 선택해야 한다 (안 하면 자산 삭제).
let editingArtifactId = null;
function startArtifactEdit(id, title) {
  editingArtifactId = id;
  document.getElementById('btn-art-upload').textContent = `수정하기 (#${id})`;
  document.getElementById('art-edit-cancel').style.display = '';
  document.getElementById('art-msg').textContent =
    `✏️ "${title}" 수정 중 — 새 HTML·Markdown 파일(과 폴더)을 선택해 [수정하기]를 누르세요. 링크는 그대로 유지됩니다.`;
  document.querySelector('.art-upload').scrollIntoView({ behavior: 'smooth' });
}
function cancelArtifactEdit() {
  editingArtifactId = null;
  document.getElementById('btn-art-upload').textContent = '올리기';
  document.getElementById('art-edit-cancel').style.display = 'none';
  document.getElementById('art-msg').textContent = '';
}
document.getElementById('art-edit-cancel').onclick = cancelArtifactEdit;

const ART_DOC_EXT = /\.(html?|md|markdown)$/i;
const artFormatOf = name => /\.(md|markdown)$/i.test(name) ? 'markdown' : 'html';
// 붙여넣은 글 — 태그로 시작하거나 <html>·<!doctype> 가 있으면 HTML, 아니면 Markdown (v0.0.112)
const artPastedFormat = text => /^\s*<|<!doctype\s+html|<html[\s>]/i.test(text) ? 'html' : 'markdown';

async function uploadArtifact() {
  const msg = document.getElementById('art-msg');
  const fileInput = document.getElementById('art-file');
  const dirInput = document.getElementById('art-dir');
  const pasteArea = document.getElementById('art-paste');
  // 폴더 파일 목록: [{file, relPath}] — relPath 는 선택한 폴더명이 첫 세그먼트
  // (예: page_files/img.png) 라서 HTML 의 상대 참조와 그대로 일치한다.
  let dirFiles = [...dirInput.files].map(f => ({ file: f, relPath: f.webkitRelativePath || f.name }));
  let source = '', format = 'html', filename = '';
  if (pasteArea.style.display !== 'none' && pasteArea.value.trim()) {
    source = pasteArea.value;
    format = artPastedFormat(source);
  } else if (fileInput.files.length) {
    const f = fileInput.files[0];
    if (f.size > 5 * 1024 * 1024) { msg.textContent = '❌ 5MB 제한을 초과했습니다.'; return; }
    if (!ART_DOC_EXT.test(f.name)) { msg.textContent = '❌ HTML(.html) 또는 Markdown(.md) 파일만 올릴 수 있습니다.'; return; }
    filename = f.name.replace(ART_DOC_EXT, '');
    format = artFormatOf(f.name);
    source = await f.text();
  } else {
    // 자동감지: 본문과 자산을 담은 상위 폴더를 통째로 선택한 경우 —
    // 루트(2세그먼트)의 .html(없으면 .md)을 본문으로 쓰고, 나머지 경로는 폴더명 세그먼트를 벗긴다.
    const roots = dirFiles.filter(d => d.relPath.split('/').length === 2 && ART_DOC_EXT.test(d.relPath));
    const rootMds = roots.filter(d => artFormatOf(d.relPath) === 'markdown');
    const rootDoc = roots.find(d => artFormatOf(d.relPath) === 'html') || rootMds[0];
    if (!rootDoc) { msg.textContent = '❌ HTML·Markdown 파일을 선택하거나 붙여넣어 주세요.'; return; }
    if (rootDoc === rootMds[0] && rootMds.length > 1) {
      msg.textContent = `❌ 폴더에 md 파일이 ${rootMds.length}개 있습니다. 본문으로 쓸 md를 파일 선택에서 직접 골라 주세요.`;
      return;
    }
    if (rootDoc.file.size > 5 * 1024 * 1024) { msg.textContent = '❌ 본문 파일이 5MB 제한을 초과했습니다.'; return; }
    filename = rootDoc.file.name.replace(ART_DOC_EXT, '');
    format = artFormatOf(rootDoc.file.name);
    source = await rootDoc.file.text();
    dirFiles = dirFiles.filter(d => d !== rootDoc)
      .map(d => ({ file: d.file, relPath: d.relPath.split('/').slice(1).join('/') }));
  }
  // 서버 제한(파일 5MB · 합계 25MB · 200개)을 넘기 전에 클라에서 먼저 안내 —
  // 컨테이너 한도(40MB)에 걸리면 커넥션 중단으로 메시지 없이 실패한다.
  if (dirFiles.length > 200) { msg.textContent = `❌ 폴더 파일이 너무 많습니다 (${dirFiles.length}개 > 200개 제한).`; return; }
  const oversize = dirFiles.find(d => d.file.size > 5 * 1024 * 1024);
  if (oversize) { msg.textContent = `❌ 파일이 5MB 제한을 초과했습니다: ${oversize.relPath}`; return; }
  const total = dirFiles.reduce((s, d) => s + d.file.size, 0);
  if (total > 25 * 1024 * 1024) { msg.textContent = `❌ 폴더 합계가 25MB 제한을 초과했습니다 (${(total/1024/1024).toFixed(1)}MB).`; return; }

  msg.textContent = dirFiles.length ? `업로드 중… (파일 ${dirFiles.length}개)` : '업로드 중…';
  try {
    const title = document.getElementById('art-title').value;
    // 수정 모드면 같은 id 에 PUT (링크 유지), 아니면 POST 신규
    const url = editingArtifactId ? '/api/artifacts/' + editingArtifactId : '/api/artifacts';
    const method = editingArtifactId ? 'PUT' : 'POST';
    // 특정 폴더를 보고 있으면 그 폴더로 올린다 (v0.0.86). 수정(PUT)은 폴더를 바꾸지 않는다.
    const uploadFolderId = /^\d+$/.test(artSelected) ? artSelected : null;
    let res;
    if (dirFiles.length) {
      // 경로는 part filename 이 아니라 assetPaths 텍스트 필드로 — 인덱스 정렬 (서버와 계약)
      const fd = new FormData();
      fd.append('title', title); fd.append('filename', filename);
      // 글자 필드로 보내면 브라우저가 줄바꿈을 CRLF 로 바꾼다 — 원본을 지키려고 파일 파트로 보낸다 (v0.0.112)
      fd.append(format, new Blob([source], { type: 'text/plain;charset=utf-8' }), 'source');
      if (uploadFolderId && !editingArtifactId) fd.append('folderId', uploadFolderId);
      dirFiles.forEach(d => { fd.append('assets', d.file, d.file.name); fd.append('assetPaths', d.relPath); });
      res = await apiFetch(url, { method, body: fd }); // Content-Type 은 브라우저가 boundary 포함 설정
    } else {
      res = await apiFetch(url, {
        method, headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(uploadFolderId && !editingArtifactId
          ? { title, [format]: source, filename, folderId: uploadFolderId } : { title, [format]: source, filename })
      });
    }
    const body = await res.json();
    if (!res.ok) { msg.textContent = '❌ ' + (body.error || 'HTTP ' + res.status); return; }
    const done = editingArtifactId ? '✅ 수정했습니다 (링크 유지): ' : '✅ 올렸습니다: ';
    if (editingArtifactId) cancelArtifactEdit(); // art-msg 를 지우므로 성공 메시지보다 먼저
    msg.textContent = done + body.title + (format === 'markdown' ? ' [Markdown]' : ' [HTML]') + (body.assetCount ? ` (파일 ${body.assetCount}개)` : '');
    document.getElementById('art-title').value = ''; fileInput.value = ''; dirInput.value = ''; pasteArea.value = '';
    loadArtifacts().catch(reportErr);
  } catch (e) { msg.textContent = '❌ 업로드 실패: ' + e.message; }
}
document.getElementById('btn-art-upload').onclick = () => uploadArtifact().catch(reportErr);
document.getElementById('art-paste-toggle').onclick = () => {
  const ta = document.getElementById('art-paste');
  ta.style.display = ta.style.display === 'none' ? '' : 'none';
};

// 2단 탭 (v0.0.70): 상위 [지라봇|아티팩트|임베드 탭…]. 지라봇 → 하위 탭바 표시 + 마지막 하위 탭 복원.
// 아티팩트 → 하위 탭바 숨김 + 아티팩트 패널 표시.
// 임베드 탭 (v0.0.104, id "embed-N") → 서버 설정(/api/dashboard/embed-tabs)대로 만든 iframe 패널. 처음 열 때 src 를 넣는다.
let lastJirabotTab = 'overview';
function showTopTab(name) {
  document.querySelectorAll('.top-tab').forEach(t => t.classList.toggle('active', t.dataset.top === name));
  const subNav = document.getElementById('tabs');
  const embed = name.startsWith('embed-');
  document.body.classList.toggle('embed-mode', embed);
  if (name === 'jirabot') {
    subNav.style.display = '';
    showTab(lastJirabotTab);
    return;
  }
  subNav.style.display = 'none';
  const panelId = embed ? 'panel-' + name : 'panel-artifacts';
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === panelId));
  if (embed) {
    const frame = document.querySelector('#' + panelId + ' iframe');
    if (frame && !frame.getAttribute('src')) frame.setAttribute('src', frame.dataset.src);
    fitEmbedFrames();
  } else if (typeof loadArtifacts === 'function') {
    loadArtifacts().catch(reportErr);
  }
}
document.querySelectorAll('.top-tab').forEach(t => t.onclick = () => showTopTab(t.dataset.top));

// 임베드 탭 (v0.0.104). 서버가 같은 출처 경로만 내려주고, DOM API 로만 만들어 HTML 주입 여지를 두지 않는다.
async function loadEmbedTabs() {
  const res = await apiFetch('/api/dashboard/embed-tabs');
  if (!res.ok) return;
  const tabs = await res.json();
  const nav = document.getElementById('top-tabs');
  const main = document.querySelector('main');
  tabs.forEach(t => {
    const btn = document.createElement('button');
    btn.className = 'top-tab';
    btn.dataset.top = t.id;
    btn.textContent = t.label;
    btn.onclick = () => showTopTab(t.id);
    nav.appendChild(btn);
    const panel = document.createElement('section');
    panel.id = 'panel-' + t.id;
    panel.className = 'panel embed-panel';
    const frame = document.createElement('iframe');
    frame.className = 'embed-frame';
    frame.title = t.label;
    frame.dataset.src = t.src;
    panel.appendChild(frame);
    main.appendChild(panel);
  });
}

// iframe 이 헤더·탭바 아래 남은 화면 높이를 꽉 채우게 한다.
function fitEmbedFrames() {
  document.querySelectorAll('.embed-panel.active iframe').forEach(f => {
    f.style.height = Math.max(400, window.innerHeight - f.getBoundingClientRect().top) + 'px';
  });
}
window.addEventListener('resize', fitEmbedFrames);

document.querySelectorAll('.tab').forEach(t => t.onclick = () => { lastJirabotTab = t.dataset.tab; showTab(t.dataset.tab); });
document.getElementById('trend-weeks').onchange = loadTrends;
['pr-repo', 'pr-author', 'pr-sort'].forEach(id =>
  document.getElementById(id).onchange = renderPrs);
document.getElementById('btn-fr-add').onclick = addFeature;
document.getElementById('btn-filter').onclick = loadIssues;
document.getElementById('f-q').addEventListener('keydown', e => { if (e.key === 'Enter') loadIssues(); });
document.getElementById('wl-scope').onchange = loadWorkload;
document.getElementById('bug-scope').onchange = loadBugs;
document.getElementById('kb-q').addEventListener('input', renderKnowledge);
['kb-category', 'kb-status'].forEach(id => document.getElementById(id).onchange = renderKnowledge);
document.getElementById('btn-gh-add').onclick = async () => {
  const githubLogin = document.getElementById('gh-login').value.trim();
  const jiraDisplayName = document.getElementById('gh-jira').value.trim();
  const msg = document.getElementById('gh-msg');
  if (!githubLogin || !jiraDisplayName) {
    msg.className = 'msg err'; msg.textContent = 'GitHub 로그인과 Jira 이름을 모두 입력하세요.'; return;
  }
  const res = await apiFetch('/api/github-mappings', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ githubLogin, jiraDisplayName })
  });
  const d = await res.json();
  if (!res.ok) { msg.className = 'msg err'; msg.textContent = d.error ?? '등록 실패'; return; }
  msg.className = 'msg ok'; msg.textContent = `${d.status === 'created' ? '등록' : '갱신'} 완료`;
  document.getElementById('gh-login').value = ''; document.getElementById('gh-jira').value = '';
  loadGhMappings();
};
document.getElementById('issues-sort-key').onclick = () => {
  issueKeyDir = issueKeyDir === 'asc' ? 'desc' : 'asc';
  renderIssues();
};
document.getElementById('btn-resolved-toggle').onclick = () => {
  const wrap = document.getElementById('resolved-wrap');
  const opening = wrap.style.display === 'none';
  wrap.style.display = opening ? '' : 'none';
  document.getElementById('btn-resolved-toggle').textContent = opening ? '접기 ▲' : '펼치기 ▼';
  if (opening && !resolvedLoaded) { resolvedLoaded = true; loadResolvedBugs(); }
};
document.getElementById('btn-resolved-search').onclick = loadResolvedBugs;
document.getElementById('resolved-q').addEventListener('keydown', e => { if (e.key === 'Enter') loadResolvedBugs(); });
document.getElementById('btn-import-pr').onclick = async () => {
  const url = document.getElementById('import-pr-url').value.trim();
  const msg = document.getElementById('import-pr-msg');
  if (!url) { msg.className = 'msg warn'; msg.textContent = 'PR URL을 입력해주세요.'; return; }
  const btn = document.getElementById('btn-import-pr');
  btn.disabled = true; btn.textContent = '분석 중…';
  msg.className = 'msg'; msg.textContent = 'PR 분석 중… (GitHub 조회 + 내용 분석 + Jira 전환, 잠시만요)';
  try {
    const res = await apiFetch(API + '/actions/import-pr', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url })
    });
    const d = await res.json();
    if (!d.success) {
      msg.className = 'msg err'; msg.textContent = '실패: ' + (d.message || res.status);
    } else {
      msg.className = 'msg ok';
      msg.innerHTML = `✅ <a href="${d.issueUrl}" target="_blank">${esc(d.issueKey)}</a> 등록 — 영업일 ${d.businessDays.toFixed(1)}일 → SP ${d.storyPoint}, 상태 <b>${esc(d.finalStatus)}</b>, 보고자/담당자 <b>${esc(d.assignee || '미지정')}</b> (현재 스프린트)`;
      document.getElementById('import-pr-url').value = '';
      loadPrs();
    }
  } catch (e) {
    msg.className = 'msg err'; msg.textContent = '오류: ' + e.message;
  } finally {
    btn.disabled = false; btn.textContent = 'PR → 티켓 등록';
  }
};
document.getElementById('btn-backfill').onclick = async () => {
  const btn = document.getElementById('btn-backfill');
  const msg = document.getElementById('trend-msg');
  btn.disabled = true; btn.textContent = '백필 중… (Jira 전체 조회)';
  try {
    const res = await apiFetch(API + '/actions/backfill-history', { method: 'POST' });
    const d = await res.json();
    msg.className = 'msg ok'; msg.textContent = d.result;
    loadTrends();
  } catch (e) {
    msg.className = 'msg err'; msg.textContent = '백필 실패: ' + e.message;
  } finally {
    btn.disabled = false; btn.textContent = '히스토리 백필';
  }
};

document.getElementById('btn-sync').onclick = async () => {
  const btn = document.getElementById('btn-sync');
  btn.disabled = true; btn.textContent = '동기화 중…';
  try {
    const res = await apiFetch(API + '/actions/sync', { method: 'POST' });
    const d = await res.json();
    alert(d.result);
    showTab(document.querySelector('.tab.active').dataset.tab);
    loadOverview();
  } catch (e) {
    alert('동기화 실패: ' + e.message);
  } finally {
    btn.disabled = false; btn.textContent = '지금 동기화';
  }
};

document.getElementById('btn-user-add').onclick = async () => {
  const slackUserId = document.getElementById('u-slack').value.trim();
  const jiraDisplayName = document.getElementById('u-jira').value.trim();
  const msg = document.getElementById('user-msg');
  if (!slackUserId || !jiraDisplayName) {
    msg.className = 'msg err'; msg.textContent = 'Slack ID와 Jira 이름을 모두 입력하세요.'; return;
  }
  const res = await apiFetch('/api/user-mappings', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ slackUserId, jiraDisplayName })
  });
  const d = await res.json();
  if (!res.ok) { msg.className = 'msg err'; msg.textContent = d.error ?? '등록 실패'; return; }
  if (d.warning) { msg.className = 'msg warn'; msg.textContent = d.warning; }
  else { msg.className = 'msg ok'; msg.textContent = `${d.status === 'created' ? '등록' : '갱신'} 완료 (accountId 해석됨)`; }
  document.getElementById('u-slack').value = ''; document.getElementById('u-jira').value = '';
  loadUsers();
};

// ===== 회원 관리 (v0.0.79, 관리자 전용) =====
// 서버가 /api/admin/** 를 ROLE_ADMIN 으로 막으므로 탭 숨김은 UX 일 뿐 — 보안 경계는 서버.
async function loadMe() {
  const res = await apiFetch('/api/dashboard/me');
  if (!res.ok) return;
  const me = await res.json();
  document.getElementById('me-name').textContent = '👤 ' + me.displayName + (me.admin ? '' : ` (${me.username})`);
  // 관리자 전용 탭 (서버도 ROLE_ADMIN 으로 막는다 — 숨김은 UX)
  document.getElementById('tab-members').hidden = !me.admin;
  document.getElementById('tab-users').hidden = !me.admin;
  meIsAdmin = me.admin;
  if (artList.length || artFolders.length) renderArtFolders();   // 아티팩트 탭이 먼저 그려졌다면 🗑 반영
}

async function loadMembers() {
  const res = await apiFetch('/api/admin/users');
  if (!res.ok) throw new Error('/api/admin/users → HTTP ' + res.status);
  const list = await res.json();
  rows('table-members', list.map(u =>
    `<tr><td>${esc(u.displayName)}</td><td>${esc(u.username)}</td>` +
    `<td>${u.enabled ? '<span class="badge done">사용 중</span>' : '<span class="badge todo">비활성</span>'}</td>` +
    `<td class="muted">${fmtDate(u.createdAt)}</td>` +
    `<td><button class="btn" data-m-reset="${u.id}" data-m-user="${esc(u.username)}">비밀번호 초기화</button> ` +
    `<button class="btn" data-m-toggle="${u.id}" data-m-enabled="${u.enabled}">${u.enabled ? '비활성화' : '활성화'}</button> ` +
    `<button class="btn danger" data-m-del="${u.id}" data-m-user="${esc(u.username)}">삭제</button></td></tr>`).join('')
    || '<tr><td colspan="5" class="muted">아직 만든 사용자가 없습니다</td></tr>');

  const tbody = document.querySelector('#table-members tbody');
  tbody.querySelectorAll('[data-m-reset]').forEach(b => b.onclick = async () => {
    const pw = prompt(`${b.dataset.mUser} 의 새 비밀번호 (4자 이상, 평소 쓰지 않는 간단한 비밀번호)`);
    if (!pw) return;
    await memberPatch(b.dataset.mReset, { password: pw }, '비밀번호를 초기화했습니다');
  });
  tbody.querySelectorAll('[data-m-toggle]').forEach(b => b.onclick = () =>
    memberPatch(b.dataset.mToggle, { enabled: b.dataset.mEnabled !== 'true' },
      b.dataset.mEnabled === 'true' ? '비활성화했습니다 (즉시 로그인 불가)' : '활성화했습니다'));
  tbody.querySelectorAll('[data-m-del]').forEach(b => b.onclick = async () => {
    if (!confirm(`${b.dataset.mUser} 계정을 삭제할까요?`)) return;
    const res = await apiFetch('/api/admin/users/' + b.dataset.mDel, { method: 'DELETE' });
    memberMsg(res.ok ? 'ok' : 'err', res.ok ? '삭제했습니다' : '삭제 실패 (HTTP ' + res.status + ')');
    loadMembers().catch(reportErr);
  });
}

function memberMsg(cls, text) {
  const msg = document.getElementById('member-msg');
  msg.className = 'msg ' + cls; msg.textContent = text;
}

async function memberPatch(id, body, okText) {
  const res = await apiFetch('/api/admin/users/' + id, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
  });
  const d = await res.json().catch(() => ({}));
  memberMsg(res.ok ? 'ok' : 'err', res.ok ? okText : (d.error ?? '실패 (HTTP ' + res.status + ')'));
  loadMembers().catch(reportErr);
}

document.getElementById('btn-member-add').onclick = async () => {
  const displayName = document.getElementById('m-name').value.trim();
  const username = document.getElementById('m-username').value.trim();
  const password = document.getElementById('m-password').value;
  const res = await apiFetch('/api/admin/users', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ displayName, username, password })
  });
  const d = await res.json().catch(() => ({}));
  if (!res.ok) { memberMsg('err', d.error ?? '생성 실패 (HTTP ' + res.status + ')'); return; }
  memberMsg('ok', `${d.displayName}(${d.username}) 계정을 만들었습니다 — 아이디/비밀번호를 본인에게 전달해주세요`);
  ['m-name', 'm-username', 'm-password'].forEach(id => document.getElementById(id).value = '');
  loadMembers().catch(reportErr);
};

/* 초기 로드 */
loadMe().catch(reportErr);
loadEmbedTabs().catch(reportErr);
loadOverview().catch(reportErr);
