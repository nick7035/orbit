import { useState } from 'react'
import Icon from '../../components/Icon.jsx'
import MarketingLayout, { CtaBand, PageHead } from './MarketingLayout.jsx'
import { BoardPreview, ChatPreview, CloudPreview, CodePreview, MeetingPreview } from './Previews.jsx'
import { EVERYWHERE, FEATURES, USE_CASES } from './content.js'

const PREVIEW = {
  board: <BoardPreview />,
  chat: <ChatPreview />,
  cloud: <CloudPreview />,
  code: <CodePreview />,
  meeting: <MeetingPreview />,
}

function Checks({ items }) {
  return (
    <ul className="om-checks">
      {items.map((p) => (
        <li key={p}><Icon name="check" size={16} />{p}</li>
      ))}
    </ul>
  )
}

/* ── /features ───────────────────────────────────────────── */

export function FeaturesPage() {
  const withPreview = FEATURES.filter((f) => PREVIEW[f.key])
  const rest = FEATURES.filter((f) => !PREVIEW[f.key])
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Features" title="팀플에 필요한 화면이 처음부터 준비돼 있어요">
          팀을 만들면 아래 메뉴가 왼쪽에 생겨요. 팀장은 쓰지 않는 메뉴를 끄고 순서를 바꿀 수 있어요.
        </PageHead>

        <div className="om-grid cols-4">
          {FEATURES.map((f) => (
            <a key={f.key} href={`#${f.key}`} className="om-tile">
              <span className="om-ic"><Icon name={f.icon} size={18} /></span>
              <h3>{f.name}</h3>
              <p>{f.title}</p>
            </a>
          ))}
        </div>

        {withPreview.map((f, i) => (
          <section key={f.key} id={f.key} className={`om-feature om-case${i % 2 ? ' is-flip' : ''}`}>
            <div className="om-feature-text">
              <span className="om-eyebrow">{f.name}</span>
              <h2 className="om-h2">{f.title}</h2>
              <p className="om-lead">{f.desc}</p>
              <Checks items={f.points} />
            </div>
            {PREVIEW[f.key]}
          </section>
        ))}

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">And more</span>
            <h2 className="om-h2">일정과 기록까지</h2>
          </div>
          <div className="om-grid">
            {rest.map((f) => (
              <div key={f.key} id={f.key} className="om-tile om-case">
                <span className="om-ic"><Icon name={f.icon} size={18} /></span>
                <h3>{f.name}</h3>
                <p>{f.desc}</p>
                <div className="om-chips">
                  {f.points.map((p) => <span key={p} className="om-chip">{p}</span>)}
                </div>
              </div>
            ))}
          </div>
        </section>

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">Everywhere</span>
            <h2 className="om-h2">모든 팀 화면에 함께 있는 것</h2>
          </div>
          <div className="om-grid">
            {EVERYWHERE.map((e) => (
              <div key={e.name} className="om-tile">
                <span className="om-ic"><Icon name={e.icon} size={18} /></span>
                <h3>{e.name}</h3>
                <p>{e.desc}</p>
              </div>
            ))}
          </div>
        </section>
      </div>
      <CtaBand />
    </MarketingLayout>
  )
}

/* ── /ai ─────────────────────────────────────────────────── */

const AI_TABS = [
  {
    key: 'chat',
    label: '대화 요약',
    title: '밀린 대화를 결정·논의·요청으로',
    text: '채팅방 위 [AI 요약]을 누르면 지난 요약 이후 대화만 읽고 결정된 것, 논의 중, 요청된 것으로 나눠요. 찾아낸 할 일은 [보드에 추가]를 눌러야 보드 첫 칸에 카드가 생겨요.',
    preview: <ChatPreview />,
  },
  {
    key: 'cloud',
    label: '자료 요약',
    title: '올린 문서에 세 줄 요약과 태그',
    text: 'PDF, Word, PowerPoint, Excel, 한글(hwpx), 글 파일을 올리면 몇 초 뒤 미리보기 옆에 요약과 태그가 붙어요. 태그를 누르면 같은 주제 자료만 모아 봐요. 팀장은 팀 설정에서 끌 수 있어요.',
    preview: <CloudPreview />,
  },
  {
    key: 'meeting',
    label: 'AI 회의록',
    title: '녹음한 회의를 글과 회의록으로',
    text: '회의 주최자가 녹음하면 동의한 사람의 마이크만 녹음해요. 음성을 글로 바꾸고, 그 글로 결정 사항과 할 일을 정리한 회의록을 만들어요.',
    preview: <MeetingPreview />,
  },
  {
    key: 'assistant',
    label: 'AI 비서',
    title: '“다음 주 화요일 3시에 회의 잡아 줘”',
    text: '팀 화면 오른쪽 아래 AI 비서에게 회의 예약, 캘린더 일정 넣기·지우기, 일정과 할 일 질문을 할 수 있어요. 실제로 바꾸기 전에 확인 카드를 보여 주고, 눌러야 실행돼요. 여행 팀에서는 AI 추천으로 가 볼 곳을 물어봐요.',
    preview: <AssistantMock />,
  },
]

function AssistantMock() {
  return (
    <figure className="omp" aria-label="AI 비서 예시 화면">
      <div className="omp-bar" aria-hidden="true"><i /><i /><i /><span className="omp-url">orbit</span></div>
      <div className="omp-body" style={{ minHeight: 320 }}>
        <div className="omp-main" style={{ background: 'var(--surface)', gap: 14 }}>
          <div className="omp-main-head"><strong>AI 비서 · 캡스톤 3조</strong></div>
          <div className="omp-msg" style={{ alignSelf: 'flex-end' }}>
            <span className="omp-chip" style={{ minHeight: 30, fontSize: 13, padding: '0 12px', borderRadius: 12 }}>다음 주 화요일 3시에 회의 잡아 줘</span>
          </div>
          <div className="omp-msg om-rise d2" style={{ flexDirection: 'column', gap: 8 }}>
            <p style={{ margin: 0, fontSize: 13 }}>이렇게 예약할까요?</p>
            <div className="omp-card" style={{ width: 280 }}>
              <span className="omp-row" style={{ gap: 8 }}><Icon name="video" size={14} /> 회의 예약</span>
              <span className="omp-muted" style={{ fontWeight: 500 }}>12월 15일(화) 오후 3:00 · 회의실</span>
              <span className="omp-row" style={{ gap: 6 }}>
                <span className="omp-chip accent" style={{ minHeight: 24, padding: '0 10px' }}>예약하기</span>
                <span className="omp-chip" style={{ minHeight: 24, padding: '0 10px' }}>취소</span>
              </span>
            </div>
          </div>
          <p className="omp-muted" style={{ marginTop: 'auto', fontSize: 11.5 }}>
            질문과 일정 정보는 AI 서비스(Claude)로 보내져 답을 만들어요.
          </p>
        </div>
      </div>
      <span className="omp-sample">예시 화면</span>
    </figure>
  )
}

export function AiPage() {
  const [tab, setTab] = useState(AI_TABS[0].key)
  const cur = AI_TABS.find((t) => t.key === tab)
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Orbit AI" title="AI 는 제안하고, 결정은 팀이 해요">
          요약하고, 정리하고, 제안까지. 하지만 할 일을 만들거나 일정을 바꾸는 건 팀원이 확인 버튼을 누를 때만이에요.
        </PageHead>

        <div className="om-tabs-wrap">
          <div className="om-tabs" role="tablist" aria-label="Orbit AI 기능">
            {AI_TABS.map((t) => (
              <button
                key={t.key}
                type="button"
                role="tab"
                aria-selected={tab === t.key}
                className={`om-tab${tab === t.key ? ' is-on' : ''}`}
                onClick={() => setTab(t.key)}
              >
                {t.label}
              </button>
            ))}
          </div>
          <div className="om-tab-panel" role="tabpanel" key={cur.key}>
            <div className="om-rise">
              <h3>{cur.title}</h3>
              <p>{cur.text}</p>
            </div>
            <div className="om-rise d1">{cur.preview}</div>
          </div>
        </div>

        <section className="om-sec">
          <div className="om-sec-head">
            <span className="om-eyebrow">Principles</span>
            <h2 className="om-h2">AI 를 쓰는 원칙</h2>
          </div>
          <div className="om-grid">
            <div className="om-tile">
              <span className="om-ic"><Icon name="check" size={18} /></span>
              <h3>사람이 확인해요</h3>
              <p>할 일 카드, 일정, 회의 예약은 확인 버튼을 눌러야 만들어져요. AI 가 혼자 바꾸지 않아요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="sliders" size={18} /></span>
              <h3>팀장이 끌 수 있어요</h3>
              <p>팀 설정의 AI 기능에서 자료 자동 요약을 끄면 팀 클라우드 파일 내용이 AI 로 나가지 않아요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="mic" size={18} /></span>
              <h3>동의한 목소리만 녹음해요</h3>
              <p>녹음에 동의한 사람의 마이크만 녹음해요. 글로 바꿀 때 음성을 외부 음성 변환 서비스(Groq)로 보낸다고 미리 알려 드려요.</p>
            </div>
          </div>
        </section>
      </div>
      <CtaBand title="팀 대화에서 AI 요약을 눌러 보세요" />
    </MarketingLayout>
  )
}

/* ── /use-cases ──────────────────────────────────────────── */

export function UseCasesPage() {
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Use cases" title="팀마다 다른 프로젝트, 템플릿 하나로 시작">
          새 팀을 만들 때 고르는 템플릿에 따라 보드 칸과 메뉴가 준비돼요. 만든 뒤에도 팀 설정에서 메뉴를 켜고 끌 수 있어요.
        </PageHead>

        <div className="om-grid cols-4">
          {USE_CASES.map((u) => (
            <a key={u.key} href={`#${u.key}`} className="om-tile">
              <span className="om-ic"><Icon name={u.icon} size={18} /></span>
              <h3>{u.name}</h3>
              <p>{u.short}</p>
            </a>
          ))}
        </div>

        {USE_CASES.map((u, i) => (
          <section key={u.key} id={u.key} className={`om-feature om-case${i % 2 ? ' is-flip' : ''}`}>
            <div className="om-feature-text">
              <span className="om-eyebrow">{u.name}</span>
              <h2 className="om-h2">{u.short}</h2>
              <p className="om-lead">{u.desc}</p>
              <Checks items={u.points} />
              <div className="om-case-menus">
                {u.menus.map((m) => <span key={m} className="om-chip">{m}</span>)}
              </div>
            </div>
            {u.key === 'dev' ? <CodePreview /> : u.key === 'travel' ? <TripMock /> : u.key === 'blank' ? <MenuMock /> : <BoardPreview />}
          </section>
        ))}
      </div>
      <CtaBand title="우리 팀에 맞는 템플릿을 골라 보세요" />
    </MarketingLayout>
  )
}

function TripMock() {
  const days = [
    ['1일 차', [['10:00', '강릉역 도착'], ['12:00', '초당 순두부 점심'], ['15:00', '안목 해변 카페거리']]],
    ['2일 차', [['09:30', '오죽헌'], ['13:00', '중앙시장'], ['17:00', '숙소 체크아웃']]],
  ]
  return (
    <figure className="omp" aria-label="여행 일정 예시 화면">
      <div className="omp-bar" aria-hidden="true"><i /><i /><i /><span className="omp-url">orbit</span></div>
      <div className="omp-body" style={{ minHeight: 300 }}>
        <div className="omp-main" style={{ background: 'var(--surface)' }}>
          <div className="omp-main-head"><strong>여행 일정 · 강릉 1박 2일</strong><span className="omp-chip good" style={{ marginLeft: 'auto' }}>경비 248,000원</span></div>
          <div className="omp-lanes" style={{ gridTemplateColumns: '1fr 1fr' }}>
            {days.map(([d, items]) => (
              <div key={d} className="omp-lane">
                <span className="omp-lane-h">{d}</span>
                {items.map(([t, n]) => (
                  <div key={t} className="omp-card" style={{ flexDirection: 'row', alignItems: 'center', gap: 10 }}>
                    <span className="mono omp-muted">{t}</span><span>{n}</span>
                  </div>
                ))}
              </div>
            ))}
          </div>
        </div>
      </div>
      <span className="omp-sample">예시 화면</span>
    </figure>
  )
}

function MenuMock() {
  const rows = [
    ['board', '할 일 보드', true, true],
    ['chat', '팀 대화', true, true],
    ['cloud', '팀 클라우드', true, true],
    ['calendar', '캘린더', true, false],
    ['code', '실시간 코딩', false, false],
    ['video', '회의실', true, false],
    ['note', '주간 리포트', false, false],
    ['chart', '기여도', true, false],
  ]
  return (
    <figure className="omp" aria-label="팀 메뉴 설정 예시 화면">
      <div className="omp-bar" aria-hidden="true"><i /><i /><i /><span className="omp-url">orbit</span></div>
      <div className="omp-body" style={{ minHeight: 300 }}>
        <div className="omp-main" style={{ background: 'var(--surface)' }}>
          <div className="omp-main-head"><strong>팀 설정 · 메뉴</strong></div>
          <div className="omp-files">
            {rows.map(([ic, name, on, fixed]) => (
              <div key={name} className="omp-file" style={{ padding: '8px 6px' }}>
                <Icon name="grip" size={13} />
                <Icon name={ic} size={14} />
                <span className="grow">{name}</span>
                {fixed ? <span className="omp-chip">고정</span> : null}
                <span className={`om-switch${on ? ' is-on' : ''}`} aria-hidden="true"><i /></span>
              </div>
            ))}
          </div>
        </div>
      </div>
      <span className="omp-sample">예시 화면</span>
    </figure>
  )
}

/* ── /marketplace ────────────────────────────────────────── */

const MARKET_STEPS = [
  ['search', '찾기', '분야별로 팀·개인 전문가의 서비스와 포트폴리오를 둘러봐요.'],
  ['edit', '의뢰하기', '4단계로 의뢰를 올리고, 받은 견적을 비교해 골라요.'],
  ['chat', '대화하기', '메시지로 견적과 일정을 맞춰요.'],
  ['lock', '안전결제', '결제 금액은 보관해 두었다가 단계를 확정할 때마다 지급돼요.'],
]

export function MarketplacePage() {
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <PageHead eyebrow="Marketplace" title="외주 마켓: 팀의 실력을 일로">
          프로젝트를 해 본 팀은 서비스를 올려 외주를 받고, 필요한 사람은 의뢰를 올려 맞는 팀을 찾아요.
        </PageHead>
        <div className="om-hero-actions">
          <a className="btn btn-primary om-btn-lg" href="/market" target="_blank" rel="noopener">마켓 둘러보기</a>
          <a className="btn btn-surface om-btn-lg" href="/market/requests/new" target="_blank" rel="noopener">일 맡기기</a>
        </div>

        <ol className="om-steps" style={{ gridTemplateColumns: 'repeat(4, minmax(0, 1fr))' }}>
          {MARKET_STEPS.map(([ic, t, d], i) => (
            <li key={t}>
              <span className="om-step-no">STEP {i + 1}</span>
              <span className="om-ic"><Icon name={ic} size={18} /></span>
              <h3>{t}</h3>
              <p>{d}</p>
            </li>
          ))}
        </ol>

        <section className="om-sec">
          <div className="om-grid cols-2">
            <div className="om-tile">
              <span className="om-ic"><Icon name="flag" size={18} /></span>
              <h3>단계별 지급</h3>
              <p>일을 몇 단계로 나누고, 의뢰한 사람이 단계를 확정할 때마다 그 금액이 지급돼요. 진행 상황은 외주 진행 화면에서 함께 봐요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="restore" size={18} /></span>
              <h3>분명한 취소 규칙</h3>
              <p>작업물을 보내기 전에는 바로 취소하고 전액 환불돼요. 작업물을 보낸 뒤에는 이유를 적어 취소를 요청하고, 상대가 수락하거나 24시간 동안 답이 없으면 취소돼요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="sparkles" size={18} /></span>
              <h3>AI 참고 초안</h3>
              <p>의뢰 내용 요약 같은 AI 결과는 ‘참고용 초안’이라고 표시돼요. 결정은 사람이 해요.</p>
            </div>
            <div className="om-tile">
              <span className="om-ic"><Icon name="chart" size={18} /></span>
              <h3>수익과 출금</h3>
              <p>단계를 확정받으면 수수료를 뺀 몫이 쌓이고, 판매한 팀은 “번 돈” 메뉴에서 확인하고 출금을 신청해요.</p>
            </div>
          </div>
        </section>
      </div>
      <CtaBand title="우리 팀 서비스를 올려 보세요" text="팀 프로필과 포트폴리오를 만들고 서비스를 등록하면 의뢰를 받을 수 있어요." />
    </MarketingLayout>
  )
}
