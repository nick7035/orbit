import { useEffect, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import Icon from '../../components/Icon.jsx'
import { IN_PLAN_KEYS, isFixedMenu, menuDefsFor, sidebarMenus } from '../../teamMenus.js'
import useSlugCheck from '../join/useSlugCheck.js'
import TeamAddress from './TeamAddress.jsx'
import ColumnFlow from './ColumnFlow.jsx'
import InviteJoinStrip from './InviteJoinStrip.jsx'
import { tripDatesError } from '../trip/tripCodes.js'
import './team-pages.css'

/**
 * 새 팀 만들기 (/teams/new)
 *  1단계: 템플릿 고르기
 *  2단계: 팀 정보 입력 → 만들기
 *  3단계: 완료 및 보드/초대 바로가기
 * 단계는 주소에 남겨요 (?template=코드, ?done=1). 그래서 브라우저 뒤로 가기를 눌러도 앞 단계로 돌아가요
 */
export default function TeamCreatePage() {
  const user = useLoginUser()
  const navigate = useNavigate()
  const location = useLocation()
  const [params] = useSearchParams()
  const [templates, setTemplates] = useState([])
  const template = templates.find((t) => t.code === params.get('template')) ?? null
  const [menusFor, setMenusFor] = useState(null) // 메뉴를 처음 값으로 채워 둔 템플릿
  const [form, setForm] = useState({ name: '', projectName: '', intro: '', finalDeadline: '', destination: '', startDate: '', endDate: '' })
  const [menus, setMenus] = useState([]) // 켤 사이드바 메뉴 키
  const [slug, setSlug] = useState('') // 비워 두면 서버가 랜덤 주소를 만들어요
  const slugCheck = useSlugCheck(slug)
  const [result, setResult] = useState(null)
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const [tripWarning, setTripWarning] = useState('')

  useEffect(() => {
    api('/api/templates').then(setTemplates).catch((e) => setError(e.message))
  }, [])

  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>새 팀 만들기</h2>
          <p className="muted">팀을 만든 사람이 팀장이 돼요. 먼저 로그인해 주세요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent('/teams/new')}`}>
            로그인
          </Link>
        </section>
      </main>
    )
  }

  // 템플릿을 고르면 (새로 고침으로 바로 2단계에 와도) 그 템플릿의 기본 메뉴로 채워요
  if (template && menusFor !== template.code) {
    setMenusFor(template.code)
    setMenus(defaultMenusOf(template))
  }

  const step = result && params.has('done') ? 3 : template ? 2 : 1
  const isDev = result?.team.template === 'DEV'
  const starters = templates.find((t) => t.code === result?.team.template)?.starterCards?.length ?? 0
  const change = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  const isTravel = template?.code === 'TRAVEL'
  // 여행지는 여행 이름에서 짐작하지 않아요. 팀을 만든 뒤 팀 설정 → 여행 정보에서 골라요
  const changeName = (e) => setForm((f) => ({ ...f, name: e.target.value }))
  const datesBad = isTravel ? tripDatesError(form.startDate, form.endDate) : ''

  const toggleMenu = (key) => setMenus((prev) => (prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key]))

  // 여행 팀은 여행 계획 하나에 지도·경비·준비물이 다 들어 있어서, 사이드바에 나오는 메뉴만 골라요 (여행 계획은 꼭 있어요)
  const choices = template ? menuDefsFor(template.code).filter((m) => !isTravel || !IN_PLAN_KEYS.includes(m.key)) : []
  const isLocked = (key) => isFixedMenu(key) || (isTravel && key === 'itinerary')

  const pick = (t) => {
    setError('')
    navigate(`/teams/new?template=${encodeURIComponent(t.code)}`, { state: { picked: true } })
  }

  // 템플릿 선택으로 돌아가기 (적던 팀 정보는 그대로). 여기서 골라 들어왔으면 뒤로 가기와 똑같이 움직여요
  const backToTemplates = () => {
    setError('')
    if (location.state?.picked) navigate(-1)
    else navigate('/teams/new', { replace: true })
  }

  const submit = (e) => {
    e.preventDefault()
    setSaving(true)
    setError('')
    setTripWarning('')
    const { destination, startDate, endDate, ...teamForm } = form
    // 여행 팀: 최종 마감일 = 돌아오는 날 (하루 여행이면 출발하는 날)
    const finalDeadline = isTravel ? (endDate || startDate || null) : (form.finalDeadline || null)
    api('/api/teams', {
      method: 'POST',
      body: JSON.stringify({
        template: template.code,
        ...teamForm,
        finalDeadline,
        menus: menuDefsFor(template.code).filter((m) => menus.includes(m.key)).map((m) => m.key),
        slug: slug.trim() || undefined,
      }),
    })
      .then(async (res) => {
        // 여행 팀이면 여행지·날짜를 여행 정보에 바로 저장해요. 실패해도 팀은 만들어졌으니 안내만 해요
        if (isTravel && (destination.trim() || startDate)) {
          try {
            await api(`/api/teams/${res.team.id}/trip`, {
              method: 'PUT',
              body: JSON.stringify({
                destination: destination.trim(),
                regionCode: null,
                startDate: startDate || null,
                endDate: endDate || startDate || null,
                budget: 0,
              }),
            })
          } catch (err) {
            setTripWarning(`여행지·날짜를 저장하지 못했어요 (${err.message}). 여행 정보에서 다시 정해 주세요.`)
          }
        }
        setResult(res)
        // 만든 뒤 뒤로 가기를 누르면 다 쓴 입력 칸이 아니라 템플릿 선택이 나와요
        clearForm()
        navigate('/teams/new?done=1', { replace: true })
        notifyTeamsChanged()
      })
      .catch((err) => setError(err.fields?.[0]?.reason || err.message))
      .finally(() => setSaving(false))
  }

  const clearForm = () => {
    setMenusFor(null)
    setForm({ name: '', projectName: '', intro: '', finalDeadline: '', destination: '', startDate: '', endDate: '' })
    setSlug('')
  }

  const restart = () => {
    setResult(null)
    navigate('/teams/new')
  }

  return (
    <main className="page wide tp">
      <header className="tp-head">
        <div>
          {step === 2 ? (
            <button type="button" className="tp-back" onClick={backToTemplates}>
              <Icon name="arrowLeft" size={14} /> 템플릿 선택
            </button>
          ) : (
            <Link to="/teams" className="tp-back">
              <Icon name="arrowLeft" size={14} /> 내 팀 관리
            </Link>
          )}
          <h1>새 팀 만들기</h1>
          <p className="muted">프로젝트 성격에 맞는 템플릿을 고르면 보드 칸과 팀 공간이 자동으로 준비돼요.</p>
        </div>

        <ol className="tp-steps" aria-label="진행 단계">
          {['템플릿 선택', '팀 정보', '완료'].map((label, i) => (
            <li key={label} className={step === i + 1 ? 'is-current' : step > i + 1 ? 'is-done' : ''}>
              <span className="tp-step-num num">{step > i + 1 ? <Icon name="check" size={12} filled /> : i + 1}</span>
              {label}
            </li>
          ))}
        </ol>
      </header>

      {error && <p className="error-banner" style={{ marginBottom: 16 }}>{error}</p>}

      {/* 1단계: 템플릿 고르기 */}
      {step === 1 && (
        <section className="tp-template-grid">
          {templates.map((t) => (
            <article key={t.code} className="sheet tp-template">
              <div className="tp-template-top">
                <h2>{t.name}</h2>
                <span className="pill">{t.code === 'TRAVEL' ? '국내 여행' : `${t.columns.length}개 칸`}</span>
              </div>
              <p className="tp-template-desc">{t.description}</p>
              {t.code === 'TRAVEL' ? (
                <div className="tp-template-cols">
                  <span className="tp-label">함께 준비되는 기능</span>
                  <div className="tp-preview-menus">
                    {menuDefsFor('TRAVEL').filter((m) => (t.defaultMenus ?? []).includes(m.key)).map((m) => (
                      <span key={m.key} className="tp-chip">{m.label}</span>
                    ))}
                  </div>
                </div>
              ) : (
                <div className="tp-template-cols">
                  <span className="tp-label">기본 할 일 보드 구성</span>
                  <ColumnFlow columns={t.columns} />
                  <TemplateExtras template={t} />
                </div>
              )}
              <button type="button" className="btn tp-btn" onClick={() => pick(t)}>
                이 템플릿으로 시작 <Icon name="arrowRight" size={15} />
              </button>
            </article>
          ))}
        </section>
      )}

      {/* 2단계: 팀 정보 (여행은 스크롤 없이 한 화면에: 여행 정보 → 팀 주소 → 메뉴 → 만들기) */}
      {step === 2 && (
        <div className={`tp-layout${isTravel ? ' is-travel' : ''}`}>
          <form className="sheet" onSubmit={submit}>
            <div className="tp-picked">
              <div>
                <span className="tp-label">선택한 템플릿</span>
                <strong>{template.name}</strong>
              </div>
              <button type="button" className="btn btn-secondary btn-sm" onClick={backToTemplates}>
                변경
              </button>
            </div>

            <div className="tp-fields">
              <label className="tp-wide">
                <span>{isTravel ? '여행 이름' : '팀 이름'} <em>필수</em></span>
                <input value={form.name} onChange={changeName} placeholder={isTravel ? '여행 이름' : '팀 이름'} maxLength={100} autoFocus />
              </label>
              {!isTravel && <SlugField slug={slug} setSlug={setSlug} slugCheck={slugCheck} />}
              {isTravel ? (
                <>
                  <label>
                    <span>출발하는 날</span>
                    <input type="date" value={form.startDate} onChange={change('startDate')} />
                  </label>
                  <label>
                    <span>돌아오는 날</span>
                    <input type="date" value={form.endDate} min={form.startDate || undefined} onChange={change('endDate')} />
                    {datesBad && <small className="bad tp-note">{datesBad}</small>}
                  </label>
                  <SlugField slug={slug} setSlug={setSlug} slugCheck={slugCheck} short />
                </>
              ) : (
                <>
                  <label>
                    <span>프로젝트 이름</span>
                    <input value={form.projectName} onChange={change('projectName')} placeholder="프로젝트 이름" maxLength={100} />
                  </label>
                  <label>
                    <span>최종 마감일</span>
                    <input type="date" value={form.finalDeadline} onChange={change('finalDeadline')} />
                  </label>
                  <label className="tp-wide">
                    <span>한 줄 소개</span>
                    <input value={form.intro} onChange={change('intro')} placeholder="한 줄 소개" maxLength={200} />
                  </label>
                </>
              )}
            </div>

            <fieldset className="tp-menus">
              <legend className="tp-label">사이드바 메뉴</legend>
              <div className="tp-menu-checks">
                {choices.map((m) => (
                  <label key={m.key}>
                    <input type="checkbox" checked={menus.includes(m.key)} onChange={() => toggleMenu(m.key)} disabled={isLocked(m.key)} />
                    <Icon name={m.icon} size={15} />
                    {m.label}
                    {isLocked(m.key) && <small className="muted">고정</small>}
                  </label>
                ))}
              </div>
              <p className="muted small">
                {isTravel
                  ? '장소 찾기·지도·경비·준비물·즐겨찾기는 여행 계획 안에 있어요. 나중에 팀 설정 → 메뉴에서 바꿀 수 있어요.'
                  : '대시보드·팀 설정과 고정 메뉴는 항상 있어요. 나중에 팀 설정 → 메뉴에서 바꿀 수 있어요.'}
              </p>
            </fieldset>

            <div className="tp-submit-row">
              <div className="tp-leader">
                <span className="tp-label">{isTravel ? '리더' : '팀장'}</span>
                <span><strong>{user.name}</strong> (나) · {isTravel ? '여행을 만들면 리더가 돼요.' : '팀을 만들면 팀장이 돼요.'}</span>
              </div>

              <button type="submit" className="btn btn-primary tp-btn tp-btn-big" disabled={saving || !form.name.trim() || slugCheck?.available === false || !!datesBad}>
                {saving ? (isTravel ? '여행 공간을 만드는 중…' : '팀 공간을 만드는 중…') : (isTravel ? '여행 만들기' : '팀 만들기')}
              </button>
            </div>
          </form>

          {isTravel ? (
            <TravelPreview form={form} menus={sidebarMenus({ template: template.code, menus: menuDefsFor(template.code).map((m) => ({ key: m.key, on: menus.includes(m.key) })) })} />
          ) : (
          <aside className="sheet tp-preview">
            <h2>함께 만들어지는 구성</h2>
            <dl className="tp-preview-facts">
              {template.code !== 'TRAVEL' && (
                <div>
                  <dt>할 일 보드</dt>
                  <dd><ColumnFlow columns={template.columns} /></dd>
                </div>
              )}
              {template.starterCards?.length > 0 && (
                <div>
                  <dt>할 일 칸에 들어 있는 시작 할 일</dt>
                  <dd>
                    <ul className="tp-starter">{template.starterCards.map((c) => <li key={c}><Icon name="check" size={12} /> {c}</li>)}</ul>
                  </dd>
                </div>
              )}
              <div>
                <dt>켜지는 메뉴</dt>
                <dd>
                  <div className="tp-preview-menus">
                    {menuDefsFor(template.code).filter((m) => menus.includes(m.key)).map((m) => (
                      <span key={m.key} className="tp-chip">{m.label}</span>
                    ))}
                    {menus.length === 0 && <span className="muted small">선택한 메뉴 없음 (대시보드·설정만)</span>}
                  </div>
                </dd>
              </div>
            </dl>
            <p className="muted small">모든 구성은 팀을 만든 뒤 팀 설정에서 바꿀 수 있어요.</p>
          </aside>
          )}
        </div>
      )}

      {/* 3단계: 완료 */}
      {step === 3 && (
        <section className="sheet tp-done">
          <div className="tp-done-icon" aria-hidden="true">
            <Icon name="check" size={26} filled />
          </div>
          <h2>{result.team.name} 팀이 만들어졌어요</h2>
          {tripWarning && <p className="bad small" role="alert">{tripWarning}</p>}
          {result.team.template === 'TRAVEL' ? (
            <p className="muted">여행 정보에서 여행지와 예산을 정하면 여행 계획에 지도와 날씨가 바로 보여요.</p>
          ) : (
            <>
              <p className="muted">
                {result.team.templateName} 템플릿으로 할 일 보드 칸 {result.columns.length}개{starters > 0 && `와 시작 할 일 ${starters}개`}가 바로 준비됐어요.
                {isDev && ' 저장소를 연결하면 커밋과 PR 을 여기서 같이 볼 수 있어요.'}
              </p>
              <ColumnFlow columns={result.columns} />
            </>
          )}
          <span className="tp-label">팀 주소</span>
          <TeamAddress slug={result.team.slug} />
          <div className="tp-done-actions">
            {result.team.template === 'TRAVEL' ? (
              <Link className="btn btn-primary" to={`/teams/${result.team.id}/settings?tab=trip&setup=1`}>여행 정보 정하기</Link>
            ) : (
              <Link className="btn btn-primary" to={`/teams/${result.team.id}/board`}>할 일 보드 열기</Link>
            )}
            {isDev && <Link className="btn btn-secondary" to={`/teams/${result.team.id}/settings?tab=repos`}>저장소 연결</Link>}
            <Link className="btn btn-secondary" to={`/teams/${result.team.id}/chat`}>팀 대화 시작</Link>
            <Link className="btn btn-secondary" to={`/teams/${result.team.id}/settings?tab=invites`}>팀원 초대하기</Link>
          </div>
          <button type="button" className="btn btn-ghost btn-sm" onClick={restart}>
            다른 팀 하나 더 만들기
          </button>
        </section>
      )}

      {/* 팀을 만드는 대신 받은 주소로 들어갈 수도 있어요 (만든 뒤 완료 화면에서는 숨겨요) */}
      {step !== 3 && <InviteJoinStrip />}
    </main>
  )
}

/** 템플릿 카드에서 서로 다른 점: 미리 켜지는 메뉴와 들어 있는 시작 할 일 (보드 칸은 모두 같아요) */
function TemplateExtras({ template }) {
  const on = defaultMenusOf(template)
  const menus = menuDefsFor(template.code).filter((m) => on.includes(m.key)).map((m) => m.label)
  return (
    <dl className="tp-extras">
      <div><dt>켜지는 메뉴</dt><dd>{menus.join(' · ')}</dd></div>
      <div><dt>시작 할 일</dt><dd>{template.starterCards?.length ? template.starterCards.join(' · ') : '없음'}</dd></div>
    </dl>
  )
}

/** 템플릿의 기본 메뉴 + 꼭 있어야 하는 메뉴 */
function defaultMenusOf(t) {
  const all = menuDefsFor(t.code).map((m) => m.key)
  return [...new Set([...(t.defaultMenus ?? all), ...all.filter((key) => isFixedMenu(key) || key === 'itinerary')])]
}

function nightsLabel(start, end) {
  if (!start) return null
  const days = Math.round((new Date(`${end || start}T00:00:00`) - new Date(`${start}T00:00:00`)) / 86400000) + 1
  if (days < 1) return null
  return days === 1 ? '당일치기' : `${days - 1}박 ${days}일`
}

const shortDate = (s) => {
  const d = new Date(`${s}T00:00:00`)
  return `${d.getMonth() + 1}월 ${d.getDate()}일 (${'일월화수목금토'[d.getDay()]})`
}

/** 팀 가입 주소 칸. short 면 설명을 한 줄로 줄여요 (여행 팀: 한 화면에 담으려고) */
function SlugField({ slug, setSlug, slugCheck, short }) {
  return (
    <label className="tp-wide">
      <span>팀 주소 <small className="muted tp-note">{short ? '비워 두면 랜덤 · 나중에 바꿀 수 있어요' : ''}</small></span>
      <div className="tp-slug">
        <span>{window.location.origin}/join/</span>
        <input
          value={slug}
          onChange={(e) => setSlug(e.target.value.toLowerCase())}
          placeholder={short ? '영어 소문자·숫자·하이픈 3~30자' : '비워 두면 랜덤 주소를 만들어요'}
          maxLength={30}
        />
      </div>
      {!short && <small className="muted">영어 소문자·숫자·하이픈 3~30자. 주소를 정하지 않으면 랜덤 주소가 만들어져요. 나중에 팀 설정에서 바꿀 수 있어요.</small>}
      {slugCheck && (
        <small className={slugCheck.available ? 'good' : 'bad'} aria-live="polite">
          {slugCheck.available ? '쓸 수 있는 주소예요' : slugCheck.message}
        </small>
      )}
    </label>
  )
}

/**
 * 오른쪽 구성 상자 (여행): 입력한 여행 정보 요약 + 만들어질 사이드바를 그대로 미리 보여 줘요.
 * 왼쪽에서 메뉴를 켜고 끄면 바로 바뀌어요.
 */
function TravelPreview({ form, menus }) {
  const nights = nightsLabel(form.startDate, form.endDate)
  return (
    <aside className="sheet tp-preview tp-trip-preview" aria-label="함께 만들어지는 구성">
      <h2>함께 만들어지는 구성</h2>
      <div className="tp-trip-card">
        <span className="tp-label">여행 정보</span>
        <strong>{form.name.trim() || '여행 이름'}</strong>
        <dl className="tp-trip-meta">
          <div><dt>여행지</dt><dd className="muted">만든 뒤 여행 정보에서 골라요</dd></div>
          <div>
            <dt>날짜</dt>
            <dd className="num">
              {form.startDate ? `${shortDate(form.startDate)} ~ ${shortDate(form.endDate || form.startDate)}` : '미정'}
            </dd>
          </div>
          <div><dt>기간</dt><dd className="num">{nights ?? '날짜를 정하면 일정이 날짜별로 나뉘어요'}</dd></div>
        </dl>
      </div>
      <div className="tp-side-preview">
        <span className="tp-label">사이드바 <span className="num">({menus.length + 2}개)</span></span>
        <ul>
          {menus.map((m) => (
            <li key={m.key}><Icon name={m.icon} size={15} /> {m.label}</li>
          ))}
          <li className="is-fixed"><Icon name="settings" size={15} /> 팀 설정</li>
          <li className="is-fixed"><Icon name="users" size={15} /> 내 팀 관리</li>
        </ul>
      </div>
      <p className="muted small">모든 구성은 팀을 만든 뒤 팀 설정에서 바꿀 수 있어요.</p>
    </aside>
  )
}
