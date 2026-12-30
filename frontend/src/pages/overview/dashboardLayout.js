/**
 * 팀 현황 대시보드 배치의 모양 (v3). 화면과 상관없는 계산만 있어요.
 *   layout = { v: 3, preset, arrange, dense, widgets: [{ id, type, w, h, sort, rev, view, limit, cfg }] }
 *   rev 는 정렬을 뒤집었을 때만 true 로 있어요 (안 뒤집었으면 칸이 없어요: 예전에 저장한 배치와 같은 모양)
 * 저장과 불러오기는 useDashboardLayout.js 에 있어요.
 */

export const MAX_WIDGETS = 40
export const MAX_STICKY = 2000
export const MAX_LINKS = 20
export const MAX_SHORTCUTS = 30
const MAX_SHORTCUT_KEY = 30
export const MAX_CHECKLIST = 30
export const POMO_WORK = [15, 25, 45, 50]
export const POMO_REST = [5, 10, 15]
// 직접 고를 때의 범위 (분)
export const POMO_WORK_MAX = 180
export const POMO_REST_MAX = 60

// ---------------------------------------------------------------- 정렬 · 보기

// rev: 순서를 뒤집었을 때 이름 (없으면 뒤집지 않는 정렬), tie: 값이 같을 때 무엇으로 세우는지 (뒤집어도 tie 순서는 그대로예요)
// 카드 목록은 마감·만든 차례·완료한 때만 뒤집어요. 진행 칸·담당자·이름은 뒤집어 볼 일이 없어서 버튼을 숨겨요
const TASK_SORTS = [
  { key: 'due', label: '마감 빠른 순', rev: '마감 늦은 순', tie: '마감이 같으면 오래된 순, 마감 없는 카드는 늘 맨 뒤' },
  { key: 'recent', label: '최근 만든 순', rev: '오래된 순' },
  { key: 'column', label: '진행 칸별', tie: '같은 칸은 마감 빠른 순 → 오래된 순' },
  { key: 'assignee', label: '담당자별', tie: '같은 담당자는 마감 빠른 순 → 오래된 순, 담당자 없는 카드는 늘 맨 뒤' },
  { key: 'title', label: '이름순', tie: '이름이 같으면 오래된 순' },
]
const DONE_SORTS = [{ key: 'done', label: '최근 완료 순', rev: '오래전 완료 순', tie: '완료한 때가 같으면 오래된 순' }, ...TASK_SORTS]

export const VIEWS = [
  { key: 'list', label: '목록' },
  { key: 'card', label: '카드' },
  { key: 'group', label: '묶어 보기' },
]

// ---------------------------------------------------------------- 위젯 종류

/** w: 처음 넣을 때 너비 (12칸 중), sorts/views: 고를 수 있는 정렬·보기 */
export const WIDGETS = {
  summary: { label: '팀 개요', icon: 'home', w: 12, desc: '팀 이름 · 팀/내 진행률 · 최종 마감' },
  tasks: { label: '카드 목록', icon: 'board', w: 8, desc: '할 일 보드의 카드를 골라 보기', sorts: TASK_SORTS, views: true },
  timeline: { label: '이번 2주 타임라인', icon: 'timeline', w: 12, desc: '앞으로 2주 할 일 기간 막대 (보드 타임라인의 축소판)' },
  workload: {
    label: '담당자별 현황', icon: 'users', w: 6, desc: '팀원마다 맡은 카드 · 완료 · 기한 지남',
    sorts: [
      { key: 'open', label: '남은 카드 많은 순', rev: '남은 카드 적은 순', tie: '남은 수가 같으면 기한 지난 카드 많은 순 → 이름순' },
      { key: 'done', label: '완료 많은 순', rev: '완료 적은 순', tie: '완료 수가 같으면 남은 카드 적은 순 → 이름순' },
      { key: 'name', label: '이름순', rev: '이름 거꾸로' },
    ],
  },
  contribution: {
    label: '기여도', icon: 'vote', w: 6, desc: '최근 4주 팀원별 기여 몫 (참고용)',
    sorts: [
      { key: 'score', label: '점수 높은 순', rev: '점수 낮은 순', tie: '점수가 같으면 끝낸 카드 많은 순 → 이름순' },
      { key: 'name', label: '이름순', rev: '이름 거꾸로' },
    ],
  },
  upcoming: {
    label: '다가오는 일정', icon: 'calendar', w: 4, desc: '30일 안의 일정 · 회의 · 마감',
    sorts: [
      { key: 'soon', label: '가까운 순', rev: '먼 순', tie: '시각이 같으면 이름순' },
      { key: 'kind', label: '종류별', rev: '종류 거꾸로', tie: '같은 종류는 가까운 순' },
    ],
  },
  recentFiles: {
    label: '최근 파일', icon: 'file', w: 4, desc: '팀 클라우드에 최근 올라온 파일',
    sorts: [
      { key: 'recent', label: '최근 순', rev: '오래된 순', tie: '시각이 같으면 이름순' },
      { key: 'name', label: '이름순', rev: '이름 거꾸로', tie: '이름이 같으면 최근 순' },
      { key: 'uploader', label: '등록자별', rev: '등록자 거꾸로', tie: '같은 등록자는 최근 순' },
    ],
  },
  notice: { label: '공지', icon: 'megaphone', w: 4, desc: '고정·최신 팀 공지와 필독 확인' },
  miniCalendar: { label: '미니 캘린더', icon: 'calendar', w: 4, desc: '이번 달 일정·마감을 달력에서 바로 확인' },
  pomodoro: { label: '타이머 · 알림', icon: 'timer', w: 4, desc: '25분 집중 · 5분 휴식 타이머와 "N분 뒤 알려 줘" 알림' },
  checklist: { label: '체크리스트', icon: 'checklist', w: 4, desc: '오늘 할 일을 빠르게 적고 체크 (나만 보여요)' },
  dday: { label: 'D-day', icon: 'flag', w: 4, desc: '최종 마감이나 내가 정한 날까지' },
  links: { label: '바로가기', icon: 'link', w: 4, desc: '팀 메뉴와 자주 가는 주소 (나만 보여요)' },
  sticky: { label: '포스트잇', icon: 'note', w: 4, desc: '자유롭게 적는 메모 (나만 보여요)' },
}

/** 위 막대에 늘 글자로 보여 주는 것 (TopStrip.jsx). 위젯으로 넣어 저장해 둔 예전 배치에서는 빼요 */
const PINNED_TYPES = ['clock', 'weather']

export const isKnownType = (type) => Object.hasOwn(WIDGETS, type)

export const TASK_FILTERS = [
  { key: 'due', label: '마감 임박' },
  { key: 'mine', label: '내 할 일' },
  { key: 'all', label: '전체' },
  { key: 'unassigned', label: '담당자 없음' },
  { key: 'done', label: '최근 완료' },
  { key: 'column', label: '보드 칸' },
]
export const DUE_DAYS = [3, 7, 14]
export const STICKY_COLORS = [
  { key: 'yellow', label: '노랑' },
  { key: 'pink', label: '분홍' },
  { key: 'blue', label: '파랑' },
  { key: 'green', label: '초록' },
]
// ---------------------------------------------------------------- 배치 방식

export const ARRANGES = [
  { key: 'grid', label: '자유 격자', hint: '너비·높이를 자유롭게, 빈칸 없이 채워요' },
  { key: 'rows', label: '가로 정렬', hint: '한 줄로 옆으로 늘어놓고 옆으로 넘겨 봐요' },
  { key: 'stack', label: '세로 정렬', hint: '한 줄에 하나씩 위에서 아래로' },
  { key: 'cols2', label: '2단 세로', hint: '두 줄 기둥에 차례로 쌓아요' },
  { key: 'cols3', label: '3단 세로', hint: '세 줄 기둥에 차례로 쌓아요' },
]

export const WIDTHS = [
  { label: 'S', title: '작게 (1/3)', w: 4 },
  { label: 'M', title: '중간 (1/2)', w: 6 },
  { label: 'L', title: '크게 (2/3)', w: 8 },
  { label: '전체', title: '한 줄 전체', w: 12 },
]

export const MIN_W = 3
export const MIN_H = 140
export const MAX_H = 1400

// ---------------------------------------------------------------- 글자 · 주소 · 날짜

/** 널 문자를 지우고(서버 DB 가 못 받아요) 글자 단위로 잘라요 */
export function cleanText(value, max) {
  if (typeof value !== 'string') return ''
  const text = (value.toWellFormed?.() ?? value).replaceAll('\u0000', '')
  return text.length <= max ? text : Array.from(text).slice(0, max).join('')
}

// 제어 문자와, 글자 방향을 뒤집는 문자
const UNSAFE_CHARS = /[\u0000-\u001F\u007F-\u009F‪-‮⁦-⁩]/

/** 열어도 되는 http·https 주소면 그 주소(href), 아니면 null */
export function safeUrl(raw) {
  if (typeof raw !== 'string') return null
  const text = raw.trim()
  // 서버의 정리 규칙과 같게 "http(s)://호스트" 로 시작해야 해요
  if (UNSAFE_CHARS.test(text) || !/^https?:\/\/[^/\s?#]+/i.test(text)) return null
  try {
    const u = new URL(text)
    return (u.protocol === 'http:' || u.protocol === 'https:') && u.hostname ? u.href : null
  } catch {
    return null
  }
}

/** 저장할 주소: 적은 그대로 두되, 빈칸이 있으면 바꿔 적은 주소로. 못 쓰면 null */
export function storableUrl(raw) {
  const href = safeUrl(raw)
  if (!href) return null
  const text = raw.trim()
  const out = /\s/.test(text) ? href : text
  return out.length <= 500 ? out : null
}

/** 객체 키 순서와 상관없이 같은 값이면 같은 글자가 되게 JSON 으로 (서버 jsonb 는 키 순서를 바꿔 저장해요) */
export function stableStringify(value) {
  if (Array.isArray(value)) return `[${value.map((v) => stableStringify(v) ?? 'null').join(',')}]`
  if (isObject(value)) {
    const parts = Object.keys(value).sort()
      .filter((k) => value[k] !== undefined)
      .map((k) => `${JSON.stringify(k)}:${stableStringify(value[k])}`)
    return `{${parts.join(',')}}`
  }
  return JSON.stringify(value)
}

function utcDay(s) {
  if (typeof s !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(s)) return null
  const [y, m, d] = s.split('-').map(Number)
  const time = Date.UTC(y, m - 1, d)
  return new Date(time).toISOString().slice(0, 10) === s ? time : null
}

export const isValidDate = (s) => utcDay(s) !== null

/** from 에서 to 까지 며칠. 날짜가 이상하면 null */
export function daysBetweenDates(from, to) {
  const a = utcDay(from)
  const b = utcDay(to)
  return a === null || b === null ? null : Math.round((b - a) / 86400000)
}

// ---------------------------------------------------------------- 위젯 설정 검사

const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v))
const oneOf = (value, list, fallback) => (list.includes(value) ? value : fallback)
const bool = (value, fallback) => (typeof value === 'boolean' ? value : fallback)
const isObject = (v) => v !== null && typeof v === 'object' && !Array.isArray(v)
const minutes = (v, max, fallback) => (Number.isInteger(Number(v)) && Number(v) >= 1 ? Math.min(max, Number(v)) : fallback)

/** 종류마다 아는 값만 남겨요 */
export function normalizeCfg(type, raw) {
  const c = isObject(raw) ? raw : {}
  switch (type) {
    case 'summary':
      return { identity: bool(c.identity, true), links: bool(c.links, true), deadline: bool(c.deadline, true), columns: bool(c.columns, false) }
    case 'tasks': {
      const col = c.col == null ? null : Number(c.col)
      return {
        filter: oneOf(c.filter, TASK_FILTERS.map((f) => f.key), 'due'),
        days: oneOf(c.days, DUE_DAYS, 7),
        overdueOnly: bool(c.overdueOnly, false),
        includeDone: bool(c.includeDone, false),
        col: Number.isFinite(col) ? col : null,
        // 요약은 '내 할 일'에서만
        summary: c.filter === 'mine' ? oneOf(c.summary, ['off', 'top', 'only'], 'off') : 'off',
      }
    }
    case 'pomodoro':
      return {
        // 정해 둔 시간 말고 직접 적은 분도 받아요 (정수, 1분 ~ 상한)
        work: minutes(c.work, POMO_WORK_MAX, 25),
        rest: minutes(c.rest, POMO_REST_MAX, 5),
        sound: bool(c.sound, true),
      }
    case 'checklist':
      return {
        title: cleanText(c.title, 40),
        hideDone: bool(c.hideDone, false),
        items: (Array.isArray(c.items) ? c.items : [])
          .map((item) => ({
            id: cleanText(item?.id, 20) || newId(),
            text: cleanText(item?.text, 120).trim(),
            done: bool(item?.done, false),
          }))
          .filter((item) => item.text)
          .slice(0, MAX_CHECKLIST),
      }
    case 'miniCalendar':
      return { showTasks: bool(c.showTasks, true), showEvents: bool(c.showEvents, true) }
    case 'dday':
      return { source: oneOf(c.source, ['final', 'custom'], 'final'), label: cleanText(c.label, 40), date: isValidDate(c.date) ? c.date : null }
    case 'links':
      return {
        team: bool(c.team, true),
        // menus: 버튼으로 보여 줄 화면을 고른 순서대로. 없으면(고르기 전) 팀 메뉴 전부
        ...(Array.isArray(c.menus)
          ? { menus: [...new Set(c.menus.map((key) => cleanText(key, MAX_SHORTCUT_KEY)).filter(Boolean))].slice(0, MAX_SHORTCUTS) }
          : {}),
        items: (Array.isArray(c.items) ? c.items : [])
          .map((item) => ({ label: cleanText(item?.label, 40), url: storableUrl(item?.url) }))
          .filter((item) => item.url)
          .slice(0, MAX_LINKS),
      }
    case 'notice':
      // limit: null 이면 크기에 맞춰 자동 (새로 넣는 공지 위젯의 기본값), 숫자면 1~10 (이미 저장된 값은 그대로)
      return { limit: c.limit === null ? null : clamp(Math.round(Number(c.limit)) || 3, 1, 10), mustOnly: bool(c.mustOnly, false) }
    case 'sticky':
      return { text: cleanText(c.text, MAX_STICKY), color: oneOf(c.color, STICKY_COLORS.map((s) => s.key), 'yellow') }
    default:
      return {}
  }
}

export function newId() {
  const uuid = globalThis.crypto?.randomUUID?.()
  if (uuid) return uuid.slice(0, 8)
  // http 로 여는 사내망 주소에는 randomUUID 가 없어요
  if (globalThis.crypto?.getRandomValues) {
    return Array.from(globalThis.crypto.getRandomValues(new Uint8Array(4)), (b) => b.toString(16).padStart(2, '0')).join('')
  }
  return Math.random().toString(36).slice(2, 10)
}

export function sortsFor(widget) {
  if (widget.type === 'tasks') {
    if (widget.cfg.summary === 'only') return null
    return widget.cfg.filter === 'done' ? DONE_SORTS : TASK_SORTS
  }
  return WIDGETS[widget.type]?.sorts ?? null
}

/** 고른 정렬의 지금 이름 (뒤집었으면 뒤집은 이름) */
export const sortLabel = (option, reversed) => (reversed && option.rev ? option.rev : option.label)

export const hasViews = (widget) => !!WIDGETS[widget.type]?.views && !(widget.type === 'tasks' && widget.cfg.summary === 'only')

function defaultSort(type, cfg) {
  if (type === 'tasks') return cfg.filter === 'done' ? 'done' : 'due'
  return WIDGETS[type].sorts?.[0]?.key ?? null
}

const sortOption = (type, cfg, sort) =>
  (type === 'tasks' ? (cfg.filter === 'done' ? DONE_SORTS : TASK_SORTS) : WIDGETS[type].sorts)?.find((s) => s.key === sort)

const allowedSort = (type, cfg, sort) => sortOption(type, cfg, sort)?.key ?? defaultSort(type, cfg)

/** 예전에 저장한 '카드 번호순'(number)은 '최근 만든 순'을 뒤집은 것과 같아요 */
const savedSort = (type, raw) =>
  (type === 'tasks' && raw.sort === 'number' ? { sort: 'recent', rev: raw.rev !== true } : { sort: raw.sort, rev: raw.rev === true })

export function makeWidget(type, { cfg, w, h, sort, view, limit } = {}) {
  const def = WIDGETS[type]
  const clean = normalizeCfg(type, type === 'notice' && cfg?.limit === undefined ? { ...cfg, limit: null } : cfg)
  return {
    id: newId(),
    type,
    w: w ?? def.w,
    h: h ?? null,
    sort: allowedSort(type, clean, sort),
    view: def.views ? view ?? 'list' : null,
    limit: limit ?? null,
    cfg: clean,
  }
}

const tasksWidget = (cfg, extra = {}) => makeWidget('tasks', { ...extra, cfg })

// ---------------------------------------------------------------- 이름

export function taskTitle(cfg, columns) {
  switch (cfg.filter) {
    case 'due': return cfg.overdueOnly ? '기한 지남' : '마감 임박'
    case 'mine': return cfg.includeDone ? '전체 내 할 일' : '내 할 일'
    case 'all': return '전체 할 일'
    case 'unassigned': return '담당자 없는 카드'
    case 'done': return '최근 완료'
    default: return columns?.find((c) => c.id === cfg.col)?.name ?? '없어진 칸'
  }
}

export function widgetLabel(widget, columns) {
  if (widget.type === 'tasks') return taskTitle(widget.cfg, columns)
  return WIDGETS[widget.type]?.label ?? '볼 수 없는 위젯'
}

export const widgetIcon = (widget) => WIDGETS[widget.type]?.icon ?? 'more'

// ---------------------------------------------------------------- 위젯 추가 목록

/** 팀에서만 뜻이 있는 위젯 (팀원별 업무량 · 기여도). 개인 공간(혼자 쓰는 팀)에서는 빼요 */
export const TEAM_ONLY_WIDGETS = ['workload', 'contribution']

/** 개인 공간이면 팀 전용 위젯을 뺀 배치. 뺄 게 없으면 같은 배치를 그대로 돌려줘요 */
export function forSpace(layout, personal) {
  if (!personal || !layout?.widgets?.some((w) => TEAM_ONLY_WIDGETS.includes(w.type))) return layout
  return { ...layout, widgets: layout.widgets.filter((w) => !TEAM_ONLY_WIDGETS.includes(w.type)) }
}

/** 개인 공간에서 쓸 빠른 구성 ("팀 관리" 구성은 빼요) */
export const presetsFor = (personal) => (personal ? PRESETS.filter((p) => p.key !== 'lead') : PRESETS)

/** 오른쪽 사이드바의 "위젯 추가". make 는 새 위젯, match 는 이미 넣은 개수를 셀 때 */
export function catalog(columns, personal = false) {
  if (personal) {
    // 개인 공간: 팀원별 업무량 · 기여도는 빼고, 묶음 이름도 "진행"
    return catalog(columns).map((g) => (g.key === 'team'
      ? { ...g, label: '진행', items: g.items.filter((it) => !TEAM_ONLY_WIDGETS.includes(it.key)) }
      : g))
  }
  const simple = (type) => ({
    key: type, label: WIDGETS[type].label, desc: WIDGETS[type].desc, icon: WIDGETS[type].icon,
    make: () => makeWidget(type), match: (w) => w.type === type,
  })
  const tasks = (key, label, desc, icon, cfg, filters, w) => ({
    key, label, desc, icon,
    make: () => tasksWidget(cfg, w ? { w } : {}),
    match: (x) => x.type === 'tasks' && filters.includes(x.cfg.filter),
  })
  return [
    { key: 'team', label: '팀 · 진행', items: [simple('summary'), simple('workload'), simple('contribution')] },
    {
      key: 'tasks',
      label: '할 일 보드',
      items: [
        tasks('due', '마감 임박', '곧 마감이거나 기한이 지난 카드', 'clock', { filter: 'due' }, ['due']),
        tasks('mine', '내 할 일', '나에게 배정된 카드', 'checkCircle', { filter: 'mine' }, ['mine']),
        tasks('list', '카드 목록', '전체 · 담당자 없음 · 최근 완료', 'board', { filter: 'all' }, ['all', 'unassigned', 'done'], 12),
        simple('timeline'),
      ],
    },
    {
      key: 'columns',
      label: '보드 칸',
      items: (columns ?? []).map((c) => ({
        key: `column:${c.id}`,
        label: c.name,
        desc: `할 일 보드의 '${c.name}' 칸 · 카드 ${c.count}개${c.done ? ' · 완료 칸' : ''}`,
        icon: c.done ? 'checkCircle' : 'board',
        make: () => tasksWidget({ filter: 'column', col: c.id }, { w: 4 }),
        match: (w) => w.type === 'tasks' && w.cfg.filter === 'column' && w.cfg.col === c.id,
      })),
    },
    { key: 'resources', label: '일정 · 자료', items: [simple('miniCalendar'), simple('upcoming'), simple('recentFiles'), simple('notice')] },
    { key: 'tools', label: '내 도구', items: [simple('pomodoro'), simple('checklist'), simple('dday'), simple('links'), simple('sticky')] },
  ]
}

// ---------------------------------------------------------------- 빠른 구성 (프리셋)

const progressOnly = (w) => makeWidget('summary', { w, cfg: { identity: false, links: false, deadline: false, columns: true } })

/** columns: 보드 칸 목록 (프리셋이 칸을 쓰기도 해요) */
export const PRESETS = [
  {
    key: 'balanced',
    label: '기본',
    hint: '팀 개요 아래 마감·내 할 일을 나란히, 그 아래 공지·일정·파일',
    arrange: 'grid',
    build: () => [
      makeWidget('summary', { w: 12 }),
      tasksWidget({ filter: 'due' }, { w: 6 }), tasksWidget({ filter: 'mine' }, { w: 6 }),
      makeWidget('notice', { w: 4 }), makeWidget('upcoming', { w: 4 }), makeWidget('recentFiles', { w: 4 }),
    ],
  },
  {
    key: 'kanban',
    label: '보드 칸 그대로',
    hint: '할 일 보드의 칸을 옆으로 나란히 (가로 정렬)',
    arrange: 'rows',
    build: (columns) => (columns ?? []).map((c) => tasksWidget({ filter: 'column', col: c.id }, { w: 4, h: 460 })),
  },
  {
    key: 'mine',
    label: '내 일 중심',
    hint: '내 할 일 · 전체 내 할 일 · 마감 · 기한 지남',
    arrange: 'grid',
    build: () => [
      tasksWidget({ filter: 'mine' }, { w: 6 }), tasksWidget({ filter: 'due' }, { w: 6 }),
      tasksWidget({ filter: 'mine', includeDone: true }, { w: 8, view: 'group' }),
      tasksWidget({ filter: 'mine', summary: 'only' }, { w: 4 }),
      tasksWidget({ filter: 'due', overdueOnly: true }, { w: 6 }), makeWidget('upcoming', { w: 6 }),
    ],
  },
  {
    key: 'lead',
    label: '팀 관리',
    hint: '진행률 · 담당자별 · 담당자 없는 카드 · 기여도',
    arrange: 'grid',
    build: () => [
      makeWidget('summary', { w: 12 }),
      progressOnly(6), makeWidget('workload', { w: 6 }),
      tasksWidget({ filter: 'unassigned' }, { w: 6 }), tasksWidget({ filter: 'due', overdueOnly: true }, { w: 6 }),
      makeWidget('contribution', { w: 6 }), tasksWidget({ filter: 'done' }, { w: 6 }),
    ],
  },
  {
    key: 'compact',
    label: '한눈에 (3단)',
    hint: '여러 위젯을 3단 기둥에 차례로',
    arrange: 'cols3',
    build: () => [
      progressOnly(6), tasksWidget({ filter: 'due' }), tasksWidget({ filter: 'mine' }),
      makeWidget('upcoming'), makeWidget('recentFiles'), tasksWidget({ filter: 'mine', summary: 'only' }, { w: 4 }),
    ],
  },
]

export function presetLayout(key, columns, personal = false) {
  const p = PRESETS.find((x) => x.key === key) ?? PRESETS[0]
  const widgets = p.build(columns)
  return forSpace({ v: 3, preset: p.key, arrange: p.arrange, dense: true, widgets: widgets.length ? widgets : PRESETS[0].build() }, personal)
}

// ---------------------------------------------------------------- 저장값 검사 · 옛 배치 변환

/** 옛 종류(v1·v2) → 새 종류와 설정. 옛 종류가 아니면 null */
function upgrade(raw) {
  switch (raw.type) {
    case 'progress': return { type: 'summary', cfg: { identity: false, links: false, deadline: false, columns: true } }
    case 'dueSoon': return { type: 'tasks', cfg: { filter: 'due', days: 7 } }
    case 'overdue': return { type: 'tasks', cfg: { filter: 'due', overdueOnly: true } }
    case 'myTasks': return { type: 'tasks', cfg: { filter: 'mine', includeDone: false } }
    case 'myAll': return { type: 'tasks', cfg: { filter: 'mine', includeDone: true } }
    case 'allTasks': return { type: 'tasks', cfg: { filter: 'all' } }
    case 'unassigned': return { type: 'tasks', cfg: { filter: 'unassigned' } }
    case 'recentDone': return { type: 'tasks', cfg: { filter: 'done' } }
    case 'column': return { type: 'tasks', cfg: { filter: 'column', col: raw.col } }
    case 'memo': return { type: 'tasks', cfg: { filter: 'mine', summary: 'only' } }
    default: return null
  }
}

/** 모르는 설정은 그대로 두고 널 문자만 지워요 */
function keepRaw(value) {
  if (typeof value === 'string') return (value.toWellFormed?.() ?? value).replaceAll('\u0000', '')
  if (Array.isArray(value)) return value.map(keepRaw)
  if (isObject(value)) return Object.fromEntries(Object.entries(value).map(([k, v]) => [keepRaw(k), keepRaw(v)]))
  return value
}

function normalizeWidget(raw) {
  if (!isObject(raw) || typeof raw.type !== 'string' || !raw.type) return null
  const old = upgrade(raw)
  const type = old?.type ?? cleanText(raw.type, 40)
  if (!type || PINNED_TYPES.includes(type)) return null // 널 문자뿐인 종류, 위 막대에 있는 시계·날씨
  // 옛 종류에서 바꾼 위젯은 id 를 새로 받아요 (널 문자뿐인 id 도)
  const id = (!old && cleanText(raw.id, 40)) || newId()
  const def = isKnownType(type) ? WIDGETS[type] : null
  const w = clamp(Math.round(Number(raw.w) || def?.w || 4), MIN_W, 12)
  const h = raw.h == null ? null : clamp(Math.round(Number(raw.h) / 10) * 10 || MIN_H, MIN_H, MAX_H)
  if (!def) {
    // 다른 버전에서 만든 위젯: 버리지 않고 그대로 둬요
    return { id, type, w, h, ...(raw.cfg === undefined ? {} : { cfg: keepRaw(raw.cfg) }) }
  }
  const cfg = normalizeCfg(type, old ? old.cfg : raw.cfg)
  const saved = savedSort(type, raw)
  return {
    id,
    type,
    w,
    h,
    sort: allowedSort(type, cfg, saved.sort),
    // 저장된 정렬이 지금도 쓰는 것이고 뒤집을 수 있을 때만 뒤집기도 살려요
    ...(saved.rev && sortOption(type, cfg, saved.sort)?.rev ? { rev: true } : {}),
    view: def.views ? oneOf(raw.view, VIEWS.map((v) => v.key), 'list') : null,
    // 일정·파일은 서버가 5건만 줘서 상한 5
    limit: raw.limit == null ? null : clamp(Math.round(Number(raw.limit)) || 5, 1, type === 'upcoming' || type === 'recentFiles' ? 5 : 50),
    cfg,
  }
}

export function normalize(raw) {
  if (!raw || !Array.isArray(raw.widgets)) return null
  const seen = new Set()
  const widgets = []
  for (const r of raw.widgets) {
    if (widgets.length >= MAX_WIDGETS) break
    const w = normalizeWidget(r)
    if (!w) continue
    while (seen.has(w.id)) w.id = newId()
    seen.add(w.id)
    widgets.push(w)
  }
  return {
    v: 3,
    preset: cleanText(raw.preset, 40) || null,
    arrange: ARRANGES.some((a) => a.key === raw.arrange) ? raw.arrange : 'grid',
    dense: raw.dense !== false,
    widgets,
  }
}

/** 예전(v1) 배치 → 새 배치 */
export function fromV1(raw) {
  if (!raw || !Array.isArray(raw.blocks)) return null
  const span = { s: 4, m: 6, l: 8, xl: 12 }
  const sortMap = { urgent: 'due' }
  return normalize({
    preset: null,
    arrange: 'grid',
    widgets: raw.blocks.filter((b) => !b.hidden).map((b) => ({
      type: b.id, w: span[b.size] ?? 6, sort: sortMap[raw.sort?.[b.id]] ?? raw.sort?.[b.id],
    })),
  })
}

const isPersonalNote = (w) => w.type === 'sticky' || w.type === 'checklist'

const sameValue = (a, b) => stableStringify(a ?? null) === stableStringify(b ?? null)

/** 한 값을 합쳐요. 한쪽만 바꿨으면 바꾼 쪽, 둘 다 바꿨으면 이 창의 것 (base: 이 창에서 고치기 전 값) */
const pickField = (base, theirs, mine) => (sameValue(mine, base) ? theirs : mine)

/** 포스트잇 하나. 두 창에서 글을 다르게 고쳤으면 서버 글을 두고, 이 창의 글은 extra 로 돌려줘요 */
function mergeNote(base, theirs, mine) {
  const color = pickField(base?.color, theirs.color, mine.color)
  const bothWrote = !sameValue(mine.text, theirs.text) && !sameValue(mine.text, base?.text) && !sameValue(theirs.text, base?.text)
  if (!bothWrote) return { cfg: { ...theirs, color, text: pickField(base?.text, theirs.text, mine.text) } }
  // 한쪽이 다른 쪽 글을 품고 있으면 (이어서 적었으면) 긴 글 하나로 충분해요
  if (theirs.text.includes(mine.text)) return { cfg: { ...theirs, color } }
  if (mine.text.includes(theirs.text)) return { cfg: { ...theirs, color, text: mine.text } }
  return { cfg: { ...theirs, color }, extra: { ...mine } }
}

/** 체크리스트 하나. 항목마다 합쳐요: 한쪽에서 지운 것은 지우고(다른 쪽이 고쳤으면 남겨요), 새 항목은 모두 남겨요 */
function mergeChecklist(base, theirs, mine) {
  const before = new Map((base?.items ?? []).map((it) => [it.id, it]))
  const mineById = new Map(mine.items.map((it) => [it.id, it]))
  const items = []
  for (const it of theirs.items) {
    const own = mineById.get(it.id)
    const old = before.get(it.id)
    if (own) items.push({ ...it, text: pickField(old?.text, it.text, own.text), done: pickField(old?.done, it.done, own.done) })
    else if (!old || !sameValue(old, it)) items.push(it)
  }
  const seen = new Set(theirs.items.map((it) => it.id))
  for (const own of mine.items) {
    if (seen.has(own.id)) continue
    const old = before.get(own.id)
    if (!old || !sameValue(old, own)) items.push(own)
  }
  const cfg = {
    ...theirs,
    title: pickField(base?.title, theirs.title, mine.title),
    hideDone: pickField(base?.hideDone, theirs.hideDone, mine.hideDone),
    items: items.slice(0, MAX_CHECKLIST),
  }
  const rest = items.slice(MAX_CHECKLIST)
  return rest.length ? { cfg, extra: { ...cfg, items: rest } } : { cfg }
}

/**
 * 두 창에서 동시에 고쳤을 때: 서버 배치를 기준으로, 이 창에서 고친 포스트잇·체크리스트만 합쳐요.
 * 색만 바꿨으면 색만 옮기고, 두 창에서 글을 다르게 적었으면 메모를 하나 더 만들어 둘 다 남겨요.
 * @param {Map<string, object|null>} edits 이 창에서 고친 위젯 id → 고치기 전 cfg (이 창에서 새로 만든 것은 null)
 * @returns {{ layout, merged: boolean, edits: Map }} merged 면 합친 것이 있어서 다시 저장해야 해요.
 *   edits 는 다시 저장하다 또 부딪혔을 때 쓸 값이에요 (고치기 전 cfg = 지금 서버 것)
 */
export function mergeSticky(server, local, edits) {
  const widgets = [...server.widgets]
  const left = new Map()
  for (const [id, base] of edits) {
    const mine = local.widgets.find((w) => w.id === id && isPersonalNote(w))
    if (!mine) continue
    const at = widgets.findIndex((w) => w.id === id && w.type === mine.type)
    if (at < 0) {
      const written = mine.type === 'sticky' ? mine.cfg.text.trim() : mine.cfg.items.length > 0
      if (written && widgets.length < MAX_WIDGETS) {
        const added = widgets.some((w) => w.id === id) ? { ...mine, id: newId() } : mine
        widgets.push(added)
        left.set(added.id, null)
      }
      continue
    }
    const theirs = widgets[at]
    const { cfg, extra } = (mine.type === 'sticky' ? mergeNote : mergeChecklist)(base, theirs.cfg, mine.cfg)
    let next = cfg
    if (extra && widgets.length < MAX_WIDGETS) {
      const added = { ...mine, id: newId(), cfg: extra }
      widgets.splice(at + 1, 0, added)
      left.set(added.id, null)
    } else if (extra && mine.type === 'sticky') {
      // 위젯을 더 놓을 자리가 없으면 한 장에 이어 붙여요
      next = { ...cfg, text: cleanText(`${cfg.text}\n\n${extra.text}`, MAX_STICKY) }
    }
    if (!sameValue(next, theirs.cfg)) {
      widgets[at] = { ...theirs, cfg: next }
      left.set(id, theirs.cfg)
    }
  }
  return { layout: { ...server, widgets }, merged: left.size > 0, edits: left }
}

// ---------------------------------------------------------------- 정렬 함수

const byNumber = (a, b) => a.number - b.number
const dueValue = (t) => (t.daysLeft == null ? Number.POSITIVE_INFINITY : t.daysLeft)
const ko = (a, b) => (a ?? '').localeCompare(b ?? '', 'ko')
const time = (v) => (v ? new Date(v).getTime() : 0)

/** 첫 기준만 뒤집고, 같을 때 보는 기준(ties)은 그대로 둬요 */
const ordered = (list, reversed, first, ...ties) => [...list].sort((a, b) => {
  const d = first(a, b)
  if (d) return reversed ? -d : d
  for (const tie of ties) {
    const t = tie(a, b)
    if (t) return t
  }
  return 0
})

/** 값이 없는 것은 어느 방향이든 맨 뒤로 */
const missingLast = (list, has, sort) => [...sort(list.filter(has)), ...sort(list.filter((x) => !has(x)))]

const byDue = (a, b) => {
  const x = dueValue(a)
  const y = dueValue(b)
  return x === y ? 0 : x - y // 무한대끼리 빼면 NaN 이라 먼저 비교해요
}
const byName = (a, b) => ko(a.name, b.name)

export function sortTasks(list, how, reversed = false) {
  const go = (...by) => ordered(list, reversed, ...by)
  switch (how) {
    case 'column': return go((a, b) => (a.columnPosition ?? 0) - (b.columnPosition ?? 0) || ko(a.columnName, b.columnName), byDue, byNumber)
    case 'assignee': return missingLast(list, (t) => t.assigneeName, (l) => ordered(l, reversed, (a, b) => ko(a.assigneeName, b.assigneeName), byDue, byNumber))
    case 'title': return go((a, b) => ko(a.title, b.title), byNumber)
    case 'recent': return go((a, b) => b.number - a.number) // 카드 번호가 만든 차례예요
    case 'done': return go((a, b) => time(b.completedAt) - time(a.completedAt), byNumber)
    default: return missingLast(list, (t) => t.daysLeft != null, (l) => ordered(l, reversed, byDue, byNumber))
  }
}

/** 담당자별 현황: rows = [{ name, open, done, overdue }] */
export function sortWorkload(rows, how, reversed = false) {
  switch (how) {
    case 'name': return ordered(rows, reversed, byName)
    case 'done': return ordered(rows, reversed, (a, b) => b.done - a.done, (a, b) => a.open - b.open, byName)
    default: return ordered(rows, reversed, (a, b) => b.open - a.open, (a, b) => b.overdue - a.overdue, byName)
  }
}

/** 기여도: members = [{ name, score, tasksDone }] */
export function sortContribution(members, how, reversed = false) {
  if (how === 'name') return ordered(members, reversed, byName)
  return ordered(members, reversed, (a, b) => b.score - a.score, (a, b) => (b.tasksDone ?? 0) - (a.tasksDone ?? 0), byName)
}

export function sortUpcoming(list, how, reversed = false) {
  const soon = (a, b) => new Date(a.startsAt) - new Date(b.startsAt)
  const title = (a, b) => ko(a.title, b.title)
  if (how === 'kind') return ordered(list, reversed, (a, b) => ko(a.kind, b.kind), soon, title)
  return ordered(list, reversed, soon, title)
}

export function sortFiles(list, how, reversed = false) {
  const recent = (a, b) => new Date(b.updatedAt) - new Date(a.updatedAt)
  if (how === 'name') return ordered(list, reversed, byName, recent)
  if (how === 'uploader') return ordered(list, reversed, (a, b) => ko(a.uploadedByName, b.uploadedByName), recent)
  return ordered(list, reversed, recent, byName)
}
