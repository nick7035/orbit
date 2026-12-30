import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom'
import { del, get, post } from '../../../api.js'
import { formatBytes } from '../../../format.js'
import { APPLICATION_STATUS, CATEGORIES, REQUEST_STATUS_VIEW, SCOPES, labelOf, requestStatusKey } from '../common/codes.js'
import { FavoriteButton } from '../common/favorites.jsx'
import MarketShell, { MY_REQUESTS, dday, recruitEnded } from '../common/layout.jsx'
import { PayNote } from '../common/DetailParts.jsx'
import { Avatar } from '../shop/ShopCards.jsx'
import { useSafeSrc } from '../common/SafeImg.jsx'
import useLiveContract from '../common/useLiveContract.js'
import { AiAnalysisPanel, AiSummaryCard } from '../common/AiParts.jsx'
import FlowSteps, { requestFlow } from '../common/FlowSteps.jsx'
import { downloadWithAuth } from '../common/download.js'
import { ImageViewer } from '../../../components/ImageViewer.jsx'
import { isImage, SavedImageThumb } from '../common/AttachmentThumbs.jsx'
import MilestoneEditor, { stepsProblem, suggestSteps, toStepPayload } from '../common/MilestoneEditor.jsx'
import { budgetText, canDeleteRequest, ErrorBanner, formatDate, ProfileName, StatusBadge } from '../common/parts.jsx'
import { ReportButton, reportItem } from '../report/ReportDialog.jsx'
import MoneyInput from '../common/MoneyInput.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { usePageMenu } from '../../../components/AppContextMenu.jsx'
import './request-chat.css' // 한눈에 보기 표

/**
 * 의뢰 상세 (/market/requests/:requestId): 의뢰인은 관리, 작업자는 지원·질문.
 * 의뢰마다 화면을 새로 만들어요(key). 다른 의뢰로 옮겨 갈 때 앞 의뢰의 지원 상태·지원서가 남아
 * "이미 지원한 의뢰" 로 보이거나 앞 의뢰로 지원이 나가는 일이 없게 해요 (같은 의뢰인의 의뢰도 따로따로 지원).
 */
export default function RequestDetailPage() {
  const { requestId } = useParams()
  return <RequestDetail key={requestId} requestId={requestId} />
}

function RequestDetail({ requestId }) {
  const navigate = useNavigate()
  const location = useLocation()
  const justPosted = !!location.state?.justPosted // 방금 올렸을 때만 안내
  const [posted, setPosted] = useState(true)
  const [d, setD] = useState(null)
  const [error, setError] = useState('')
  const [applying, setApplying] = useState(null) // 지원할 프로필
  const [draft, setDraft] = useState(null) // AI 분석 견적 초안으로 채울 지원서 값
  const [aiProfile, setAiProfile] = useState(null) // AI 분석 기준 프로필 (기본: 첫 프로필)
  const [viewing, setViewing] = useState(null) // 크게 보는 사진 { url, name, attachment? }
  const [cover, coverFailed] = useSafeSrc(d?.summary.coverUrl) // 의뢰인이 올린 대표 사진 (못 불러오면 빼요)

  const load = useCallback(() => {
    get(`/api/market/requests/${requestId}`).then(setD).catch((e) => setError(e.message))
  }, [requestId])
  useEffect(load, [load])

  // 조회 기록: 의뢰를 연 뒤 한 번 (같은 사람은 하루 한 번, 내 의뢰는 서버가 빼요). 실패해도 화면은 그대로예요
  const [views, setViews] = useState(null)
  const opened = !!d
  useEffect(() => {
    if (opened) post(`/api/market/requests/${requestId}/view`).then(setViews).catch(() => {})
  }, [opened, requestId])

  // 나의 스튜디오·대화방의 "지원하기 / 지원 조건 바꾸기" 로 들어오면 그 프로필의 지원서를 바로 열어요 (AI 초안이 있으면 채워서)
  const autoApply = useRef(false)
  const [applyNotice, setApplyNotice] = useState(null) // 바로 열 수 없을 때 이유 (조용히 아무 일도 안 일어나지 않게)
  useEffect(() => {
    const want = location.state?.applyProfileId
    if (!d || autoApply.current || want == null) return
    autoApply.current = true
    const o = d.applyAs.find((x) => x.profile.id === want)
    const scroll = () => setTimeout(() => document.getElementById('apply')?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 80)
    if (!o || !(o.canApply || o.canEdit)) {
      setApplyNotice(!o ? '이 프로필로는 견적서를 열 수 없어요. 프로필 멤버인지 확인해 주세요.'
        : o.applicationStatus === 'PENDING' || o.applicationStatus === 'ON_HOLD' ? '이미 전문가를 고른 의뢰라 견적을 고칠 수 없어요.'
          : o.applicationStatus && o.applicationStatus !== 'WITHDRAWN'
            ? `견적 상태가 '${APPLICATION_STATUS[o.applicationStatus]?.[0] ?? o.applicationStatus}'이라 견적을 고칠 수 없어요.`
            : `견적서를 열 수 없어요: ${o.reason}`)
      scroll()
      return
    }
    setApplyNotice(null)
    const ai = location.state?.applyDraft
    setDraft(ai ? { ...ai, seq: Date.now() } : null)
    setApplying(o.profile)
    setTimeout(() => document.getElementById(`apply-form-${o.profile.id}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 80)
  }, [d, location.state])
  // 내 의뢰로 외주가 생겼으면 외주 화면과 같은 데이터로 진행 상태를 보여요 (계속 새로 받아요)
  const contract = useLiveContract(d?.mine ? d.contractId : null)

  const acting = useRef(false) // 버튼을 연달아 눌러도 한 번만 보내요
  const act = async (fn) => {
    if (acting.current) return
    acting.current = true
    setError('')
    try {
      await fn()
      load()
    } catch (e) {
      setError(e.message)
    } finally {
      acting.current = false
    }
  }

  // 지원·문의할 수 있는 내 프로필. 문의는 이미 지원한 프로필이 있으면 그 프로필로 이어 가요
  const applyChoices = d?.applyAs.filter((o) => o.canApply) ?? []
  const applied = d?.applyAs.filter((o) => ['PENDING', 'ON_HOLD', 'ACCEPTED'].includes(o.applicationStatus)) ?? []
  const askChoices = applied.length ? applied : d?.applyAs ?? []
  const [picking, setPicking] = useState(null) // 프로필이 여럿일 때 누구로 할지 고르는 중 ('apply' | 'ask')
  const ask = (profileId) =>
    act(async () => {
      const t = await post('/api/market/threads', { profileId, requestId: Number(requestId) })
      navigate(`/messages?thread=${t.id}`)
    })

  // 지원서를 열고 그 자리로 내려가요
  const openApply = (profile) => {
    setDraft(null)
    setApplying(profile)
    setTimeout(() => document.getElementById(`apply-form-${profile.id}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 50)
  }
  const go = (kind, profile) => {
    setPicking(null)
    if (kind === 'apply') openApply(profile)
    else ask(profile.id)
  }
  // 하나면 바로, 여럿이면 어느 프로필로 할지 먼저 물어봐요 (첫 프로필로 몰래 들어가지 않게)
  const start = (kind) => {
    const choices = kind === 'apply' ? applyChoices : askChoices
    if (choices.length === 1) go(kind, choices[0].profile)
    else {
      setPicking(kind)
      setTimeout(() => document.getElementById('pick-profile')?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }), 50)
    }
  }

  usePageMenu(() => {
    if (!d) return null
    const r = d.summary
    return {
      title: r.title,
      items: d.mine ? [
        { key: 'rd-apps', label: `받은 견적 비교 (${r.applicationCount})`, icon: 'users', onSelect: () => navigate(`/market/requests/${r.id}/applications`) },
        d.contractId && { key: 'rd-contract', label: '외주 진행 보기', icon: 'eye', onSelect: () => navigate(`/contracts/${d.contractId}`) },
        r.status === 'OPEN' && { key: 'rd-edit', label: '의뢰 고치기', icon: 'edit', onSelect: () => navigate(`/market/requests/${r.id}/edit`) },
        r.status === 'OPEN' && { key: 'rd-close', label: '견적 그만 받기', icon: 'lock', onSelect: close },
        r.status === 'CLOSED' && { key: 'rd-reopen', label: '다시 견적 받기', icon: 'refresh', onSelect: () => act(() => post(`/api/market/requests/${r.id}/reopen`)) },
      ] : [
        applyChoices.length > 0 && { key: 'rd-apply', label: '견적 보내기', icon: 'send', onSelect: () => start('apply') },
        askChoices.length > 0 && { key: 'rd-ask', label: '의뢰인에게 문의', icon: 'chat', onSelect: () => start('ask') },
        d.contractId && { key: 'rd-contract2', label: '외주 진행 보기', icon: 'eye', onSelect: () => navigate(`/contracts/${d.contractId}`) },
        reportItem({ type: 'REQUEST', id: r.id, label: r.title }),
      ],
    }
  })

  if (!d) {
    const mineHint = location.state?.mine || location.state?.justPosted // 불러오는 동안에도 의뢰인 메뉴에 머물게
    return (
      <MarketShell mode={mineHint ? 'market' : undefined} active={mineHint ? MY_REQUESTS : undefined}>
        {error ? <ErrorBanner error={error} /> : <p className="muted mk-wait">불러오는 중…</p>}
      </MarketShell>
    )
  }

  const s = d.summary
  const statusKey = requestStatusKey(s.status, contract?.status ?? s.contractStatus)
  const stale = s.status === 'OPEN' && recruitEnded(s.recruitUntil) // 모집 기간 끝남: 개별 의뢰에서 내려가고 새 지원을 받지 않아요
  const due = s.status === 'OPEN' && !stale && !s.recruitAuto ? dday(s.recruitUntil) : null // 모집하는 동안만 남은 날을 보여요 (마감일을 정한 의뢰만)
  // 마감일 없이 받는 의뢰가 3일 안에 알아서 끝나요 → 의뢰인에게 더 받을지 물어봐요
  const ending = d.mine && s.status === 'OPEN' && s.recruitAuto && !stale && dday(s.recruitUntil)?.tone === 'soon'
  const extend = () => act(() => post(`/api/market/requests/${s.id}/extend`))
  const images = d.attachments.filter((a) => isImage(a.mimeType, a.name))
  const files = d.attachments.filter((a) => !isImage(a.mimeType, a.name))
  const download = (a) => downloadWithAuth(`/api/market/requests/attachments/${a.id}`, a.name).catch((e) => setError(e.message))
  const contractState = { fromRequest: s.id } // 외주 화면에서도 "내가 올린 일" 메뉴에 머물게
  const close = async () => {
    if (await askConfirm({ title: '견적 그만 받기', description: '견적을 그만 받을까요?\n이미 받은 견적은 그 뒤에도 고를 수 있어요.', confirmText: '그만 받기' })) act(() => post(`/api/market/requests/${s.id}/close`))
  }
  return (
    <MarketShell mode={d.mine ? 'market' : undefined} active={d.mine ? MY_REQUESTS : undefined}>
      <ErrorBanner error={error} />
      {viewing && (
        <ImageViewer url={viewing.url} name={viewing.name} onClose={() => setViewing(null)}
          onDownload={viewing.attachment && (() => downloadWithAuth(`/api/market/requests/attachments/${viewing.attachment.id}`, viewing.attachment.name)
            .catch((e) => setError(e.message)))} />
      )}
      {justPosted && posted && d.mine && (
        <section className="sheet rq-posted">
          <h2>의뢰를 올렸어요</h2>
          <ol>
            <li>{s.scope === 'INVITED_ONLY'
              ? `${d.invites.length > 1 ? `전문가 ${d.invites.length}곳` : d.invites[0]?.name ?? '전문가'}에게 알림이 갔어요. 조금만 기다려 주세요.`
              : '의뢰가 올라갔어요. 견적이 오면 바로 알려 드릴게요.'}</li>
            <li>아래 <strong>AI 요약</strong>에서 의뢰가 제대로 읽히는지 확인해 보세요.</li>
            <li>견적이 오면 <strong>받은 견적 비교</strong>에서 금액, 기간, 지금까지 해 온 일을 보고 한 곳을 골라요.</li>
          </ol>
          <div className="row">
            <Link className="btn btn-secondary btn-sm" to={MY_REQUESTS}>내가 올린 일로 가기</Link>
            <button type="button" className="btn-ghost btn-sm" onClick={() => setPosted(false)}>닫기</button>
          </div>
        </section>
      )}
      {ending && (
        <section className="sheet mk-stale" role="status">
          <div>
            <strong>아직 전문가를 찾고 있나요?</strong>
            <p className="muted small">이 의뢰는 {formatDate(s.recruitUntil)}까지만 견적을 받아요. 받은 견적은 그 뒤에도 고를 수 있어요.</p>
          </div>
          <div className="row">
            <button type="button" className="btn btn-primary btn-sm" onClick={extend}>30일 더 받기</button>
          </div>
        </section>
      )}
      {stale && (
        <section className="sheet mk-stale" role="status">
          <div>
            <strong>견적 기간이 끝난 의뢰예요 ({formatDate(s.recruitUntil)} 마감)</strong>
            <p className="muted small">
              {d.mine
                ? (s.applicationCount > 0
                  ? `일거리 찾기에서 내려갔고 새 견적은 받지 않아요. 받은 견적 ${s.applicationCount}개 중에서 골라 주세요. 더 받고 싶으면 기간을 늘려요.`
                  : '일거리 찾기에서 내려갔어요. 기간을 늘리면 다시 올라가요.')
                : '새 견적을 받지 않아요. 의뢰인이 기간을 늘리면 다시 견적을 보낼 수 있어요.'}
            </p>
          </div>
          {d.mine && (
            <div className="row">
              {s.applicationCount > 0 && <Link className="btn btn-primary btn-sm" to={`/market/requests/${s.id}/applications`}>받은 견적 비교</Link>}
              {s.recruitAuto
                ? <button type="button" className={`btn ${s.applicationCount > 0 ? 'btn-secondary' : 'btn-primary'} btn-sm`} onClick={extend}>30일 더 받기</button>
                : <Link className={`btn ${s.applicationCount > 0 ? 'btn-secondary' : 'btn-primary'} btn-sm`} to={`/market/requests/${s.id}/edit`}>기간 늘리기</Link>}
              <button type="button" className="btn btn-secondary btn-sm" onClick={close}>견적 그만 받기</button>
            </div>
          )}
        </section>
      )}
      {/* 모집이 끝났으면 위 안내가 할 일을 알려 줘서 진행 막대는 빼요 */}
      {d.mine && !stale && <FlowSteps {...requestFlow(s, d.contractId, `/market/requests/${s.id}/applications`, contract)} />}
      <article className="dt"><div className="dt-grid">
        <div className="dt-main">
          <header className="dt-head">
            <p className="dt-path">
              <Link to={d.mine ? MY_REQUESTS : '/market/requests'}>{d.mine ? '내가 올린 일' : '일거리 찾기'}</Link>
              <span aria-hidden="true">/</span>
              <span>{labelOf(CATEGORIES, s.category) || '기타'}</span>
            </p>
            <h1 className="dt-title">{s.title}</h1>
            <div className="dt-author">
              <Avatar url={s.clientAvatarUrl} name={s.clientName} size="lg" />
              <span><b>{s.clientName}</b><small>{formatDate(s.createdAt)} 올림, {Number(views ?? s.viewCount ?? 0).toLocaleString()}명이 봤어요</small></span>
              {!d.mine && <FavoriteButton kind="requests" id={s.id} name={s.title} labeled />}
              {!d.mine && <ReportButton type="REQUEST" id={s.id} label={s.title} />}
            </div>
          </header>

          <div className="dt-post">
            {s.brief?.length > 0 && (
              <dl className="rq-brief" aria-label="한눈에 보기">
                {s.brief.map((b) => <div key={b.key}><dt>{b.label}</dt><dd>{b.value}</dd></div>)}
              </dl>
            )}
            <p className="dt-text">{d.description}</p>
            {cover && (
              <section className="dt-shots">
                <h2>대표 사진</h2>
                <button type="button" className="dt-cover" onClick={() => setViewing({ url: cover, name: '대표 사진' })} title="대표 사진 크게 보기">
                  {/* 세로 사진이면 양옆이 비어서, 같은 사진을 흐리게 깔아요 */}
                  <img className="dt-cover-back" src={cover} alt="" aria-hidden="true" />
                  <img src={cover} onError={coverFailed} alt="의뢰 대표 사진" />
                </button>
              </section>
            )}
            {images.length > 0 && (
              <section className="dt-shots">
                <h2>구성 사진 <span className="num">{images.length}장</span></h2>
                <div className="mk-thumbs">
                  {images.map((a) => (
                    <SavedImageThumb key={a.id} attachment={a} onOpen={(url) => (url ? setViewing({ url, name: a.name, attachment: a }) : download(a))} />
                  ))}
                </div>
              </section>
            )}
            {s.deliverables.length > 0 && (
              <section className="dt-want">
                <h2>받고 싶은 작업물</h2>
                <ul>{s.deliverables.map((x, i) => <li key={i}>{x}</li>)}</ul>
              </section>
            )}
            {files.length > 0 && (
              <section className="dt-want">
                <h2>첨부 파일</h2>
                <ul>
                  {files.map((a) => (
                    <li key={a.id}>
                      <button type="button" className="link-button" onClick={() => download(a)}>{a.name}</button>{' '}
                      <span className="muted small">{formatBytes(a.sizeBytes)}</span>
                    </li>
                  ))}
                </ul>
              </section>
            )}
            {d.mine && d.invites.length > 0 && (
              <section className="dt-want">
                <h2>의뢰를 보낸 전문가</h2>
                <div className="mk-chip-list">{d.invites.map((p) => <span className="rq-chip" key={p.id}><ProfileName profile={p} /></span>)}</div>
              </section>
            )}
          </div>

          <AiSummaryCard requestId={s.id} />

          {!d.mine && (
            <section className="dt-apply" id="apply">
              <h2>견적 보내기</h2>
              {applyNotice && <p className="error-banner small">{applyNotice}</p>}
              {d.applyAs.length === 0 && (
                <div className="dt-noprofile">
                  <p className="muted">견적을 보내려면 전문가 프로필이 필요해요. 만들고 나면 이 의뢰로 돌아와요.</p>
                  <Link className="btn btn-primary" to="/market/start?as=worker" state={{ from: `/market/requests/${s.id}` }}>전문가 프로필 만들기</Link>
                </div>
              )}
              {d.applyAs.map((o) => {
                const writing = applying?.id === o.profile.id
                return (
                  <div className="dt-who" key={o.profile.id}>
                    <div className="dt-who-row">
                      <div className="dt-who-name">
                        <ProfileName profile={o.profile} />
                        <StatusBadge map={APPLICATION_STATUS} value={o.applicationStatus} />
                      </div>
                      <div className="dt-who-acts">
                        {['PENDING', 'ON_HOLD'].includes(o.applicationStatus) && (
                          <button type="button" className="btn btn-secondary btn-sm"
                            onClick={async () => { if (await askConfirm({ title: '견적 취소', description: '견적을 취소할까요?', confirmText: '견적 취소', danger: true, cancelText: '닫기' })) act(() => post(`/api/market/applications/${o.applicationId}/withdraw`)) }}>견적 취소</button>
                        )}
                        <button type="button" className="btn btn-secondary btn-sm" onClick={() => ask(o.profile.id)}>문의하기</button>
                        {o.canApply && !writing && <button type="button" className="btn btn-dark btn-sm" onClick={() => openApply(o.profile)}>이 프로필로 견적 보내기</button>}
                        {o.canEdit && !writing && (
                          <button type="button" className="btn btn-primary btn-sm" onClick={() => openApply(o.profile)}
                            title="금액·기간·단계·메시지를 고쳐서 다시 보내요. 의뢰인은 받은 견적 비교에서 바뀐 조건으로 봐요">견적 고치기</button>
                        )}
                        {o.applicationStatus === 'ACCEPTED' && d.contractId && <Link className="btn btn-dark btn-sm" to={`/contracts/${d.contractId}`}>외주 진행 보기</Link>}
                      </div>
                    </div>
                    {!o.canApply && o.reason && <p className="muted small">{o.reason}</p>}
                    {writing && (
                      <ApplyForm key={draft ? `ai-${draft.seq}` : 'plain'} requestId={s.id} profile={o.profile} initial={draft} mine={o.canEdit ? o.mine : null} category={s.category} workDays={s.workDays}
                        defaultPrice={s.budgetType === 'FIXED' ? s.budgetMin : ''}
                        onDone={() => { setApplying(null); load() }} onCancel={() => setApplying(null)} />
                    )}
                  </div>
                )
              })}
              {d.applyAs.length > 0 && (() => {
                const pid = aiProfile ?? (d.applyAs.find((o) => o.canApply) ?? d.applyAs[0]).profile.id
                const prof = d.applyAs.find((o) => o.profile.id === pid)
                return (
                  <>
                    {d.applyAs.length > 1 && (
                      <label className="field ai-profile-pick"><span>AI 분석 기준 프로필</span>
                        <select value={pid} onChange={(e) => setAiProfile(Number(e.target.value))}>
                          {d.applyAs.map((o) => <option key={o.profile.id} value={o.profile.id}>{o.profile.ownerType === 'TEAM' ? '팀' : '개인'} · {o.profile.name}</option>)}
                        </select>
                      </label>
                    )}
                    <AiAnalysisPanel url={`/api/market/requests/${s.id}/ai-analysis?profileId=${pid}`} title={s.title}
                      intro="견적을 보내기 전에 우리 팀 기준으로 기능 설계 · 기술 스택 · 할 일 · 견적 초안을 뽑아 봐요. 견적 초안은 견적서에 바로 채울 수 있어요."
                      useLabel={prof?.canApply || prof?.canEdit ? '이 초안으로 견적서 채우기' : undefined}
                      onUseQuote={prof?.canApply || prof?.canEdit ? (q, a) => {
                        setDraft({
                          seq: Date.now(), // 같은 초안을 다시 채워도 지원서를 새로 그려요
                          price: q.price, days: q.days, milestones: q.milestones,
                          message: a.questions?.length ? `안녕하세요. 진행 전에 확인하고 싶은 점이 있어요.\n${a.questions.map((x) => `- ${x}`).join('\n')}` : '',
                        })
                        setApplying(prof.profile)
                        setTimeout(() => document.getElementById(`apply-form-${prof.profile.id}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 50)
                      } : undefined} />
                  </>
                )
              })()}
            </section>
          )}

          <PayNote />
        </div>

        <aside className="dt-ticket" aria-label="의뢰 조건">
          <p className="dt-ticket-state">
            <b>{stale ? '견적 마감' : REQUEST_STATUS_VIEW[statusKey]?.[0]}</b>
            {due && <span>{due.text}</span>}
          </p>
          <p className="dt-ticket-money">{budgetText(s.budgetType, s.budgetMin, s.budgetMax).split(' ~ ').map((x, i) => <span key={i}>{i > 0 && ' ~ '}{x}</span>)}</p>
          <dl>
            <div><dt>작업 기간</dt><dd>{s.workDays ? `${s.workDays}일` : '협의'}</dd></div>
            <div><dt>견적 마감</dt><dd>{s.recruitAuto && !stale && !ending ? '고를 때까지' : s.recruitUntil ? shortDate(s.recruitUntil) : '정하지 않음'}</dd></div>
            <div><dt>받은 견적</dt><dd>{s.applicationCount > 0 ? `${s.applicationCount}개` : '아직 없음'}</dd></div>
            {s.scope !== 'ALL' && <div><dt>견적 보낼 수 있는 사람</dt><dd>{labelOf(SCOPES, s.scope)}</dd></div>}
          </dl>
          {d.mine ? (
            <>
              <div className="dt-ticket-acts">
                {/* 작업자를 정해 외주가 살아 있으면 외주 진행이 먼저예요 */}
                {d.contractId && <Link className="btn btn-primary" to={`/contracts/${d.contractId}`} state={contractState}>외주 진행 보기</Link>}
                <Link className={`btn ${d.contractId ? 'btn-secondary' : 'btn-primary'}`} to={`/market/requests/${s.id}/applications`}>받은 견적 비교</Link>
              </div>
              <div className="dt-manage">
                {s.status === 'OPEN' && <Link to={`/market/requests/${s.id}/edit`}>고치기</Link>}
                {s.status === 'OPEN' && <button type="button" onClick={close}>견적 그만 받기</button>}
                {s.status === 'CLOSED' && <button type="button" onClick={() => act(() => post(`/api/market/requests/${s.id}/reopen`))}>다시 견적 받기</button>}
                {canDeleteRequest(s) && (
                  <button type="button" onClick={async () => {
                    if (await askConfirm({ title: '의뢰 지우기', description: '이 의뢰를 지울까요?\n받은 견적·첨부도 함께 지워지고 되돌릴 수 없어요.', confirmText: '지우기', danger: true })) {
                      del(`/api/market/requests/${s.id}`).then(() => navigate(MY_REQUESTS)).catch((e) => setError(e.message))
                    }
                  }}>
                    지우기
                  </button>
                )}
              </div>
            </>
          ) : picking ? (
            <div className="dt-pick" id="pick-profile" role="group" aria-labelledby="pick-title">
              <p id="pick-title">{picking === 'apply' ? '어느 프로필로 견적을 보낼까요?' : '어느 프로필로 문의할까요?'}</p>
              {(picking === 'apply' ? applyChoices : askChoices).map((o) => (
                <button key={o.profile.id} type="button" onClick={() => go(picking, o.profile)}>
                  <strong>{o.profile.name}</strong>
                  <span>{o.profile.ownerType === 'TEAM' ? '팀' : '개인'}</span>
                </button>
              ))}
              <button type="button" className="dt-pick-cancel" onClick={() => setPicking(null)}>취소</button>
            </div>
          ) : d.applyAs.length === 0 ? (
            <div className="dt-ticket-acts">
              <Link className="btn btn-primary" to="/market/start?as=worker" state={{ from: `/market/requests/${s.id}` }}>전문가 프로필 만들고 견적 보내기</Link>
            </div>
          ) : askChoices.length > 0 && (
            <div className="dt-ticket-acts">
              {applyChoices.length > 0 && <button type="button" className="btn btn-primary" onClick={() => start('apply')}>견적 보내기</button>}
              <button type="button" className="btn btn-secondary" onClick={() => start('ask')}>의뢰인에게 문의</button>
            </div>
          )}
        </aside>
      </div></article>
    </MarketShell>
  )
}

/** 이 해의 날짜는 "12월 29일", 다른 해는 해까지 */
function shortDate(d) {
  const [y, m, day] = d.split('-').map(Number)
  return `${y === new Date().getFullYear() ? '' : `${y}년 `}${m}월 ${day}일`
}

/** 지원서: 제안 금액·기간·무료 수정·메시지·제안 마일스톤 */
/**
 * 지원서. mine 이 있으면 "지원 조건 바꾸기" (내가 낸 조건으로 채워서 시작, 보내면 그 지원서를 고쳐요).
 * initial 은 AI 견적 초안 (있으면 금액·기간·단계를 그걸로 채워요).
 */
function ApplyForm({ requestId, profile, defaultPrice, initial, mine, category, workDays, onDone, onCancel }) {
  const base = initial ?? mine
  const [form, setForm] = useState({
    price: base?.price ?? defaultPrice ?? '',
    days: base?.days ?? workDays ?? '', // 작업 기간: 의뢰인이 바란 기간으로 시작
    revisions: mine?.revisions ?? 2,
    message: initial?.message || mine?.message || '',
  })
  const [steps, setSteps] = useState(base?.milestones?.length
    ? base.milestones.map((m) => ({ title: m.title, ratioPct: m.ratioPct, days: m.days ?? '' }))
    : suggestSteps(category)) // 분야별 추천 단계로 시작 (기획·디자인·개발 등). 한 단계로 하려면 지우면 돼요
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value })

  const submit = async (e) => {
    e.preventDefault()
    if (busy) return // 지원을 두 번 눌러도 한 번만
    const stepError = stepsProblem(steps)
    if (stepError) {
      setError(stepError)
      return
    }
    const int = (v, min, max) => Number.isInteger(Number(v)) && Number(v) >= min && Number(v) <= max
    if (!int(form.price, 1000, 1_000_000_000)) {
      setError('견적 금액은 1,000원 ~ 10억 원 사이의 정수로 적어 주세요')
      return
    }
    if (!int(form.days, 1, 3650) || !int(form.revisions, 0, 100)) {
      setError('작업 기간(1~3650일)과 무료 수정 횟수(0~100회)를 정수로 적어 주세요')
      return
    }
    setBusy(true)
    setError('')
    try {
      await post(`/api/market/requests/${requestId}/applications`, {
        profileId: profile.id,
        price: Number(form.price) || 0,
        days: Number(form.days) || 0,
        revisions: Number(form.revisions) || 0,
        message: form.message,
        milestones: toStepPayload(steps),
      })
      onDone()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <form className="form" id={`apply-form-${profile.id}`} onSubmit={submit}>
      {initial && <p className="ok-banner small">AI 견적 초안으로 채웠어요. 금액·기간·단계를 확인하고 고쳐서 보내 주세요.</p>}
      {mine && !initial && <p className="muted small" style={{ margin: 0 }}>지금 낸 조건이에요. 고쳐서 보내면 의뢰인에게 바뀐 조건으로 알려요.</p>}
      <ErrorBanner error={error} />
      <div className="mk-grid3">
        <label className="field"><span>견적 금액 (원)</span>
          <MoneyInput value={form.price} onChange={set('price')} required />
        </label>
        <label className="field"><span>작업 기간 (일)</span>
          <input type="number" min="1" value={form.days} onChange={set('days')} required />
        </label>
        <label className="field"><span>무료 수정 횟수</span>
          <input type="number" min="0" value={form.revisions} onChange={set('revisions')} />
        </label>
      </div>
      <div className="field"><span>단계 (단계마다 작업물을 보내고 확정하면 비율만큼 지급)</span>
        <MilestoneEditor value={steps} onChange={setSteps} />
      </div>
      <label className="field"><span>메시지</span>
        <textarea value={form.message} onChange={set('message')} maxLength={5000}
          placeholder="비슷한 작업 경험, 진행 방식, 질문 등을 적어 주세요" />
      </label>
      <div className="row end">
        <button type="button" className="btn btn-secondary" onClick={onCancel}>취소</button>
        <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '보내는 중…' : mine ? '고친 견적 보내기' : `${profile.name}(으)로 견적 보내기`}</button>
      </div>
    </form>
  )
}
