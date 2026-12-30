import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import MarketingLayout, { CtaBand, PageHead } from './MarketingLayout.jsx'
import { FAQ, NEWS } from './content.js'
import { fetchDesktopRelease } from './desktopRelease.js'

/* ── /whats-new ──────────────────────────────────────────── */

export function WhatsNewPage() {
  const days = useMemo(() => {
    const map = new Map()
    for (const n of NEWS) {
      if (!map.has(n.date)) map.set(n.date, [])
      map.get(n.date).push(n)
    }
    return [...map.entries()]
  }, [])
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="What's new" title="새로운 소식">
          Orbit 에 새로 생기거나 바뀐 것을 모았어요. 팀원 피드백을 받아 계속 고치고 있어요.
        </PageHead>
        <div className="om-news">
          {days.map(([date, items]) => (
            <section key={date} className="om-news-day">
              <time className="om-news-date" dateTime={date}>{date.replaceAll('-', '. ')}.</time>
              <div className="om-news-items">
                {items.map((n) => (
                  <article key={n.title} className="om-news-item">
                    <span className="om-chip">{n.tag}</span>
                    <h3>{n.title}</h3>
                    <p>{n.body}</p>
                  </article>
                ))}
              </div>
            </section>
          ))}
        </div>
      </div>
      <CtaBand />
    </MarketingLayout>
  )
}

/* ── /status ─────────────────────────────────────────────── */

const WAIT = { state: 'wait', text: '확인 중…' }

/** /api/health(로그인 없이 열리는 상태 확인 API)와 설치 파일 목록으로 지금 상태를 보여 줘요 */
export function StatusPage() {
  const [api, setApi] = useState(WAIT)
  const [db, setDb] = useState(WAIT)
  const [desk, setDesk] = useState(WAIT)
  const [checkedAt, setCheckedAt] = useState(null)
  const [busy, setBusy] = useState(false)

  const check = useCallback(async () => {
    setBusy(true)
    const started = performance.now()
    try {
      const res = await fetch('/api/health', { cache: 'no-store' })
      const ms = Math.round(performance.now() - started)
      const body = await res.json().catch(() => null)
      if (!res.ok || !body?.success) throw new Error()
      setApi({ state: 'ok', text: `정상 · 응답 ${ms}ms` })
      setDb(body.data?.ok ? { state: 'ok', text: '정상' } : { state: 'bad', text: '연결 안 됨' })
    } catch {
      setApi({ state: 'bad', text: '응답 없음' })
      setDb({ state: 'bad', text: '확인할 수 없음 (API 서버가 응답하지 않아요)' })
    }
    const data = await fetchDesktopRelease()
    setDesk(data.files.length ? { state: 'ok', text: `버전 ${data.version} 받을 수 있음` } : { state: 'none', text: '이 서버에 설치 파일이 없음' })
    setCheckedAt(new Date())
    setBusy(false)
  }, [])

  useEffect(() => {
    check()
    const t = setInterval(check, 30000)
    return () => clearInterval(t)
  }, [check])

  const overall = api.state === 'wait' ? 'wait' : api.state === 'ok' && db.state === 'ok' ? 'ok' : 'bad'
  const rows = [
    { icon: 'grid', name: '웹 화면', note: '이 페이지를 보여 주는 서버', s: { state: 'ok', text: '정상' } },
    { icon: 'settings', name: 'API 서버', note: '로그인, 팀, 할 일, 대화 등 모든 기능', s: api },
    { icon: 'folder', name: '데이터베이스', note: 'API 서버와 DB 연결', s: db },
    { icon: 'download', name: '데스크톱 설치 파일', note: '다운로드 페이지의 Windows 앱', s: desk },
  ]

  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Status" title="서비스 상태">
          지금 접속한 Orbit 서버가 잘 동작하는지 실제로 확인한 결과예요. 30초마다 다시 확인해요.
        </PageHead>
        <div className="om-status">
          <div className="om-status-sum" role="status" aria-live="polite">
            <span className={`om-dot ${overall}`} />
            <strong>
              {overall === 'wait' ? '확인하고 있어요' : overall === 'ok' ? '모든 기능이 정상이에요' : '일부 기능에 문제가 있어요'}
            </strong>
            {checkedAt && (
              <span className="muted">
                마지막 확인 <time className="num">{checkedAt.toLocaleTimeString('ko-KR')}</time>
              </span>
            )}
          </div>
          <div className="om-status-list">
            {rows.map((r) => (
              <div key={r.name} className="om-status-row">
                <span className="om-ic"><Icon name={r.icon} size={16} /></span>
                <div>
                  <strong>{r.name}</strong>
                  <small>{r.note}</small>
                </div>
                <span className={`om-chip ${r.s.state === 'ok' ? 'good' : r.s.state === 'bad' ? 'bad' : ''}`}>{r.s.text}</span>
              </div>
            ))}
          </div>
          <div className="om-status-actions">
            <button type="button" className="btn btn-surface btn-sm" onClick={check} disabled={busy}>
              <Icon name="refresh" size={14} /> 다시 확인
            </button>
          </div>
          <p className="muted small" style={{ marginTop: 20 }}>
            AI 요약·회의록은 따로 켜는 AI 서버가 맡아서 이 화면에서는 확인하지 않아요. AI 서버가 꺼져 있으면 해당 기능에서 “AI 서버가 꺼져 있어요”라고 알려 줘요.
          </p>
        </div>
      </div>
    </MarketingLayout>
  )
}

/* ── /security ───────────────────────────────────────────── */

const SECURITY = [
  {
    icon: 'lock',
    title: '계정과 로그인',
    items: [
      '비밀번호는 원문이 아니라 BCrypt 로 바꾼 값만 저장해요.',
      '로그인하면 기한이 있는 출입증(JWT)을 받고, 기한이 지나면 다시 로그인해요.',
      '비밀번호를 잊으면 이메일로 받은 인증 번호로만 새로 정할 수 있어요.',
      'GitHub · 카카오 계정으로도 가입하고 로그인할 수 있어요.',
    ],
  },
  {
    icon: 'users',
    title: '팀 안의 권한',
    items: [
      '팀 내용(대화, 파일, 회의 기록 등)은 그 팀원만 볼 수 있어요.',
      '팀 주소로 들어온 사람은 가입 신청만 하고, 팀장·관리자가 승인해야 들어와요.',
      '팀장 · 관리자 · 팀원으로 권한이 나뉘고, 팀 전체에 영향을 주는 설정은 팀장·관리자만 바꿔요.',
      '파일 미리보기·다운로드 주소는 10분 동안만 쓸 수 있게 서명해서 만들어요.',
    ],
  },
  {
    icon: 'sparkles',
    title: 'AI 와 데이터',
    items: [
      'AI 요약, AI 비서, 회의록을 만들 때 필요한 내용만 AI 서비스(Claude)로 보내요.',
      '팀장은 팀 설정의 AI 기능에서 팀 클라우드 자료 자동 요약을 끌 수 있어요.',
      'AI 는 할 일·일정을 직접 바꾸지 않고, 팀원이 확인 버튼을 눌러야 반영돼요.',
    ],
  },
  {
    icon: 'mic',
    title: '회의 녹음',
    items: [
      '녹음은 회의 주최자만 시작할 수 있고, 녹음에 동의한 사람의 마이크만 녹음해요.',
      '음성을 글로 바꾸기 위해 외부 음성 변환 서비스(Groq)로 보내요. Orbit 에 저장한 음성 파일은 글로 바꾼 뒤 바로 지워요.',
      '음성 기록은 그 팀원만 회의 내역에서 볼 수 있어요.',
    ],
  },
  {
    icon: 'grid',
    title: '데스크톱 앱',
    items: [
      '앱 창에는 정해진 Orbit 서버(orbitstation.co.kr)의 화면만 띄우고, 바깥 링크는 브라우저로 열어요.',
      '터미널은 사용자가 허락한 경우에만 열리고, 메뉴의 [터미널 허용 취소]로 언제든 거둘 수 있어요.',
      '화면 공유는 공유할 화면이나 창을 매번 직접 골라야 시작돼요.',
    ],
  },
]

export function SecurityPage() {
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Security & privacy" title="보안 · 개인정보">
          Orbit 이 실제로 어떻게 동작하는지 그대로 적었어요. 팀의 대화와 자료는 팀 안에서만 보여요.
        </PageHead>
        <div className="om-sec-list">
          {SECURITY.map((s) => (
            <section key={s.title} className="om-sec-item">
              <span className="om-ic"><Icon name={s.icon} size={18} /></span>
              <div>
                <h3>{s.title}</h3>
                <ul>
                  {s.items.map((it) => <li key={it}>{it}</li>)}
                </ul>
              </div>
            </section>
          ))}
        </div>
        <p className="muted small" style={{ maxWidth: 900, margin: '20px auto 0' }}>
          서버를 직접 운영하는 경우 파일과 데이터는 그 서버의 디스크와 데이터베이스에 저장돼요. 궁금한 점은 <Link to="/help">도움말 센터</Link>를 확인해 주세요.
        </p>
      </div>
    </MarketingLayout>
  )
}

/* ── /help ───────────────────────────────────────────────── */

export function HelpPage() {
  const [q, setQ] = useState('')
  const groups = useMemo(() => {
    const k = q.trim().toLowerCase()
    if (!k) return FAQ
    return FAQ.map((g) => ({ ...g, items: g.items.filter(([a, b]) => `${a} ${b}`.toLowerCase().includes(k)) })).filter((g) => g.items.length)
  }, [q])

  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Help center" title="무엇을 도와드릴까요?" />
        <div className="om-help-search">
          <Icon name="search" size={17} />
          <label className="sr-only" htmlFor="om-help-q">질문 찾기</label>
          <input id="om-help-q" placeholder="도움말 검색" value={q} onChange={(e) => setQ(e.target.value)} />
        </div>
        <div className="om-faq">
          {groups.length === 0 && <p className="muted" style={{ textAlign: 'center' }}>찾는 질문이 없어요. 다른 낱말로 찾아보세요.</p>}
          {groups.map((g) => (
            <section key={g.group} className="om-faq-group">
              <h2>{g.group}</h2>
              <div className="om-faq-list">
                {g.items.map(([question, answer]) => (
                  <details key={question} open={!!q.trim()}>
                    <summary>{question}<Icon name="chevron" size={15} /></summary>
                    <p>{answer}</p>
                  </details>
                ))}
              </div>
            </section>
          ))}
        </div>
      </div>
      <CtaBand title="직접 써 보는 게 제일 빨라요" />
    </MarketingLayout>
  )
}
