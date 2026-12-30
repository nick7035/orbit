import AuthorLink from '../../components/AuthorLink.jsx'
import { Fragment, useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom'
import { getLoginUser, useLoginUser } from '../../../../src/auth.js'
import { needLogin } from '../../api.js'
import { deleteRecipe, getFolderZipLink, getMyPersonalSpace, getRecipe, setLike, setSaved } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import { DetailSkeleton } from '../../components/Skeleton.jsx'
import { CATEGORIES, EFFORTS, EXPERIENCES, FIELD, PLANS, SETUP_KINDS, nameOf } from '../../lib/labels.js'
import { splitSteps } from '../../lib/steps.js'
import { GitHubMark } from '../../../../src/components/SocialIcons.jsx'
import { boardHref, isGitHub, safeHref } from '../../lib/links.js'
import Markdown, { looksLikeMarkdown } from '../../lib/Markdown.jsx'
import CmIcon from '../../components/CmIcon.jsx'
import RollNumber from '../../components/RollNumber.jsx'
import { useLoad } from '../../lib/useLoad.js'
import { whenText } from '../list/RecipeCard.jsx'
import NotFoundPage from '../NotFoundPage.jsx'
import Comments from './Comments.jsx'
import Results from './Results.jsx'
import Gallery from './Gallery.jsx'
import { copyText } from './copyText.js'
import ReportDialog, { wasReported } from './ReportDialog.jsx'
import FollowDialog from './FollowDialog.jsx'
import VotePanel from '../contest/VotePanel.jsx'
import ContestEntry from '../contest/ContestEntry.jsx'
import '../contest/contest.css'
import './detail.css'

/** 내 컴퓨터에서 실행되는 것 */
const RUNS_LOCALLY = new Set(['MCP', 'SKILL', 'PLUGIN'])
/** md 로 쓰는 설정. MCP · 플러그인은 보통 JSON 이라 코드로 보여요 */
const DOC_KINDS = new Set(['SKILL', 'RULE_FILE', 'SUBAGENT', 'DESIGN_DOC', 'REFERENCE'])

export default function DetailPage() {
  const { id } = useParams()
  const user = useLoginUser()
  const key = `${id}/${user?.id}`
  const { data, error, retry } = useLoad(() => getRecipe(id), key)

  // /blueprint/abc 처럼 서버가 400 을 줘도 "없는 레시피"로 보여요
  if (error?.status === 404 || error?.status === 400) return <NotFoundPage what="설계도예요" />
  if (!data) return <LoadState error={error} retry={retry}><DetailSkeleton /></LoadState>
  // key: 다른 레시피로 옮기거나 로그인이 바뀌면 좋아요 · 저장 상태를 처음부터
  return <Recipe key={key} initial={data} loggedIn={!!user} />
}

function Recipe({ initial, loggedIn }) {
  const navigate = useNavigate()
  // reported: 이 브라우저에서 이미 신고한 글이면 "신고함" (서버 응답에는 없어요)
  const [r, setR] = useState(() => ({ ...initial, reported: wasReported(initial.id) }))
  const [busy, setBusy] = useState('')
  const [fail, setFail] = useState('')
  const [reporting, setReporting] = useState(false)
  // 올리기 · 고치기에서 레시피는 저장했는데 콘테스트에 못 냈을 때의 이유
  const location = useLocation()
  const contestError = location.state?.contestError ?? ''

  // ③ 발사: 창 · 끝난 뒤 알림 · 내 개인 공간(있으면 "개인 공간 열기")
  const [following, setFollowing] = useState(false)
  const [toast, setToast] = useState(null)
  const [personal, setPersonal] = useState(null)
  // 이 설계도로 만들었어요: 발사를 마치면 다시 불러와요 (올릴 수 있게 돼요). 칸이 보이면 바로 가기에도 넣어요
  const [resultsKey, setResultsKey] = useState(0)
  const [resultsShown, setResultsShown] = useState(false)
  useEffect(() => {
    if (!getLoginUser()) return undefined
    let alive = true
    getMyPersonalSpace().then((p) => alive && setPersonal(p))
    return () => { alive = false }
  }, [])
  useEffect(() => {
    if (!toast || toast.preparing) return undefined
    // 링크 없는 안내는 짧게 보여요
    const timer = setTimeout(() => setToast(null), toast.links?.length ? 6000 : 3000)
    return () => clearTimeout(timer)
  }, [toast])

  const openFollow = useCallback(() => {
    try {
      needLogin() // 로그인 안 했으면 로그인 화면으로 갔다가 돌아와요
      setFollowing(true)
    } catch {
      // needLogin 이 로그인 화면으로 보내는 중이에요
    }
  }, [])

  // 인기 띠에서 온 발사 요청은 같은 방문에 한 번만 처리해요
  const handledFollow = useRef(null)
  useEffect(() => {
    if (!location.state?.follow || handledFollow.current === location.key) return
    handledFollow.current = location.key
    const { pathname, search, hash } = location
    const state = { ...location.state }
    delete state.follow
    navigate({ pathname, search, hash }, { replace: true, state })
    if (!r.hidden) openFollow()
  }, [location, navigate, openFollow, r.hidden])

  // 알림을 눌러 온 것: 이미 보던 화면이면 그 부분만 새로 받고(쓰던 글 · 열어 둔 창은 그대로), 그 칸으로 내려가요
  const [commentsKey, setCommentsKey] = useState(0)
  const [loaded, setLoaded] = useState({ comments: 0, results: 0 }) // 질문 · 결과물 응답이 온 횟수
  const commentsLoaded = useCallback(() => setLoaded((n) => ({ ...n, comments: n.comments + 1 })), [])
  const resultsLoaded = useCallback(() => setLoaded((n) => ({ ...n, results: n.results + 1 })), [])
  const [jump, setJump] = useState(null) // 내려갈 칸 { id, comments, results }: 응답이 이만큼 온 뒤 한 번만
  const firstKey = useRef(location.key) // 이 화면을 연 방문. 같으면 지금 처음 불러오는 중이라 새로 받지 않아요
  const handledNotice = useRef(null)
  // 시작하기.md 의 "결과물 올리기" 주소로 처음 들어온 것. 이때는 결과물 칸이 비어도 안내를 보여 줘요
  const [asked] = useState(() => location.hash === '#cm-sec-results' && !location.state?.notice)
  useEffect(() => {
    const kind = location.state?.notice
    if (handledNotice.current === location.key) return
    if (!kind) {
      // 내용이 늦게 와서 브라우저가 스스로는 못 내려가요
      if (asked && location.key === firstKey.current) {
        handledNotice.current = location.key
        setJump({ id: 'cm-sec-results', comments: 1, results: 1 })
      }
      return
    }
    handledNotice.current = location.key
    const { pathname, search, hash } = location
    const state = { ...location.state }
    delete state.notice
    navigate({ pathname, search, hash }, { replace: true, state })

    const fresh = location.key === firstKey.current
    const need = { id: hash.slice(1), comments: 1, results: 1 }
    if (!fresh && (kind === 'QUESTION' || kind === 'REPLY')) {
      need.comments = loaded.comments + 1
      setCommentsKey((n) => n + 1)
    } else if (!fresh && kind === 'RESULT') {
      need.results = loaded.results + 1
      setResultsKey((n) => n + 1)
    }
    if (!fresh && kind.startsWith('SETUP_')) {
      // 설정 칸만 바꿔요. 못 받으면 보던 것을 둔 채로 내려가요
      getRecipe(r.id)
        .then((next) => setR((cur) => ({ ...cur, setups: next.setups })), () => {})
        .finally(() => setJump(need))
    } else {
      setJump(need)
    }
  }, [location, navigate, loaded, r.id, asked])
  useEffect(() => {
    if (!jump || loaded.comments < jump.comments || loaded.results < jump.results) return
    setJump(null)
    const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
    document.getElementById(jump.id)?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto', block: 'start' })
  }, [jump, loaded])

  // toPersonal: 발사 창에서 고른 곳이 개인 공간이었는지 (개인 공간이 아직 없던 사람도 맞게 나와요)
  // closed: 발사 중에 창이 닫혔는지. 열려 있으면 창 안의 완료 단계가 알려 줘요
  const followed = (result, toPersonal, closed) => {
    const where = toPersonal ? '개인 공간에' : `「${result.teamName}」에`
    if (result.personalCreated) setPersonal({ teamId: result.teamId, name: result.teamName })
    // Orbit 앱은 다른 화면이라 <Link> 말고 주소로 가요. 안 만든 쪽 링크는 빼요
    const links = []
    if (result.milestoneId != null) links.push({ label: '보드 열기', href: boardHref(result.teamId, result.milestoneId, result.taskId) })
    if (result.folderId != null) links.push({ label: '파일 보기', href: `/teams/${result.teamId}/cloud?folder=${result.folderId}` })
    if (closed) setToast({ message: `${where} 설계도가 들어갔어요`, links, folderId: result.folderId })
    setResultsKey((n) => n + 1)
    // 한 사람은 한 번만 세서, 1을 더하지 않고 새로 받아요. 못 받으면 보던 수를 그대로 둬요
    getRecipe(r.id).then(({ followerCount }) => setR((cur) => ({ ...cur, followerCount })), () => {})
  }

  const downloadZip = async () => {
    const pending = { ...toast, preparing: true }
    setToast(pending)
    let message = toast.message
    try {
      const { downloadUrl, fileName } = await getFolderZipLink(toast.folderId)
      const a = document.createElement('a')
      a.href = downloadUrl
      a.download = fileName
      a.click()
    } catch (e) {
      if (e.status !== 401) message = e.message
    } finally {
      // 그 사이 다른 알림이 떴으면 덮지 않아요.
      setToast((current) => current === pending ? { ...toast, message } : current)
    }
  }

  // 창이 이미 닫힌 뒤에 발사가 실패하면 여기서 알려요
  const followFailed = (e) => setToast({ message: e.message, links: [] })

  // 방금 켠 좋아요 · 저장의 아이콘을 톡 튀게 해요. 값이 바뀌면 아이콘을 새로 그려서 다시 튀어요
  const [pop, setPop] = useState({ like: 0, save: 0 })

  const toggle = async (what) => {
    const [call, field, countField] = what === 'like' ? [setLike, 'liked', 'likeCount'] : [setSaved, 'saved', 'saveCount']
    setBusy(what)
    setFail('')
    try {
      const { on, count } = await call(r.id, !r[field])
      setR((cur) => ({ ...cur, [field]: on, [countField]: count }))
      if (on) setPop((cur) => ({ ...cur, [what]: cur[what] + 1 }))
    } catch (e) {
      // 로그인 안 했으면 needLogin 이 로그인 화면으로 보내요
      if (e.status !== 401) setFail(e.message)
    } finally {
      setBusy('')
    }
  }

  const remove = async () => {
    if (!window.confirm('이 설계도를 삭제할까요? 질문과 사진도 함께 삭제되고 되돌릴 수 없어요.')) return
    setBusy('delete')
    setFail('')
    try {
      await deleteRecipe(r.id)
      navigate('/', { replace: true })
    } catch (e) {
      setFail(`삭제하지 못했어요. ${e.message}`)
      setBusy('')
    }
  }

  const openReport = () => {
    try {
      needLogin() // 로그인 안 했으면 이유를 고르기 전에 로그인 화면으로 보내요
      setReporting(true)
    } catch {
      // needLogin 이 로그인 화면으로 보내는 중이에요
    }
  }

  const voting = !r.hidden && r.contests?.find((c) => c.status === 'VOTING')
  const site = safeHref(r.siteUrl)
  const repo = safeHref(r.repoUrl)
  const facts = [
    [FIELD.effort, nameOf(EFFORTS, r.effort)],
    [FIELD.plan, [nameOf(PLANS, r.plan), r.costNote].filter(Boolean).join(' · ')],
    [FIELD.durationNote, r.durationNote],
    [FIELD.promptCount, r.promptCount != null ? `${r.promptCount.toLocaleString()}번` : null],
    [FIELD.experience, nameOf(EXPERIENCES, r.experience)],
  ].filter(([, v]) => v)
  const stuck = r.stuckNote || r.stuckBad || r.stuckFixed

  const steps = splitSteps(r.workflow)
  const roles = r.roles ?? []
  const multi = roles.length >= 2
  const categoryName = nameOf(CATEGORIES, r.category)
  const showImages = !r.hidden && r.images.length > 0
  const hasResult = showImages || site || repo
  const hasStack = r.stacks.length > 0 || r.deployNote || r.envNames
  // 바로 가기: 화면에 있는 부분만
  const toc = [
    hasResult && ['cm-sec-result', '결과물'],
    steps.length > 0 && ['cm-sec-steps', FIELD.workflow],
    roles.length > 0 && ['cm-sec-roles', FIELD.roles],
    ['cm-sec-prompts', FIELD.prompts],
    stuck && ['cm-sec-stuck', FIELD.stuckNote],
    r.setups.length > 0 && ['cm-sec-setups', FIELD.setups],
    hasStack && ['cm-sec-stack', '기술 스택 · 배포'],
    resultsShown && ['cm-sec-results', '이 설계도로 만들었어요'],
    ['cm-sec-comments', '질문'],
  ].filter(Boolean)
  const made = [
    [FIELD.tools, r.tools.length > 0 && r.tools.map((tool, i) => (
      <Fragment key={tool}>{i > 0 && ', '}<Link to={`/?${new URLSearchParams({ tool })}`}>{tool}</Link></Fragment>
    ))],
    [FIELD.models, r.models.join(', ')],
    ['방식', multi && <Link to="/?multi=1">멀티 에이전트</Link>],
    ...facts,
  ].filter(([, v]) => v)
  // 만든 과정 아래 "사용한 것": AI에게 준 설정을 종류별로 이름만 (종류마다 3개까지)
  const used = SETUP_KINDS
    .map(([kind, label]) => [label, r.setups.filter((s) => s.kind === kind).map((s) => s.name)])
    .filter(([, names]) => names.length > 0)
  const goSetups = () => {
    const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
    document.getElementById('cm-sec-setups')?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto', block: 'start' })
  }

  return (
    <article className="cm-detail">
      {r.hidden && (
        <p className="cm-notice" role="status">
          {r.mine
            ? '운영자가 숨긴 설계도예요. 지금은 나만 볼 수 있어요.'
            : '운영자가 숨긴 설계도예요. 쓴 사람과 운영자만 볼 수 있어요.'}{' '}
          숨긴 동안에는 사진이 안 보여요.
        </p>
      )}

      {/* 제목 영역: 흰 판 하나에 위치 · 제목 · 쓴 사람을 모아요. 도구 · 모델은 만든 과정 표에만 있어요 */}
      <header className="cm-detail-head cm-detail-hero">
        <nav className="cm-crumb" aria-label="위치">
          <Link to="/">설계도</Link>
          {categoryName && (
            <> <span aria-hidden="true">›</span> <Link to={`/?${new URLSearchParams({ category: r.category })}`}>{categoryName}</Link></>
          )}
        </nav>
        <h1>{r.title}</h1>
        <ContestBadges contests={r.contests ?? []} />
        <div className="cm-detail-by">
          <div className="cm-detail-author">
            <AuthorLink author={r.author} size={36} />
            <span className="cm-detail-date">
              <time dateTime={r.createdAt}>{whenText(r.createdAt)}</time>
              {r.updatedAt && r.updatedAt !== r.createdAt && <> · 고침 <time dateTime={r.updatedAt}>{whenText(r.updatedAt)}</time></>}
            </span>
          </div>
          {/* 좋아요 · 저장 수는 오른쪽 버튼을 누르면 같이 바뀌어요. 질문 수는 처음 불러온 값이에요 */}
          <dl className="cm-detail-stats">
            <div><dt>좋아요</dt><dd>{r.likeCount.toLocaleString()}</dd></div>
            <div><dt>저장</dt><dd>{r.saveCount.toLocaleString()}</dd></div>
            <div><dt>질문</dt><dd>{(r.commentCount ?? 0).toLocaleString()}</dd></div>
          </dl>
        </div>
      </header>
      {voting && <VotePanel key={voting.id} contestId={voting.id} recipe={r} loggedIn={loggedIn} />}
      {reporting && (
        <ReportDialog
          id={r.id}
          onDone={() => setR((cur) => ({ ...cur, reported: true }))}
          onClose={() => setReporting(false)}
        />
      )}

      {/* 순서는 결과물 → 요약 → 본문. 휴대폰에 보이는 순서 그대로라 Tab 과 낭독기도 이 순서로 가요 */}
      <div className={hasResult ? 'cm-detail-body has-result' : 'cm-detail-body'}>
        {hasResult && (
          <section id="cm-sec-result" className="cm-panel cm-result-panel" aria-label="결과물">
            {showImages && <Gallery images={r.images} title={r.title} />}
            <p className="cm-result-links">
              {site && (
                <a className="btn btn-primary cm-result-btn" href={site} target="_blank" rel="noopener noreferrer nofollow">
                  <CmIcon name="link" size={17} />사이트 열기<span className="cm-result-out" aria-hidden="true">↗</span>
                </a>
              )}
              {repo && (
                <a className="btn btn-dark cm-result-btn" href={repo} target="_blank" rel="noopener noreferrer nofollow">
                  {isGitHub(repo) ? <GitHubMark size={17} /> : <CmIcon name="code" size={17} />}
                  {isGitHub(repo) ? 'GitHub 저장소' : '저장소'}<span className="cm-result-out" aria-hidden="true">↗</span>
                </a>
              )}
            </p>
          </section>
        )}

        {/* 요약 한 장: 발사 · 만든 과정 · 바로 가기. 넓은 화면에서는 오른쪽에서 스크롤해도 따라와요 */}
        <aside className="cm-panel cm-detail-side" aria-label="요약">
          {(!r.hidden || r.mine) && <section className="cm-side-actions" aria-label="좋아요 · 저장">
            {/* ③ 발사: 숨긴 설계도에는 두지 않아요. 누르면 넣을 곳을 고르는 창이 열려요 */}
            {!r.hidden && (
              <div className="cm-follow-side">
                <button type="button" className="cm-launch cm-follow-open" onClick={openFollow}>
                  <CmIcon name="send" size={18} />
                  내 Orbit 으로 발사
                </button>
                <p className="cm-launch-note">{r.checkCount > 0 ? `할 일 카드 1장(체크리스트 ${r.checkCount}개)과 파일로 만들어요` : '할 일 카드 1장과 파일로 만들어요'}</p>
                {r.followerCount > 0 && <p className="cm-follow-count">{r.followerCount.toLocaleString()}명이 발사했어요</p>}
                {personal && <a className="cm-side-more-btn cm-follow-personal" href={`/teams/${personal.teamId}/board`}>개인 공간 열기</a>}
              </div>
            )}
            <div className="cm-side-toggles">
              {/* 내 설계도에는 좋아요를 누를 수 없어요. 예전에 눌러 둔 것은 취소할 수 있게 버튼을 둬요 */}
              {r.mine && !r.liked ? (
                <button type="button" className="cm-toggle is-static" aria-disabled="true"
                  onClick={() => setToast({ message: '내 설계도에는 좋아요를 누를 수 없어요' })}>
                  <CmIcon name="heart" size={18} />
                  좋아요<RollNumber value={r.likeCount} />
                </button>
              ) : (
                <button type="button" className="cm-toggle" aria-pressed={r.liked} disabled={!!busy} onClick={() => toggle('like')}>
                  <CmIcon key={pop.like} name="heart" size={18} filled={r.liked} className={pop.like ? 'cm-pop' : undefined} />
                  좋아요<RollNumber value={r.likeCount} />
                </button>
              )}
              <button type="button" className="cm-toggle" aria-pressed={r.saved} disabled={!!busy} onClick={() => toggle('save')}>
                <CmIcon key={pop.save} name="bookmark" size={18} filled={r.saved} className={pop.save ? 'cm-pop' : undefined} />
                {r.saved ? '저장함' : '저장'}{r.saveCount > 0 && <span className="cm-toggle-count"><RollNumber value={r.saveCount} /></span>}
              </button>
            </div>
            <div className="cm-side-more">
              {r.mine && (
                <>
                  <Link className="cm-side-more-btn" to={`/blueprint/${r.id}/edit`}>수정</Link>
                  <button type="button" className="cm-side-more-btn is-danger" disabled={!!busy} onClick={remove}>
                    {busy === 'delete' ? '삭제 중…' : '삭제'}
                  </button>
                </>
              )}
              {!r.hidden && !r.mine && (
                <button type="button" className="cm-side-more-btn" disabled={!!busy || r.reported} onClick={openReport}>
                  {r.reported ? '신고함' : '신고'}
                </button>
              )}
            </div>
            {fail && <p className="cm-error" role="alert">{fail}</p>}
            {r.mine && <ContestEntry recipe={r} onChanged={(contests) => setR((cur) => ({ ...cur, contests }))} />}
            {contestError && <p className="cm-error" role="alert">{contestError}</p>}
          </section>}

          <section className="cm-section is-side cm-summary">
            <div className="cm-section-head"><h2>만든 과정</h2></div>
            <dl className="cm-made">
              {made.map(([label, value]) => (
                <div key={label}><dt>{label}</dt><dd>{value}</dd></div>
              ))}
            </dl>
            {used.length > 0 && (
              <div className="cm-used">
                <p className="cm-used-title">사용한 것</p>
                <dl className="cm-made">
                  {used.map(([label, names]) => (
                    <div key={label}>
                      <dt>{label}</dt>
                      <dd>
                        <button type="button" className="cm-used-link" onClick={goSetups} title={names.join(', ')}>
                          {names.slice(0, 3).join(', ')}{names.length > 3 && ` 외 ${names.length - 3}개`}
                        </button>
                      </dd>
                    </div>
                  ))}
                </dl>
              </div>
            )}
            <p className="cm-checked">
              <CmIcon name="checkCircle" size={16} />
              올릴 때 비밀 키 검사를 거쳤어요
            </p>
          </section>

          <Toc items={toc} />
        </aside>

        <div className="cm-detail-main">
          {/* 본문은 한 장의 문서. 부분 사이는 선으로만 나눠요 */}
          <div className="cm-panel cm-doc">
            {steps.length > 0 && (
              <Section id="cm-sec-steps" title={FIELD.workflow}>
                {steps.length > 1 ? (
                  <ol className={steps.every((step) => step.length <= SHORT_STEP) ? 'cm-steps is-short' : 'cm-steps'}>
                    {steps.map((step, i) => (
                      <li key={i}>
                        <span className="cm-step" aria-hidden="true">{i + 1}</span>
                        <span className="cm-step-text">{step}</span>
                      </li>
                    ))}
                  </ol>
                ) : (
                  <p className="cm-text">{r.workflow}</p>
                )}
              </Section>
            )}

            {roles.length > 0 && (
              <Section id="cm-sec-roles" title={FIELD.roles}>
                <RoleTable roles={roles} />
              </Section>
            )}

            <Section
              id="cm-sec-prompts"
              title={FIELD.prompts}
              note={r.promptCount > r.prompts.length ? `${r.promptCount.toLocaleString()}번 중 중요했던 ${r.prompts.length}개, 쓴 순서대로` : '쓴 순서대로'}
            >
              <ol className="cm-prompts">
                {r.prompts.map((p, i) => (
                  <li key={i}>
                    <span className="cm-step" aria-hidden="true">{i + 1}</span>
                    <div className="cm-prompt-body">
                      {/* 말풍선 아래 줄: 왼쪽에 결과, 오른쪽에 원문 보기 · 복사. 복사만 있으면 말풍선 안 오른쪽 위에 둬요 */}
                      <Doc text={p.body} what={`프롬프트 ${i + 1}`} below lead={p.resultNote && <p className="cm-result">→ {p.resultNote}</p>}>
                        <p className="cm-text cm-quote">{p.body}</p>
                      </Doc>
                    </div>
                  </li>
                ))}
              </ol>
            </Section>

            {stuck && (
              <Section id="cm-sec-stuck" title={FIELD.stuckNote}>
                {r.stuckNote && <p className="cm-text cm-ink-2">{r.stuckNote}</p>}
                {(r.stuckBad || r.stuckFixed) && (
                  <div className="cm-compare">
                    {r.stuckBad && (
                      <div>
                        <div className="cm-box-head"><p className="cm-box-label is-bad">{FIELD.stuckBad}</p></div>
                        <p className="cm-text cm-quote">{r.stuckBad}</p>
                      </div>
                    )}
                    {r.stuckFixed && (
                      <div>
                        <div className="cm-box-head">
                          <p className="cm-box-label is-good">{FIELD.stuckFixed}</p>
                          <CopyButton text={r.stuckFixed} what="고친 프롬프트" />
                        </div>
                        <p className="cm-text cm-quote">{r.stuckFixed}</p>
                      </div>
                    )}
                  </div>
                )}
              </Section>
            )}

            {r.setups.length > 0 && (
              <Section id="cm-sec-setups" title={FIELD.setups}>
                <ul className="cm-setups">
                  {r.setups.map((s, i) => <Setup key={i} setup={s} />)}
                </ul>
              </Section>
            )}

            {hasStack && (
              <Section id="cm-sec-stack" title="기술 스택 · 배포">
                {r.stacks.length > 0 && (
                  <ul className="cm-tags" aria-label={FIELD.stacks}>
                    {r.stacks.map((s) => <li key={s}><span className="cm-tag">{s}</span></li>)}
                  </ul>
                )}
                {(r.deployNote || r.envNames) && (
                  <dl className="cm-facts-text">
                    {r.deployNote && <div><dt>배포</dt><dd className="cm-text">{r.deployNote}</dd></div>}
                    {r.envNames && <div><dt>환경 변수</dt><dd><code className="cm-env">{r.envNames}</code></dd></div>}
                  </dl>
                )}
              </Section>
            )}
          </div>

          <Results asked={asked} mine={r.mine} recipeHidden={r.hidden} recipeId={r.id} reloadKey={resultsKey} onShown={setResultsShown} onLoaded={resultsLoaded} />
          <Comments recipeId={r.id} recipeHidden={r.hidden} canWrite={!r.hidden || r.mine} reloadKey={commentsKey} onLoaded={commentsLoaded} />
        </div>

      </div>
      {following && <FollowDialog recipeId={r.id} onDone={followed} onFail={followFailed} onClose={() => setFollowing(false)} />}
      {toast && (
        <div className="cm-toast" role="status">
          <span>{toast.message}</span>
          {toast.links?.map((l) => <a key={l.href} href={l.href} target="_blank" rel="noopener">{l.label}</a>)}
          {toast.folderId != null && (
            <button type="button" className="btn btn-primary btn-sm" disabled={toast.preparing} onClick={downloadZip}>
              {toast.preparing ? '준비 중…' : 'ZIP으로 받기'}
            </button>
          )}
        </div>
      )}
    </article>
  )
}

/** 나간 콘테스트와 받은 상 (최근 순). 상은 발표 뒤에만 와요 */
function ContestBadges({ contests }) {
  if (contests.length === 0) return null
  return (
    <ul className="cm-detail-contests" aria-label="콘테스트">
      {contests.map((c) => (
        <li key={c.id}>
          <Link to={`/contests/${c.id}`} className={c.award ? 'cm-contest-badge is-award' : 'cm-contest-badge'}>
            {c.award ? <><CmIcon name="trophy" size={14} /> {c.award} · {c.title}</> : `${c.title} 참가작`}
          </Link>
          {c.editedAfterClose && <span className="cm-muted"> 마감 뒤 고침</span>}
        </li>
      ))}
    </ul>
  )
}

/** 바로 가기. 누르면 그 부분으로 가고, 지금 보고 있는 부분을 파랗게 보여요 */
function Toc({ items }) {
  const ids = items.map(([id]) => id).join(' ')
  const spied = useCurrentSection(ids)
  // 누른 곳. 페이지 끝 가까이에 있는 부분은 제목이 위까지 못 올라와서, 직접 스크롤하기 전까지는 누른 곳을 보여요
  const [picked, setPicked] = useState(null)
  useEffect(() => {
    if (!picked) return
    const release = () => setPicked(null)
    const events = ['wheel', 'touchstart', 'keydown', 'mousedown']
    events.forEach((name) => window.addEventListener(name, release, { passive: true }))
    return () => events.forEach((name) => window.removeEventListener(name, release))
  }, [picked])
  const current = picked ?? spied

  const go = (id) => {
    const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
    document.getElementById(id)?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto', block: 'start' })
    // 이 클릭의 mousedown 은 이미 지나서 바로 풀리지 않아요
    setPicked(id)
  }
  return (
    <nav className="cm-toc" aria-label="바로 가기">
      <p className="cm-toc-title">바로 가기</p>
      <ul>
        {items.map(([id, label]) => (
          <li key={id}>
            <button type="button" aria-current={current === id ? 'true' : undefined} onClick={() => go(id)}>{label}</button>
          </li>
        ))}
      </ul>
    </nav>
  )
}

/** 화면 위쪽(140px)을 지난 마지막 부분. 맨 아래까지 내리면 마지막 부분 */
function useCurrentSection(ids) {
  const [current, setCurrent] = useState(null)
  useEffect(() => {
    const list = ids.split(' ')
    let frame = 0
    const check = () => {
      frame = 0
      let now = list[0]
      for (const id of list) {
        const el = document.getElementById(id)
        if (el && el.getBoundingClientRect().top <= 140) now = id
      }
      const root = document.documentElement
      if (window.innerHeight + window.scrollY >= root.scrollHeight - 4) now = list.at(-1)
      setCurrent(now)
    }
    const later = () => {
      if (!frame) frame = requestAnimationFrame(check)
    }
    check()
    window.addEventListener('scroll', later, { passive: true })
    window.addEventListener('resize', later)
    return () => {
      cancelAnimationFrame(frame)
      window.removeEventListener('scroll', later)
      window.removeEventListener('resize', later)
    }
  }, [ids])
  return current
}

/**
 * 역할 표. 모두 비어 있는 열은 빼고, 일부만 비면 "-" 로 보여요.
 * 좁은 화면에서는 CSS 가 역할마다 한 묶음(이름 · 값)으로 바꿔요. display 를 바꾸면 표라는 정보가 사라져서 role 을 직접 적어요
 */
function RoleTable({ roles }) {
  const columns = [
    ['역할', (r) => r.role, true],
    ['도구', (r) => r.tool],
    ['모델', (r) => r.model],
    ['생각 깊이', (r) => nameOf(EFFORTS, r.effort)],
    ['하는 일', (r) => r.note],
  ].filter(([, get, always]) => always || roles.some((r) => get(r)))
  return (
    <table className="cm-roles" role="table" aria-label="역할 나누기">
      <thead role="rowgroup">
        <tr role="row">{columns.map(([name]) => <th key={name} role="columnheader" scope="col">{name}</th>)}</tr>
      </thead>
      <tbody role="rowgroup">
        {roles.map((r, i) => (
          <tr key={i} role="row">
            {columns.map(([name, get], n) => (n === 0
              ? <th key={name} role="rowheader" scope="row">{get(r)}</th>
              : <td key={name} role="cell" data-label={name} className={get(r) ? undefined : 'is-empty'}>{get(r) || '-'}</td>))}
          </tr>
        ))}
      </tbody>
    </table>
  )
}

/** 문서(.cm-doc) 안의 부분 하나 */
function Section({ id, title, note, children }) {
  return (
    <section id={id} className="cm-section">
      <div className="cm-section-head">
        <h2>{title}</h2>
        {note && <span className="cm-muted">{note}</span>}
      </div>
      {children}
    </section>
  )
}

/** 설정 하나. 옆 칸이 좁아서 내용은 접어 두고, 내 컴퓨터에서 실행되는 것(MCP 등)만 펴 둬요 */
function Setup({ setup: s }) {
  const url = safeHref(s.url)
  const runs = RUNS_LOCALLY.has(s.kind)
  const lines = s.content ? s.content.split('\n').length : 0
  // 운영자 확인 전이거나 공개 안 된 칸. 남에게는 내용 · 링크 · 출처가 비어 와요
  const waiting = s.review === 'PENDING' || s.review === 'REJECTED'
  const masked = waiting && !s.content && !s.url
  return (
    <li>
      <p className="cm-setup-kind">{nameOf(SETUP_KINDS, s.kind) ?? s.kind}</p>
      <p className="cm-setup-name">
        {s.name}
        {waiting && !masked && <span className="cm-setup-state">{s.review === 'PENDING' ? '확인 중' : '공개 안 됨'}</span>}
      </p>
      {waiting && !masked && s.reviewReason && <p className="cm-setup-reason">{s.reviewReason}</p>}
      {s.note && <p className="cm-text cm-ink-2">{s.note}</p>}
      {masked && (
        <p className="cm-muted cm-setup-masked">
          {s.review === 'PENDING' ? '운영자가 확인하고 있어요. 확인이 끝나면 내용이 보여요' : '운영자가 공개하지 않은 내용이에요'}
        </p>
      )}
      {/* 복사해서 쓸 내용이 있을 때만 */}
      {runs && s.content && <p className="cm-warn">내 컴퓨터에서 실행돼요 · 복사하기 전에 꼭 확인하세요</p>}
      {s.content && (
        <details className="cm-setup-content" open={runs}>
          <summary>내용 보기 <span className="cm-muted">· {lines.toLocaleString()}줄</span></summary>
          <Doc text={s.content} what={s.name} doc={DOC_KINDS.has(s.kind)}>
            <pre className={runs ? 'cm-code is-dark' : 'cm-code'}>{s.content}</pre>
          </Doc>
        </details>
      )}
      {(url || s.source) && (
        <p className="cm-setup-foot">
          {url && <a href={url} target="_blank" rel="noopener noreferrer nofollow">링크 ↗</a>}
          {s.source && <span className="cm-muted">출처: {s.source}</span>}
        </p>
      )}
    </li>
  )
}

/**
 * md 로 쓴 글이면 문서 모양으로 보여 주고, "원문 보기"로 쓴 그대로(children)를 볼 수 있어요.
 * md 가 아니면 children 만. 복사는 늘 쓴 그대로를 복사해요
 */
function Doc({ text, what, lead, notes = null, doc = true, below = false, children }) {
  const md = doc && looksLikeMarkdown(text)
  const [raw, setRaw] = useState(false)
  if (below && !lead && !md) {
    return <>{notes}<Fold><div className="cm-copy-inside"><CopyButton text={text} what={what} />{children}</div></Fold></>
  }
  const body = <Fold>{md && !raw ? <div className="cm-md-box"><Markdown text={text} /></div> : children}</Fold>
  const head = (
    <div className={below ? 'cm-box-head is-below' : 'cm-box-head'}>
      {lead}
      <span className="cm-box-tools">
        {md && (
          <button type="button" className="cm-link-button" aria-pressed={raw} onClick={() => setRaw(!raw)}>
            {raw ? '문서로 보기' : '원문 보기'}
          </button>
        )}
        <CopyButton text={text} what={what} />
      </span>
    </div>
  )
  return below ? <>{notes}{body}{head}</> : <>{head}{notes}{body}</>
}

/** 단계 글이 모두 이 글자 수 안이면 만든 순서를 가로로 이어요 (세로로 두면 오른쪽이 텅 비어요) */
const SHORT_STEP = 16

/** 이 높이(px)보다 꽤 길면 접어 둬요. 조금 넘는 건 접는 게 더 번거로워서 그냥 다 보여요 */
const FOLD_AT = 360
const FOLD_SLACK = 120

/**
 * 긴 글은 접어 두고 "전체 보기"로 펼쳐요.
 * 칸 안에서 스크롤하면 휴대폰에서는 스크롤바가 안 보여 글이 잘린 것처럼 보여서 이렇게 해요
 */
function Fold({ children }) {
  const box = useRef(null)
  const [long, setLong] = useState(false)
  const [open, setOpen] = useState(false)

  useEffect(() => {
    const el = box.current
    const check = () => setLong(el.scrollHeight > FOLD_AT + FOLD_SLACK)
    check()
    // 화면 너비가 바뀌면 줄 수도 바뀌어요
    const watch = new ResizeObserver(check)
    watch.observe(el)
    return () => watch.disconnect()
  }, [children])

  const folded = long && !open
  // 접힌 동안 안 보이는 부분은 Tab 과 화면 낭독기도 건너뛰게 해요 (눌러도 안 보이는 링크에 멈추지 않게)
  useEffect(() => (folded ? hideBelow(box.current, FOLD_AT) : undefined), [folded, children])
  const toggle = () => {
    setOpen(!open)
    // 접으면 글 위쪽이 화면 밖에 있을 수 있어서 다시 보여 줘요
    if (open) box.current.scrollIntoView({ block: 'nearest' })
  }
  return (
    <>
      <div ref={box} className={folded ? 'cm-fold is-folded' : 'cm-fold'} style={folded ? { maxHeight: FOLD_AT } : undefined}>
        {children}
      </div>
      {long && (
        <button type="button" className="cm-fold-toggle" aria-expanded={open} onClick={toggle}>
          {open ? '접기' : '전체 보기'}
        </button>
      )}
    </>
  )
}

/** box 안에서 위로부터 height(px) 아래에 있는 것을 inert 로 만들어요. 돌려준 함수를 부르면 되돌려요 */
function hideBelow(box, height) {
  const hidden = []
  const walk = (parent, limit) => {
    for (const el of parent.children) {
      const { top, bottom } = el.getBoundingClientRect()
      if (top >= limit) {
        el.inert = true
        hidden.push(el)
      } else if (bottom > limit) walk(el, limit) // 걸친 것은 안쪽을 봐요
    }
  }
  const apply = () => {
    hidden.splice(0).forEach((el) => { el.inert = false })
    walk(box, box.getBoundingClientRect().top + height)
  }
  apply()
  // 너비가 바뀌면 줄 수가 달라져서 다시 골라요
  const watch = new ResizeObserver(apply)
  watch.observe(box)
  return () => {
    watch.disconnect()
    hidden.forEach((el) => { el.inert = false })
  }
}

/** 누르면 복사하고 잠깐 "복사했어요"를 보여요 */
function CopyButton({ text, what }) {
  const [state, setState] = useState('')
  const timer = useRef(0)
  useEffect(() => () => clearTimeout(timer.current), [])

  const copy = async () => {
    const ok = await copyText(text)
    setState(ok ? '복사했어요' : '복사하지 못했어요')
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setState(''), 2000)
  }
  return (
    <button type="button" className="btn btn-secondary btn-sm cm-copy" onClick={copy} aria-label={`${what} 복사`}>
      <span aria-live="polite">{state || '복사'}</span>
    </button>
  )
}
