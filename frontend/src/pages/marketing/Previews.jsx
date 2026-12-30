import { useEffect, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import { MENUS } from '../../teamMenus.js'

/**
 * 마케팅 페이지의 움직이는 미리보기. 실제 Orbit 화면 모양을 줄여 그린 그림이에요.
 * 로그인 없이 보는 페이지라 실제 팀의 대화·회의·파일은 절대 불러오지 않고, 아래 예시 데이터만 써요.
 */

const PEOPLE = {
  minji: { name: '민지', tone: 1 },
  junho: { name: '준호', tone: 2 },
  haeun: { name: '하은', tone: 3 },
  seoyeon: { name: '서연', tone: 4 },
}

function reducedMotion() {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
}

/**
 * 0 → count-1 단계를 ms 마다 돌려요. 화면 밖이면 멈추고, 움직임 줄이기 설정이면 마지막 단계에 멈춰요.
 * @returns [단계, 감시할 요소 ref]
 */
export function useStep(count, ms = 1600) {
  const [step, setStep] = useState(() => (reducedMotion() ? count - 1 : 0))
  const [visible, setVisible] = useState(false)
  const ref = useRef(null)

  useEffect(() => {
    const el = ref.current
    if (!el || typeof IntersectionObserver === 'undefined') {
      setVisible(true)
      return
    }
    const io = new IntersectionObserver(([e]) => setVisible(e.isIntersecting), { threshold: 0.25 })
    io.observe(el)
    return () => io.disconnect()
  }, [])

  useEffect(() => {
    if (!visible || reducedMotion()) return
    const t = setInterval(() => setStep((s) => (s + 1) % count), ms)
    return () => clearInterval(t)
  }, [visible, count, ms])

  return [step, ref]
}

function Avatar({ who, size = 22 }) {
  const p = PEOPLE[who]
  return (
    <span className={`omp-av tone-${p.tone}`} style={{ width: size, height: size, fontSize: size * 0.45 }} aria-hidden="true">
      {p.name.slice(0, 1)}
    </span>
  )
}

function SampleBadge() {
  return <span className="omp-sample">예시 화면</span>
}

/** 왼쪽 메뉴 (실제 teamMenus.js 순서) */
function Side({ active }) {
  return (
    <div className="omp-side" aria-hidden="true">
      <div className="omp-team">
        <span className="omp-team-ic">캡</span>
        <span>
          <strong>캡스톤 3조</strong>
          <small>조별 과제</small>
        </span>
      </div>
      <span className={`omp-nav${active === 'home' ? ' on' : ''}`}><Icon name="home" size={14} />대시보드</span>
      {MENUS.map((m) => (
        <span key={m.key} className={`omp-nav${active === m.key ? ' on' : ''}`}>
          <Icon name={m.icon} size={14} />
          {m.label}
        </span>
      ))}
    </div>
  )
}

export function Frame({ children, className = '', label, bare = false }) {
  if (bare) return <div className={`omp omp-bare ${className}`} aria-label={label} role="img">{children}</div>
  return (
    <figure className={`omp ${className}`} aria-label={label}>
      <div className="omp-bar" aria-hidden="true">
        <i /><i /><i />
        <span className="omp-url">orbit</span>
      </div>
      {children}
      <SampleBadge />
    </figure>
  )
}

/* ── 할 일 보드 ───────────────────────────────────────────── */

const BOARD_STEPS = 5
export function BoardPreview({ withSide = true, bare = false }) {
  const [step, ref] = useStep(BOARD_STEPS, 1700)
  const done = step >= 2
  const suggested = step >= 3
  const cardMoving = step === 1
  const pct = done ? 63 : 50

  const todo = [
    { t: '설문 문항 정리', chip: 'D-6', who: 'haeun' },
    { t: '참고 문헌 모으기', chip: '#14', who: 'seoyeon' },
  ]
  return (
    <Frame label="할 일 보드 예시 화면" className="omp-board" bare={bare}>
      <div className="omp-body" ref={ref}>
        {withSide && <Side active="board" />}
        <div className="omp-main">
          <div className="omp-main-head">
            <strong>할 일 보드</strong>
            <span className="omp-progress">
              <span className="omp-progress-track"><span style={{ width: `${pct}%` }} /></span>
              <b className="num">{pct}%</b>
            </span>
            <span className="omp-dday mono">D-9</span>
          </div>
          <div className="omp-lanes">
            <div className="omp-lane">
              <span className="omp-lane-h">할 일 <em className="num">{todo.length + (suggested ? 1 : 0)}</em></span>
              {suggested && (
                <div className="omp-card is-new">
                  <span>발표 자료 초안</span>
                  <span className="omp-row"><span className="omp-chip warn mono">D-2</span><span className="omp-chip accent">AI 제안</span><Avatar who="junho" size={18} /></span>
                </div>
              )}
              {todo.map((c) => (
                <div key={c.t} className="omp-card">
                  <span>{c.t}</span>
                  <span className="omp-row"><span className="omp-chip mono">{c.chip}</span><Avatar who={c.who} size={18} /></span>
                </div>
              ))}
            </div>
            <div className="omp-lane">
              <span className="omp-lane-h">진행 중 <em className="num">{done ? 1 : 2}</em></span>
              {!done && (
                <div className={`omp-card is-sel${cardMoving ? ' is-leaving' : ''}`}>
                  <span>로그인 화면 만들기</span>
                  <span className="omp-row"><span className="omp-chip bad">오늘 마감</span><Avatar who="minji" size={18} /></span>
                </div>
              )}
              <div className="omp-card">
                <span>회의록 정리</span>
                <span className="omp-row"><span className="omp-chip mono">#9</span><Avatar who="seoyeon" size={18} /></span>
              </div>
            </div>
            <div className="omp-lane">
              <span className="omp-lane-h">완료 <em className="num">{done ? 3 : 2}</em></span>
              {done && (
                <div className="omp-card is-new">
                  <span>로그인 화면 만들기</span>
                  <span className="omp-row"><span className="omp-chip good">완료</span><Avatar who="minji" size={18} /></span>
                </div>
              )}
              <div className="omp-card">
                <span>주제 정하기</span>
                <span className="omp-row"><span className="omp-chip good">완료</span></span>
              </div>
              <div className="omp-card">
                <span>역할 나누기</span>
                <span className="omp-row"><span className="omp-chip good">완료</span></span>
              </div>
            </div>
          </div>
          <div className={`omp-toast${step === 2 || step === 3 ? ' is-on' : ''}`} aria-hidden="true">
            <Icon name="check" size={14} /> 민지님이 ‘로그인 화면 만들기’를 끝냈어요
          </div>
        </div>
      </div>
    </Frame>
  )
}

/* ── 팀 대화 + AI 요약 ───────────────────────────────────── */

const CHAT = [
  { who: 'junho', text: '발표 목요일 3시 어때요?' },
  { who: 'haeun', text: '좋아요! 장소는 정문 스터디카페로 해요' },
  { who: 'minji', text: '디자인은 제가 맡을게요!' },
  { who: 'seoyeon', text: '설문은 학년 제한을 둘지 더 얘기해 봐요' },
]
export function ChatPreview({ withSide = false }) {
  const [step, ref] = useStep(CHAT.length + 4, 1300)
  const shown = Math.min(step + 1, CHAT.length)
  const ai = step - CHAT.length // 0 이상이면 요약 단계
  return (
    <Frame label="팀 대화와 AI 요약 예시 화면" className="omp-chat">
      <div className="omp-body" ref={ref}>
        {withSide && <Side active="chat" />}
        <div className="omp-main omp-chat-main">
          <div className="omp-main-head">
            <strong># 일반</strong>
            <span className="omp-muted">4명</span>
            <span className={`omp-ai-btn${ai >= 0 ? ' is-on' : ''}`}>AI 요약</span>
          </div>
          <div className="omp-msgs">
            {CHAT.slice(0, shown).map((m, i) => (
              <div key={i} className="omp-msg is-new">
                <Avatar who={m.who} size={24} />
                <span>
                  <strong>{PEOPLE[m.who].name}</strong>
                  <p>{m.text}</p>
                </span>
              </div>
            ))}
            {shown < CHAT.length && <span className="omp-typing">{PEOPLE[CHAT[shown].who].name}님이 입력 중<i /><i /><i /></span>}
          </div>
        </div>
        <aside className={`omp-summary${ai >= 0 ? ' is-on' : ''}`} aria-hidden={ai < 0}>
          <span className="omp-sum-h"><Icon name="sparkles" size={13} /> 지난 요약 이후 대화</span>
          <div className="omp-sum-g">
            <b>결정된 것 <em className="num">2</em></b>
            {ai >= 1 && <p className="is-new"><i className="omp-dot" />발표는 목요일 3시, 정문 스터디카페</p>}
            {ai >= 1 && <p className="is-new"><i className="omp-dot" />디자인은 민지가 맡기</p>}
          </div>
          <div className="omp-sum-g">
            <b>논의 중 <em className="num">1</em></b>
            {ai >= 2 && <p className="is-new"><i className="omp-dot hollow" />설문 대상에 학년 제한 둘지</p>}
          </div>
          <div className="omp-sum-g">
            <b>제안된 할 일</b>
            {ai >= 3 && (
              <p className="is-new omp-sum-task">
                <span>발표 자료 초안 · 준호</span>
                <span className="omp-chip accent">보드에 추가</span>
              </p>
            )}
          </div>
        </aside>
      </div>
    </Frame>
  )
}

/* ── 팀 클라우드 ──────────────────────────────────────────── */

export function CloudPreview() {
  const [step, ref] = useStep(5, 1500)
  const uploaded = step >= 2
  const files = [
    { ext: 'PPTX', fam: 'ppt', name: '중간발표_v3.pptx', meta: '버전 3 · 하은', size: '8.4MB' },
    { ext: 'PDF', fam: 'pdf', name: '참고논문_요약.pdf', meta: '서연', size: '1.2MB' },
    { ext: 'XLSX', fam: 'xls', name: '설문 응답 정리.xlsx', meta: '버전 2 · 준호', size: '340KB' },
  ]
  return (
    <Frame label="팀 클라우드 예시 화면" className="omp-cloud">
      <div className="omp-body" ref={ref}>
        <div className="omp-main">
          <div className="omp-main-head">
            <strong>팀 클라우드</strong>
            <span className="omp-crumb">발표 자료 <Icon name="chevron" size={12} /> 최종</span>
          </div>
          <div className="omp-files">
            {step >= 1 && (
              <div className={`omp-file${uploaded ? ' is-sel' : ''}`}>
                <span className="omp-ftype fam-doc mono">DOCX</span>
                <span className="grow">
                  <strong>기획서_최종.docx</strong>
                  {!uploaded ? (
                    <span className="omp-upload"><span /></span>
                  ) : (
                    <small>방금 · 민지</small>
                  )}
                </span>
                <small className="mono">2.1MB</small>
              </div>
            )}
            {files.map((f) => (
              <div key={f.name} className="omp-file">
                <span className={`omp-ftype fam-${f.fam} mono`}>{f.ext}</span>
                <span className="grow">
                  <strong>{f.name}</strong>
                  <small>{f.meta}</small>
                </span>
                <small className="mono">{f.size}</small>
              </div>
            ))}
          </div>
        </div>
        <aside className={`omp-brief${step >= 3 ? ' is-on' : ''}`}>
          <span className="omp-sum-h"><Icon name="sparkles" size={13} /> AI 세 줄 요약</span>
          <p>캠퍼스 스터디 메이트 앱의 목표와 주요 화면을 정리했어요.</p>
          <p>로그인·모집 글·채팅 세 단계로 개발 일정을 나눴어요.</p>
          <p>12월 둘째 주까지 MVP, 셋째 주에 발표를 준비해요.</p>
          <span className="omp-tags">
            <span className="omp-chip">#기획</span>
            <span className="omp-chip">#일정</span>
            <span className="omp-chip">#발표</span>
          </span>
        </aside>
      </div>
    </Frame>
  )
}

/* ── 회의실 ───────────────────────────────────────────────── */

const LINES = [
  ['minji', '화면 시안은 오늘 밤까지 올릴게요'],
  ['junho', '그럼 저는 API 연결부터 할게요'],
  ['haeun', '발표 순서는 기획, 시연, 질의응답으로'],
]
export function MeetingPreview() {
  const [step, ref] = useStep(6, 1500)
  const speaker = ['minji', 'junho', 'haeun', 'haeun', 'seoyeon', 'minji'][step]
  return (
    <Frame label="회의실 예시 화면" className="omp-meet">
      <div className="omp-body" ref={ref}>
        <div className="omp-main omp-meet-main">
          <div className="omp-main-head">
            <strong>주간 회의</strong>
            <span className="omp-rec"><i /> 녹음 중 · 동의 4/4</span>
            <span className="omp-muted mono">00:{String(12 + step).padStart(2, '0')}:08</span>
          </div>
          <div className="omp-tiles">
            {Object.keys(PEOPLE).map((k) => (
              <div key={k} className={`omp-tile${speaker === k ? ' is-speaking' : ''}`}>
                <Avatar who={k} size={42} />
                <span className="omp-tile-name">
                  {speaker === k ? <Icon name="mic" size={12} /> : null}
                  {PEOPLE[k].name}
                </span>
              </div>
            ))}
          </div>
          <div className="omp-toolbar" aria-hidden="true">
            <span><Icon name="mic" size={15} /></span>
            <span><Icon name="video" size={15} /></span>
            <span><Icon name="screen" size={15} /></span>
            <span className="is-rec"><Icon name="record" size={15} /></span>
            <span className="is-leave"><Icon name="leave" size={15} /></span>
          </div>
        </div>
        <aside className="omp-transcript">
          <span className="omp-sum-h"><Icon name="note" size={13} /> 음성 기록</span>
          {LINES.slice(0, Math.min(LINES.length, Math.max(1, step))).map(([who, t], i) => (
            <p key={i} className="is-new">
              <strong>{PEOPLE[who].name}</strong> {t}
            </p>
          ))}
          {step >= 4 && (
            <div className="omp-minutes is-new">
              <b>AI 회의록</b>
              <p><i className="omp-dot" />발표 순서 확정: 기획 → 시연 → 질의응답</p>
              <p><i className="omp-dot hollow" />할 일: 화면 시안(민지), API 연결(준호)</p>
            </div>
          )}
        </aside>
      </div>
    </Frame>
  )
}

/* ── 실시간 코딩 ──────────────────────────────────────────── */

const CODE = [
  [['k', 'export function '], ['f', 'joinStudy'], ['', '(user, study) {']],
  [['', '  '], ['k', 'if'], ['', ' (study.full) '], ['k', 'return'], ['', ' { ok: '], ['n', 'false'], ['', ' }']],
  [['', '  study.members.'], ['f', 'push'], ['', '(user.id)']],
]
const TYPING = "  notify(study.owner, '새 멤버가 들어왔어요')"
const CODE_STEPS = Math.ceil(TYPING.length / 3) + 8
export function CodePreview() {
  const [step, ref] = useStep(CODE_STEPS, 150)
  const n = Math.min(TYPING.length, step * 3)
  return (
    <Frame label="실시간 코딩 예시 화면" className="omp-code">
      <div className="omp-body" ref={ref}>
        <div className="omp-tree" aria-hidden="true">
          <span className="omp-muted">src</span>
          <span><Icon name="file" size={12} /> App.jsx</span>
          <span className="on"><Icon name="file" size={12} /> study.js</span>
          <span><Icon name="file" size={12} /> api.js</span>
          <span className="omp-branch"><Icon name="commit" size={12} /> feature/join</span>
        </div>
        <div className="omp-editor mono">
          {CODE.map((line, i) => (
            <div key={i} className="omp-line">
              <span className="omp-ln">{i + 1}</span>
              <span>{line.map(([c, t], j) => <span key={j} className={c ? `omp-tk-${c}` : undefined}>{t}</span>)}</span>
            </div>
          ))}
          <div className="omp-line is-live">
            <span className="omp-ln">4</span>
            <span>
              {TYPING.slice(0, n)}
              <span className="omp-caret tone-2"><em>준호</em></span>
            </span>
          </div>
          <div className="omp-line">
            <span className="omp-ln">5</span>
            <span>
              <span className="omp-tk-k">  return</span> {'{ ok: '}<span className="omp-tk-n">true</span>{' }'}
              <span className="omp-caret tone-1 is-idle"><em>민지</em></span>
            </span>
          </div>
          <div className="omp-line"><span className="omp-ln">6</span><span>{'}'}</span></div>
        </div>
      </div>
    </Frame>
  )
}

/* ── 데스크톱 앱 창 ───────────────────────────────────────── */

export function DesktopPreview() {
  const [step, ref] = useStep(4, 1800)
  return (
    <div className="omp-desk" ref={ref}>
      <div className="omp-desk-win">
        <div className="omp-desk-title" aria-hidden="true">
          <Icon name="menu" size={14} />
          <OrbitLogo variant="lockup" height={16} />
          <span className="grow" />
          <span className="omp-desk-ctl">
            <i>—</i><i>☐</i><i>✕</i>
          </span>
        </div>
        <BoardPreview withSide bare />
      </div>
      <SampleBadge />
      <div className={`omp-tray${step >= 2 ? ' is-on' : ''}`} aria-hidden="true">
        <span>Orbit 열기</span>
        <hr />
        <span className="is-check"><Icon name="check" size={12} /> 윈도우 시작할 때 켜기</span>
        <hr />
        <span>종료</span>
      </div>
      <div className="omp-taskbar" aria-hidden="true">
        <span className={`omp-tray-ic${step >= 2 ? ' is-on' : ''}`}><OrbitLogo variant="appIcon" height={16} /></span>
        <span className="mono">오후 3:12</span>
      </div>
    </div>
  )
}
