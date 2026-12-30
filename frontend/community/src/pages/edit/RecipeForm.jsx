import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useBlocker, useNavigate, useSearchParams } from 'react-router-dom'
import { aiCheck, checkSecrets, createRecipe, getRecipe, updateRecipe } from '../../client.js'
import NicknameDialog from '../../components/NicknameDialog.jsx'
import { holdDraft, latestDraft, liveDrafts, newDraftId, removeDraft, takeDraft, writeDraft } from './draft.js'
import DraftDialog from './DraftDialog.jsx'
import { whenText } from '../list/RecipeCard.jsx'
import AiFill from './AiFill.jsx'
import OrbitImport from './OrbitImport.jsx'
import Field, { Choice, FormContext, idOf } from './Field.jsx'
import ImageField from './ImageField.jsx'
import RoleField from './RoleField.jsx'
import SetupField from './SetupField.jsx'
import TagField from './TagField.jsx'
import { linkProblem } from '../../lib/links.js'
import { reconcilePhotos } from '../../lib/photos.js'
import ContestPick from '../contest/ContestPick.jsx'
import { openEntryOf, syncContest } from '../contest/ContestEntry.jsx'
import { FIELD } from '../../lib/labels.js'
import {
  CATEGORIES, COUNT_MAX, EFFORTS, EXPERIENCES, MAX, MODELS, OPTIONAL_TOTAL, PLANS, PROMPT_MAX, SETUP_KINDS, STACKS, TOOLS,
  fieldKey, hasResult, labelOf, modelsFor, newPrompt, newRole, newSetup, optionalCount, ownerOf, toForm, toPayload, validate, valueAt, withKeys, withRoleTags,
} from './form.js'
import './edit.css'

// 비밀 키 검사는 10분에 60번까지예요. 쓰는 동안에는 손을 멈추고 3초 뒤, 15초에 한 번까지만 물어봐요
const CHECK_IDLE = 3000
const CHECK_GAP = 15000
const UNSURE_RETRY = '잠시 뒤 다시 눌러 주세요. 검사가 끝나면 체크할 수 있어요.'
// kind 는 서버가 주는 보여 줄 이름이에요 ("GitHub 토큰")
const personal = ({ kind }) => kind === '전화번호' || kind === '이메일 주소'
const validFinding = (f) => f && typeof f.field === 'string' && f.field && Number.isInteger(f.line) && f.line > 0
  && ['PERSONAL', 'SECRET', 'DANGEROUS'].includes(f.kind) && typeof f.quote === 'string' && f.quote.trim()
  && typeof f.message === 'string' && f.message.trim()
const secretText = ({ level, kind }) => (level === 'WARN'
  ? personal({ kind }) ? `${kind}로 보이는 값이 있어요. 공개해도 되는지 확인해 주세요.`
    : '비밀번호나 키일 수 있어요. 진짜 값이면 지우고, 아니면 올리기 버튼 위에서 체크해 주세요.'
  : `${kind ? `${kind} 같아요` : '비밀 키로 보이는 값이 있어요'}. 지워야 올릴 수 있어요.`)

/** 글이 바뀌었는지 견줄 때와 임시 저장에 써요. 화면에서만 쓰는 key 는 빼요 */
const textOf = (form) => JSON.stringify(form, (k, v) => (k === 'key' ? undefined : v))

// 서버는 글에 안 붙은 사진을 올린 지 하루 뒤 지워요. 불러올 때 이보다 오래된 사진은 빼요
const PHOTO_KEEP_MS = 23 * 3_600_000

/** 임시 저장할 사진: 다 올라간 것만, 번호 · 주소 · 올린 때 */
const photosOf = (images, seen) => images.filter((i) => i.status === 'done' && i.token)
  .map(({ token, url, thumb }) => ({ token, url: url?.startsWith('blob:') ? thumb ?? null : url, at: seen.get(token) ?? null }))
/** 임시 저장한 사진 → 사진 칸 */
const imagesOf = (photos) => photos.map(({ token, url }) => ({ key: token, token, url: url?.startsWith('blob:') ? null : url, status: 'done' }))
/** 글 · 사진 · 고른 콘테스트를 한 줄로 (바뀌었는지 견줄 때) */
const snapOf = (text, images, contestPick) => `${text}|${images.filter((i) => i.token).map((i) => i.token).join()}|${contestPick ?? ''}`

/** 'prompts[0].body' 자리의 값만 바꾼 새 글 */
function withValue(form, field, value) {
  const [, list, index, part] = /^(\w+)\[(\d+)\]\.(\w+)$/.exec(field) ?? []
  if (!list) return { ...form, [field]: value }
  return { ...form, [list]: form[list].map((row, i) => (i === Number(index) ? { ...row, [part]: value } : row)) }
}

function focusSummary(ref) {
  ref.current?.focus({ preventScroll: true })
  ref.current?.scrollIntoView({ block: 'center' })
}

/** 접힌 칸을 펴고 찾은 글자를 골라요. 글자가 없으면 그 줄을 골라요 */
function goTo({ field, line, quote }) {
  const el = document.getElementById(idOf(ownerOf(field)))
  if (!el || el.matches(':disabled')) return false
  const fold = el.closest('details')
  if (fold) fold.open = true
  el.focus({ preventScroll: true })
  // 설정 내용은 바깥 칸이 스크롤돼요. 그 칸을 가운데 두고, 안에서 그 줄로 가요
  const box = el.closest('.cm-edit-code')
  const target = box ?? el
  target.scrollIntoView({ block: 'center' })
  if (!window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    target.animate([
      { outline: '4px solid var(--accent)', outlineOffset: '3px' },
      { outline: '4px solid transparent', outlineOffset: '3px' },
    ], 1200)
  }
  if (el.tagName === 'INPUT' && quote && el.selectionStart !== null) {
    const at = el.value.indexOf(quote)
    if (at >= 0) el.setSelectionRange(at, at + quote.length)
  }
  if (!line || el.tagName !== 'TEXTAREA') return true
  const lines = el.value.split('\n')
  const start = lines.slice(0, line - 1).reduce((sum, text) => sum + text.length + 1, 0)
  const current = lines[line - 1] ?? ''
  const at = quote ? el.value.indexOf(quote, start) : -1
  if (at >= 0 && (quote.includes('\n') || at + quote.length <= start + current.length)) {
    el.setSelectionRange(at, at + quote.length)
  } else el.setSelectionRange(start, start + current.length)
  const row = box?.querySelector('pre')?.children[line - 1]
  if (row) box.scrollTop = row.offsetTop - box.clientHeight / 2
  else el.scrollTop = (el.selectionStart / (el.value.length || 1)) * el.scrollHeight - el.clientHeight / 2
  return true
}

/** 올리기(recipe 없음) · 고치기. 다른 창에서 쓰고 있는 글을 가려낸 뒤에 그려요 */
export default function RecipeForm(props) {
  const [live, setLive] = useState(null)
  useEffect(() => {
    let on = true
    liveDrafts().then((ids) => on && setLive(ids))
    return () => { on = false }
  }, [])
  return live && <Form {...props} live={live} />
}

function Form({ recipe = null, userId, live }) {
  const navigate = useNavigate()
  const recipeId = recipe?.id
  // 이 브라우저에 남은 임시 저장. 있으면 먼저 "불러올까요?"를 물어요 (그 전에는 처음 글을 보여 줘요)
  const [pending, setPending] = useState(() => latestDraft(userId, recipeId, live))
  const [draftId] = useState(newDraftId)
  useEffect(() => holdDraft(draftId), [draftId])
  const [original] = useState(() => textOf(toForm(recipe ?? undefined)))
  const [form, setForm] = useState(() => toForm(recipe ?? undefined))
  const [firstImages] = useState(() => imagesOf(recipe?.images ?? []))
  const [images, setImages] = useState(firstImages)
  const [restored, setRestored] = useState(null) // 불러온 임시 저장 { baseUpdatedAt, dropped }
  const baseUpdatedAt = restored?.baseUpdatedAt ?? recipe?.updatedAt
  const [conflict, setConflict] = useState(false)
  const [draftFailed, setDraftFailed] = useState(false)
  const [savedAt, setSavedAt] = useState(null) // "임시저장"을 누른 때
  // 사진을 처음 본 때 (올린 때 대신). 올린 글의 사진은 지워지지 않으니 넣지 않아요
  const photoSeen = useRef(new Map(firstImages.map((p) => [p.token, null])))
  const [openSetup, setOpenSetup] = useState(null) // 펴 둔 설정의 key
  const [undo, setUndo] = useState(null) // { form, message } 방금 삭제한 것 되돌리기

  const [tried, setTried] = useState(false)
  const [secrets, setSecrets] = useState(null) // { form, list } 검사한 글과 결과
  const [rejected, setRejected] = useState(null) // { form, list } 서버가 받지 않은 칸
  // "진짜 키가 아니에요"로 확인한 애매한 값의 열쇠 (form.js 의 warningKey). 임시 저장 · 로그에는 남기지 않아요
  const [confirmed, setConfirmed] = useState(() => new Set())
  const [checkTurn, setCheckTurn] = useState(0) // 검사가 실패했을 때 다시 해 보게 하는 번호
  const [failure, setFailure] = useState(null)
  const [busy, setBusy] = useState(false)
  const [asking, setAsking] = useState(null)
  // 콘테스트(V76): 진행 중인 회차에 나가 있으면 그 회차가 처음 값. 레시피를 저장한 다음 따로 반영해요
  // 새 글을 콘테스트 화면의 "설계도 올리고 참가하기"(/new?contest=번호)로 열었으면 그 콘테스트를 미리 골라 둬요
  const [params] = useSearchParams()
  const [contestBefore] = useState(() => openEntryOf(recipe)?.id ?? null)
  const [firstPick] = useState(() => contestBefore ?? (recipe ? null : Number(params.get('contest')) || null))
  const [contestPick, setContestPick] = useState(firstPick)
  const [summaryTurn, setSummaryTurn] = useState(0)

  const text = useMemo(() => textOf(form), [form])
  const snap = snapOf(text, images, contestPick)
  const [firstSnap] = useState(snap)
  // 마지막으로 "임시저장"한(또는 그것을 불러온) 상태. 지금과 다르면 나갈 때 물어요
  const [savedSnap, setSavedSnap] = useState(firstSnap)
  // 처음 상태(빈 글 · 올린 글)와 같으면 저장할 것이 없어요. 불러온 뒤 "처음부터 쓰기"를 눌러도 임시저장한 글을 빈 글로 덮지 않아요
  const dirty = snap !== firstSnap && snap !== savedSnap
  const leaving = useRef(false) // 올린 뒤 상세로 갈 때는 묻지 않아요
  const mounted = useRef(false)
  const summary = useRef(null)
  const aiSummary = useRef(null)
  const controller = useRef(null)
  const accepted = useRef(new Set())
  const allowedWithoutAi = useRef(null)
  const [aiFailure, setAiFailure] = useState(null)
  const [reading, setReading] = useState(false)
  const [review, setReview] = useState(null)
  const resetReview = () => {
    accepted.current.clear()
    allowedWithoutAi.current = null
    setAiFailure(null)
    setReview(null)
  }
  useEffect(() => {
    allowedWithoutAi.current = null
    setAiFailure(null)
  }, [text])
  useEffect(() => {
    if (aiFailure) focusSummary(aiSummary)
  }, [aiFailure])
  const visible = review?.text === text ? review.findings : []
  useEffect(() => {
    if (review?.findings.length && !goTo(review.findings[0])) focusSummary(aiSummary)
  }, [review])
  const afterRender = useRef(null) // 다음에 그린 뒤 할 일 (새로 생긴 칸으로 가기)
  const check = useRef({ turn: 0, at: 0, text: pending ? null : original })

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
      controller.current?.abort()
    }
  }, [])

  useEffect(() => {
    afterRender.current?.()
    afterRender.current = null
  })

  const draftOf = () => {
    for (const i of images) if (i.token && !photoSeen.current.has(i.token)) photoSeen.current.set(i.token, Date.now())
    return { form: JSON.parse(text), images: photosOf(images, photoSeen.current), contestPick, contestBefore, baseUpdatedAt, savedAt: Date.now() }
  }

  // 자동 저장(auto): 바뀔 때마다 몰래 저장해요. 탭이 닫히거나 출입증이 끝나 갑자기 로그인 화면으로 가도 남게요.
  // "불러올까요?"에 답하기 전에는 저장하지 않아요 (남은 것을 덮어쓰지 않게)
  useEffect(() => {
    if (pending || leaving.current) return
    if (snap === firstSnap || snap === savedSnap) {
      removeDraft(userId, recipeId, draftId, 'auto')
      setDraftFailed(false)
    } else {
      setDraftFailed(!writeDraft(userId, recipeId, draftId, draftOf(), 'auto'))
    }
  }, [snap, pending])

  /** "임시저장" 버튼 · 나갈 때 "임시저장하고 나가기" */
  const saveDraft = () => {
    const ok = writeDraft(userId, recipeId, draftId, draftOf(), 'saved')
    if (ok) {
      removeDraft(userId, recipeId, draftId, 'auto')
      setSavedSnap(snap)
      setSavedAt(Date.now())
    }
    setDraftFailed(!ok)
    return ok
  }

  const loadDraft = () => {
    resetReview()
    const kept = (pending.images ?? []).filter((p) => p.at == null || Date.now() - p.at < PHOTO_KEEP_MS)
    for (const p of kept) photoSeen.current.set(p.token, p.at ?? null)
    // 역할 칸이 없던 예전 임시 저장: 고치기에서는 올린 글의 역할을, 새 글은 빈 목록을 써요
    // 카테고리 칸이 없던 예전 임시 저장도 같아요. 둘은 따로 봐요
    let saved = 'roles' in pending.form ? pending.form : { ...pending.form, roles: recipe?.roles ?? [] }
    if (!('category' in saved)) saved = { ...saved, category: recipe?.category ?? '' }
    const next = toForm(saved)
    const nextImages = pending.images ? imagesOf(kept) : images // 예전 임시 저장에는 사진이 없어요
    // 새 글은 주소를 우선하고, 고칠 때는 저장 뒤 바뀐 참가 상태를 지켜요
    const nextPick = !recipe
      ? firstPick ?? pending.contestPick ?? null
      : 'contestBefore' in pending && (pending.contestBefore ?? null) === contestBefore && 'contestPick' in pending
        ? pending.contestPick
        : contestBefore
    setForm(next)
    setImages(nextImages)
    setContestPick(nextPick)
    setConfirmed(new Set())
    // 버튼으로 저장한 것이면 그대로 나가도 돼요. 자동 저장(갑자기 닫힘)에서 불러왔거나, 묻는 동안 다른 창이 가져갔으면 나갈 때 물어요
    const mine = takeDraft(userId, recipeId, pending.id, draftId)
    if (mine && pending.kind === 'saved') setSavedSnap(snapOf(textOf(next), nextImages, nextPick))
    setRestored({ baseUpdatedAt: pending.baseUpdatedAt, dropped: (pending.images?.length ?? 0) - kept.length, legacy: !pending.images })
    setPending(null)
  }

  const skipDraft = () => {
    removeDraft(userId, recipeId, pending.id, 'saved')
    removeDraft(userId, recipeId, pending.id, 'auto')
    setPending(null)
  }

  // 커뮤니티 안에서 다른 화면으로 갈 때(링크 · 메뉴 · 뒤로 가기) 저장 안 한 것이 있으면 물어요
  const blocker = useBlocker(({ currentLocation, nextLocation }) => dirty && !leaving.current
    && currentLocation.pathname !== nextLocation.pathname)
  const [leaveFailed, setLeaveFailed] = useState(false)
  const stay = () => {
    setLeaveFailed(false)
    blocker.reset()
  }
  const leave = (save) => {
    if (save && !saveDraft()) return setLeaveFailed(true) // 저장을 못 했으면 나가지 않아요 (묻는 창에 이유가 보여요)
    if (!save) removeDraft(userId, recipeId, draftId, 'auto')
    blocker.proceed()
  }

  // 탭을 닫거나 새로고침할 때는 브라우저가 자기 문구로 물어요 (우리 문구는 못 넣어요). 자동 저장은 남아요
  useEffect(() => {
    if (!dirty) return undefined
    const warn = (e) => {
      e.preventDefault()
      e.returnValue = ''
    }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  // 같은 글이 입력 오류로 거절되면 바뀔 때까지 자동 검사를 쉬어요
  const runCheck = async () => {
    const turn = ++check.current.turn
    check.current.at = Date.now()
    const list = await checkSecrets(toPayload(form, [])).catch((err) => {
      if (turn === check.current.turn) {
        if (err.status === 400) check.current.text = text
        if (err.status === 429) check.current.at = Date.now() + 60000 - CHECK_GAP
      }
      throw err
    })
    if (turn === check.current.turn) {
      check.current.text = text
      setSecrets({ form, list })
      // 지금 결과에 없는 확인은 지워요 (지웠다가 다시 넣은 값은 다시 체크해요)
      const live = new Set(withKeys(form, list).filter((s) => s.level === 'WARN').map((s) => s.key))
      setConfirmed((now) => (now.size === 0 ? now : new Set([...now].filter((key) => live.has(key)))))
      // 서버가 "검사가 안 끝났다"고 했던 칸 목록은 이제 검사 결과와 같은 줄이라 지워요
      setRejected((now) => (now?.unsure ? null : now))
      setFailure((now) => (now === UNSURE_RETRY ? null : now))
    }
    return list
  }

  // 쓰는 동안 미리 검사해요. 실패하면 간격 뒤에 다시 해 봐요 (올릴 때 서버가 다시 봐요).
  // 임시 저장을 불러올지 묻는 동안에는 하지 않아요
  useEffect(() => {
    if (pending || busy || text === check.current.text) return undefined
    const wait = Math.max(CHECK_IDLE, check.current.at + CHECK_GAP - Date.now())
    const timer = setTimeout(() => runCheck().catch((err) => {
      if (err.status !== 401 && mounted.current) setCheckTurn((n) => n + 1)
    }), wait)
    return () => clearTimeout(timer)
  }, [text, busy, pending, checkTurn])

  const change = (field, value) => {
    setForm((f) => withValue(f, field, value))
    setUndo(null)
    setFailure(null)
  }

  const addRow = (list, row, part) => {
    const index = form[list].length
    change(list, [...form[list], row])
    afterRender.current = () => document.getElementById(idOf(`${list}[${index}].${part}`))?.focus()
  }

  const addSetup = (kind) => {
    const row = newSetup({ kind })
    setOpenSetup(row.key)
    addRow('setups', row, 'name')
  }

  const addRole = (name) => {
    const row = newRole({ role: name })
    addRow('roles', row, name ? 'tool' : 'role')
  }

  const removeRow = (list, index) => {
    const { key, kind, ...written } = form[list][index]
    change(list, form[list].filter((_, i) => i !== index))
    if (Object.values(written).some(Boolean)) setUndo({ form, message: `${labelOf(list)} ${index + 1}번을 삭제했어요.` })
    afterRender.current = () => document.getElementById(idOf(`${list}-add`))?.focus()
  }

  // 글 · 사진 · 고른 콘테스트를 모두 처음으로. "되돌리기"를 누르면 셋 다 돌아와요
  const startOver = () => {
    resetReview()
    setForm(toForm(recipe ?? undefined))
    setImages(firstImages)
    setContestPick(firstPick)
    setConfirmed(new Set())
    setUndo({ form, images, restored, contestPick, message: recipe ? '올린 글로 되돌렸어요.' : '쓰던 글을 비웠어요.' })
    setRestored(null)
    setConflict(false)
    setTried(false)
  }

  // 알려 준 뒤로 그 칸을 고쳤으면 더 보여 주지 않아요. 사진은 form 밖에 있어서 올린 사진 목록으로 견줘요
  const tokens = images.map((i) => i.token).join()
  // 도구 · 모델 칸은 역할에서 더해진 것까지 합친 값으로 견줘요 (역할을 고치면 "합쳐 10개" 오류가 사라지게)
  const tagsOf = (f, field) => withRoleTags(f)[field].join('\0')
  const still = (result) => (result?.list ?? []).filter(({ field }) => {
    if (field.startsWith('imageTokens')) return result.tokens === tokens
    if (field === 'tools' || field === 'models') return tagsOf(result.form, field) === tagsOf(form, field)
    return valueAt(result.form, field) === valueAt(form, field)
  })
  const keyed = useMemo(() => (secrets ? { ...secrets, list: withKeys(secrets.form, secrets.list) } : null), [secrets])
  const found = still(keyed).map((s) => ({ ...s, message: secretText(s) }))
  const needsSite = contestPick != null && contestPick !== contestBefore
  const problems = [...(tried ? validate(form, images, needsSite) : []), ...still(rejected), ...found.filter((s) => s.level === 'BLOCK')]
  const warnings = found.filter((s) => s.level === 'WARN')
  const tooMany = warnings.length >= 100
  const confirmLabel = warnings.every(personal) ? '공개해도 되는 값이에요'
    : warnings.some(personal) ? '비밀번호나 키가 아니고, 공개해도 되는 값이에요' : '진짜 비밀번호나 키가 아니에요'
  const unconfirmed = warnings.filter((s) => !s.key || !confirmed.has(s.key))
  const confirmAll = (on) => setConfirmed((now) => {
    const next = new Set(now)
    for (const s of warnings) if (s.key) (on ? next.add(s.key) : next.delete(s.key))
    return next
  })
  const notes = [...problems, ...warnings]
  const fieldNotes = [
    ...problems,
    ...warnings.map((n) => ({ ...n, confirmed: confirmed.has(n.key) })),
    ...visible.map((n) => ({ ...n, level: 'WARN', ai: true })),
  ]
  const notesOf = (field) => fieldNotes.filter((n) => ownerOf(n.field) === field)
  const backToSummary = (ai) => focusSummary(ai ? aiSummary : summary)

  // "Orbit 팀에서 가져오기" · "AI에게 정리 맡기기"가 채운 글. 되돌릴 수 있게 둬요
  const fillForm = (next, message) => {
    setUndo({ form, message })
    setForm(next)
    setFailure(null)
  }

  const showSummary = () => setSummaryTurn((turn) => turn + 1)
  useEffect(() => {
    if (!summaryTurn) return
    const first = problems[0] ?? unconfirmed[0]
    if (tooMany || rejected?.unsure || !first || !goTo(first)) focusSummary(summary)
  }, [summaryTurn])

  const readWithAi = async (payload) => {
    const request = new AbortController()
    controller.current = request
    setReading(true)
    const timer = setTimeout(() => request.abort(), 30000)
    try {
      const result = await aiCheck(payload, request.signal)
      if (!request.signal.aborted && result?.status === 'DONE' && typeof result.partial === 'boolean'
        && Array.isArray(result.findings) && result.findings.every((f) => validFinding(f) && typeof valueAt(payload, f.field) === 'string')) {
        return result
      }
    } catch (err) {
      if (err.status === 401 || err.code === 'COMMUNITY_SECRET_FOUND') throw err
    } finally {
      clearTimeout(timer)
      controller.current = null
      setReading(false)
    }
    return null
  }

  const submit = async (overwrite = false) => {
    if (busy) return
    setTried(true)
    setFailure(null)
    setRejected(null)
    if (images.some((i) => i.status === 'uploading')) return setFailure('사진을 올리는 중이에요. 다 올라간 뒤 다시 눌러 주세요.')

    setBusy(true)
    let payload
    try {
      let picked = images
      let base = baseUpdatedAt
      if (overwrite) {
        const latest = await getRecipe(recipeId)
        const originalTokens = new Set([...photoSeen.current].filter(([, at]) => at == null).map(([token]) => token))
        picked = reconcilePhotos(images, originalTokens, latest.images)
        setImages(picked)
        base = latest.updatedAt
      }
      if (validate(form, picked, needsSite).length > 0) return showSummary()
      payload = toPayload(form, picked.map((i) => i.token))
      if (recipe) payload.baseUpdatedAt = base
      // 지금 글을 이미 검사했으면 그 결과를 써요 (닉네임 창을 거쳐 다시 눌러도 검사 횟수를 낭비하지 않아요).
      // 규칙 검사를 못 하면 null 로 두고 AI 를 부르지 않아요.
      let list = secrets?.form === form ? secrets.list : null
      if (!list) {
        list = await runCheck().catch((err) => {
          if (err.status === 401) throw err
          return null
        })
      }
      if (list?.some((s) => s.level === 'BLOCK')) return showSummary()
      const warns = list ? withKeys(form, list).filter((s) => s.level === 'WARN') : []
      // 확인 안 한 애매한 값이 있으면 멈춰요
      if (warns.length >= 100 || warns.some((s) => !s.key || !confirmed.has(s.key))) return showSummary()
      // 확인한 곳을 칸:줄 로 알려요. 검사를 못 했으면 빈 목록을 보내서 서버가 정해요
      payload.confirmedWarnings = [...new Set(warns.map((s) => `${s.field}:${s.line}`))]
      if (!mounted.current) return
      if (!(recipe && text === original) && allowedWithoutAi.current !== text) {
        setAiFailure(null)
        const result = list === null ? null : review?.text === text ? review : await readWithAi(payload)
        if (!mounted.current) return
        if (!result) return setAiFailure({ text, overwrite })
        const findings = result.findings.map((f) => ({ ...f, key: `${fieldKey(form, f.field)}\0${f.quote}` }))
          .filter((f) => !accepted.current.has(f.key))
        setReview({ text, findings, partial: result.partial, overwrite })
        if (findings.length) return
      }

      const { id } = recipe ? await updateRecipe(recipeId, payload) : await createRecipe(payload)
      removeDraft(userId, recipeId, draftId, 'saved')
      removeDraft(userId, recipeId, draftId, 'auto')
      leaving.current = true
      // 레시피는 저장됐어요. 콘테스트에 못 내면 상세에서 이유를 보여 줘요
      const contestError = await syncContest(id, contestBefore, contestPick)
      if (mounted.current) navigate(`/blueprint/${id}`, { replace: true, state: contestError ? { contestError } : undefined })
    } catch (err) {
      if (err.code === 'COMMUNITY_EDIT_CONFLICT') setConflict(true)
      else if (err.code === 'COMMUNITY_NICKNAME_REQUIRED') setAsking({ overwrite })
      else if (err.code === 'COMMUNITY_SECRET_UNSURE') {
        // 미리 검사를 못 한 채 올렸을 때예요. 칸 목록과 안내를 따로 보여 줘요
        setRejected({
          form, tokens: payload.imageTokens.join(), unsure: true,
          list: (err.fields ?? []).map(({ field, reason }) => ({ field, message: reason })),
        })
        setFailure(UNSURE_RETRY)
        showSummary()
      } else if (payload && err.fields?.length > 0) {
        setRejected({ form, tokens: payload.imageTokens.join(), list: err.fields.map(({ field, reason }) => ({ field, message: reason })) })
        showSummary()
      } else setFailure(err.message)
    } finally {
      setBusy(false)
    }
  }


  const blocked = found.some((s) => s.level === 'BLOCK')
  const confirmAi = recipe ? '확인했어요, 그대로 저장하기' : '확인했어요, 그대로 올리기'
  const submitDisabled = busy || blocked || tooMany || unconfirmed.length > 0 || visible.length > 0
  const submitReason = blocked ? 'cm-edit-blocked' : tooMany ? undefined
    : unconfirmed.length > 0 ? 'cm-edit-unsure' : visible.length > 0 ? 'cm-edit-ai' : undefined
  // 지금 글을 검사한 결과가 있을 때만 "발견 안 됨"이라고 해요
  const checkedNow = secrets?.form === form
  const secretCount = found.filter((s) => s.level === 'BLOCK').length
  const written = form.prompts.filter((p) => p.body.trim()).length
  const merged = withRoleTags(form)
  const linkedTools = merged.tools.filter((t) => !form.tools.some((x) => x.trim().toLowerCase() === t.toLowerCase()))
  const linkedModels = merged.models.filter((m) => !form.models.some((x) => x.trim().toLowerCase() === m.toLowerCase()))
  const checklist = [
    ['제목', !!form.title.trim()],
    ['카테고리', !!form.category],
    [needsSite ? '결과물 (사이트 링크)' : '결과물 (링크나 사진)', needsSite ? !linkProblem(form.siteUrl) : hasResult(form, images)],
    [`프롬프트 ${written}개`, written > 0],
    ['도구 · 모델', merged.tools.length > 0 && merged.models.length > 0],
  ]
  const kinds = new Set(form.setups.map((s) => s.kind))
  const notesOfSetup = (i) => fieldNotes.filter((n) => n.field.startsWith(`setups[${i}].`))

  const openKind = (kind) => {
    const i = form.setups.findIndex((s) => s.kind === kind)
    setOpenSetup(form.setups[i].key)
    afterRender.current = () => document.getElementById(idOf(`setups[${i}]`))?.focus()
  }

  return (
    <FormContext.Provider value={{ form, change, notesOf, backToSummary }}>
      <form className="cm-edit" onSubmit={(e) => e.preventDefault()} noValidate aria-labelledby="cm-edit-heading">
        <header className="cm-edit-head">
          <nav aria-label="위치" className="cm-edit-crumb">
            <Link to="/">설계도</Link> <span aria-hidden="true">›</span> {recipe ? '수정' : '올리기'}
          </nav>
          <h1 id="cm-edit-heading">{recipe ? '설계도 수정' : '설계도 올리기'}</h1>
          <p>결과물과 만든 과정을 같이 올려요. 필수 칸만 채우면 되고, 나머지는 채운 칸만 설계도에 보여요.</p>
        </header>

        {restored && (
          <div className="cm-edit-notice" role="status">
            <p>
              {recipe ? '고치던 글을 불러왔어요.' : '만들던 글을 불러왔어요.'}
              {restored.legacy && (recipe ? ' 사진은 올린 글의 것이에요.' : ' 사진은 다시 골라 주세요.')}
              {restored.dropped > 0 && ` 하루가 지난 사진 ${restored.dropped}장은 다시 골라 주세요.`}
              {recipe && restored.baseUpdatedAt !== recipe.updatedAt && ' 그 사이에 올린 글이 바뀌었으니 확인해 주세요.'}
            </p>
            <button type="button" className="btn btn-surface btn-sm" disabled={busy} onClick={startOver}>{recipe ? '올린 글로 되돌리기' : '처음부터 쓰기'}</button>
          </div>
        )}

        <section className="cm-quick" aria-labelledby="cm-quick-heading">
          <div className="cm-quick-intro">
            <h2 id="cm-quick-heading">빠르게 채우기</h2>
            <p>다 직접 쓰지 않아도 돼요. 편한 쪽으로 빈 칸을 먼저 채우고 고쳐 주세요.</p>
          </div>
          <OrbitImport form={form} onFill={fillForm} disabled={busy} />
          <AiFill form={form} onFill={fillForm} disabled={busy} />
        </section>

        <div className="cm-edit-layout">
          <fieldset disabled={busy} className="cm-edit-main">
            <section aria-labelledby="cm-edit-s-result">
              <h2 id="cm-edit-s-result">결과물 <Need /></h2>
              <Field field="title" label="제목" required max={MAX.title} placeholder="무엇을 만들었나요?" />
              <Choice field="category" label={FIELD.category} options={CATEGORIES} required />
              <p className="cm-edit-hint">{needsSite ? '콘테스트에 내려면 사이트 링크를 꼭 넣어 주세요.' : '사이트 링크, 저장소 링크, 사진 중 하나는 꼭 넣어 주세요.'}</p>
              <Field field="siteUrl" label="사이트 링크" required={needsSite} type="url" max={MAX.siteUrl} placeholder="https://" wide={false} />
              <Field field="repoUrl" label="저장소 링크" type="url" max={MAX.repoUrl} placeholder="https://github.com/…" wide={false} />
              <ImageField images={images} setImages={setImages} hidden={recipe?.hidden} recipeSaved={!!recipe} />
            </section>

            <section aria-labelledby="cm-edit-s-prompts">
              <h2 id="cm-edit-s-prompts">프롬프트 <Need /></h2>
              <p className="cm-edit-hint">다 올릴 필요 없어요. 중요했던 것만 쓴 순서대로 적어 주세요. md 파일로 시켰다면 "md 파일 불러오기"로 넣을 수 있어요.</p>
              <ol className="cm-edit-prompts">
                {form.prompts.map((prompt, i) => (
                  <li key={prompt.key} aria-label={`프롬프트 ${i + 1}`}>
                    <span className="cm-edit-prompt-number" aria-hidden="true">{i + 1}</span>
                    <div className="cm-edit-prompt-body">
                      <Field field={`prompts[${i}].body`} label={`프롬프트 ${i + 1} 내용`} hideLabel required file max={PROMPT_MAX.body} rows={3} placeholder="AI 에게 쓴 그대로 붙여 넣어 주세요" />
                      <Field field={`prompts[${i}].resultNote`} label="결과" max={PROMPT_MAX.resultNote} rows={1} placeholder="어떤 결과가 나왔나요? (선택)" />
                    </div>
                    {form.prompts.length > 1 && (
                      <button type="button" className="btn btn-ghost btn-sm" aria-label={`프롬프트 ${i + 1} 삭제`} onClick={() => removeRow('prompts', i)}>삭제</button>
                    )}
                  </li>
                ))}
              </ol>
              {form.prompts.length < COUNT_MAX.prompts && (
                <button id={idOf('prompts-add')} type="button" className="btn btn-secondary cm-edit-add" onClick={() => addRow('prompts', newPrompt(), 'body')}>+ 프롬프트 추가</button>
              )}
            </section>

            <section aria-labelledby="cm-edit-s-how">
              <h2 id="cm-edit-s-how">만든 과정</h2>
              <TagField field="tools" label={FIELD.tools} required suggestions={TOOLS} linked={linkedTools} />
              {/* 고른 도구에서 쓸 수 있는 모델만 보여요 (고르기 전에는 안 펼쳐요). 이미 고른 다른 모델은 직접 쓴 것처럼 남아요 */}
              <TagField field="models" label={FIELD.models} required
                hint={merged.tools.length > 0 ? '여러 개면 모두 골라 주세요.' : '도구를 고르면 쓸 수 있는 모델이 나와요.'}
                suggestions={merged.tools.length > 0 ? modelsFor(merged.tools) : []} known={MODELS} linked={linkedModels} />
              <div className="cm-edit-choices">
                <Choice field="effort" label={FIELD.effort} options={EFFORTS} />
                <Choice field="plan" label={FIELD.plan} options={PLANS} />
                <Choice field="experience" label={FIELD.experience} options={EXPERIENCES} />
              </div>
              <div className="cm-edit-thirds">
                <Field field="durationNote" label={FIELD.durationNote} max={MAX.durationNote} placeholder="예: 주말 이틀" />
                <Field field="promptCount" label={FIELD.promptCount} inputMode="numeric" placeholder="예: 84" />
                <Field field="costNote" label={FIELD.costNote} max={MAX.costNote} placeholder="예: 약 3천 원" />
              </div>
              <p className="cm-edit-hint">시킨 전체 횟수는 올린 프롬프트 개수가 아니라, 처음부터 끝까지 AI 에게 모두 몇 번 시켰는지예요. 대략도 괜찮아요.</p>
              <Field field="workflow" label={FIELD.workflow} max={MAX.workflow} rows={2} placeholder="예: 화면부터 만들고 → 서버 붙이고 → 배포" />
            </section>

            <section aria-labelledby="cm-edit-s-roles">
              <h2 id="cm-edit-s-roles">{FIELD.roles} <Optional /></h2>
              <p className="cm-edit-hint">AI 여러 개에 일을 나눠 맡겼다면 누가 무엇을 했는지 적어 주세요. 2줄부터 '멀티 에이전트'로 표시돼요.</p>
              <RoleField onAdd={addRole} onRemove={(i) => removeRow('roles', i)} />
            </section>

            <section aria-labelledby="cm-edit-s-setups">
              <h2 id="cm-edit-s-setups">{FIELD.setups} <Optional /></h2>
              <p className="cm-edit-hint">MCP, 스킬, 규칙 파일처럼 같이 쓴 것을 종류별로 더해요. 붙여 넣은 내용은 올리기 전에 비밀 키를 검사해요.</p>
              <p className="cm-edit-hint">MCP · 스킬 · 플러그인 · 규칙 파일 · 서브에이전트의 내용과 링크는 운영자가 확인한 뒤 다른 사람에게 보여요.</p>
              <div className="cm-edit-tags" role="group" aria-label="설정 종류">
                {SETUP_KINDS.map(([kind, name], n) => (kinds.has(kind) ? (
                  <button key={kind} id={n === 0 ? idOf('setups-add') : undefined} type="button" className="cm-edit-tag" aria-pressed="true" aria-label={`${name} 설정 열기`} onClick={() => openKind(kind)}>
                    <span aria-hidden="true">✓</span> {name}
                  </button>
                ) : (
                  <button key={kind} id={n === 0 ? idOf('setups-add') : undefined} type="button" className="cm-edit-tag" aria-label={`${name} 추가`} disabled={form.setups.length >= COUNT_MAX.setups} onClick={() => addSetup(kind)}>
                    <span aria-hidden="true">+</span> {name}
                  </button>
                )))}
              </div>
              {form.setups.length > 0 && (
                <ul className="cm-edit-setups">
                  {form.setups.map((setup, i) => (
                    <SetupField
                      key={setup.key}
                      setup={setup}
                      index={i}
                      open={openSetup === setup.key}
                      // 하나를 펴면 다른 것은 접혀요
                      onToggle={(open) => setOpenSetup((now) => (open ? setup.key : now === setup.key ? null : now))}
                      notes={notesOfSetup(i)}
                      checked={checkedNow}
                      onRemove={() => removeRow('setups', i)}
                      onAddSame={form.setups.length < COUNT_MAX.setups ? () => addSetup(setup.kind) : null}
                    />
                  ))}
                </ul>
              )}
            </section>

            <section aria-labelledby="cm-edit-s-stack">
              <h2 id="cm-edit-s-stack">기술 스택 · 배포 <Optional /></h2>
              <TagField field="stacks" label={FIELD.stacks} suggestions={STACKS} />
              <Field field="deployNote" label={FIELD.deployNote} max={MAX.deployNote} rows={1} placeholder="예: Vercel, Render" wide={false} />
              <Field field="envNames" label={`${FIELD.envNames} (값은 적지 마세요)`} max={MAX.envNames} rows={1} mono placeholder="DB_URL, MAIL_PASSWORD" wide={false} />
            </section>

            <section aria-labelledby="cm-edit-s-stuck">
              <h2 id="cm-edit-s-stuck">막혔던 곳 <Optional /></h2>
              <Field field="stuckNote" label={FIELD.stuckNote} max={MAX.stuckNote} rows={2} placeholder="어디서 막혔고 어떻게 풀었나요?" />
              <div className="is-half cm-edit-bad"><Field field="stuckBad" label={FIELD.stuckBad} max={MAX.stuckBad} rows={3} /></div>
              <div className="is-half cm-edit-good"><Field field="stuckFixed" label={FIELD.stuckFixed} max={MAX.stuckFixed} rows={3} /></div>
            </section>
          </fieldset>

          <aside className="cm-edit-side" aria-label="올리기">
            <div className="cm-edit-card">
              <h2>{recipe ? '저장하기 전 확인' : '올리기 전 확인'}</h2>
              <ul className="cm-edit-check">
                {checklist.map(([name, done]) => (
                  <li key={name} className={done ? 'is-done' : undefined}>
                    <span aria-hidden="true">{done ? '✓' : '·'}</span> {name}<span className="sr-only">{done ? ' 채움' : ' 아직'}</span>
                  </li>
                ))}
                <li className={blocked || unconfirmed.length > 0 ? 'is-bad' : checkedNow ? 'is-done' : undefined}>
                  <span aria-hidden="true">{blocked || unconfirmed.length > 0 ? '!' : checkedNow ? '✓' : '·'}</span>{' '}
                  {blocked
                    ? `비밀 키 ${secretCount}개 발견`
                    : warnings.length > 0
                      ? `확인해 볼 값 ${warnings.length}개${unconfirmed.length === 0 ? ' · 확인함' : ''}`
                      : checkedNow ? '비밀 키 발견 안 됨' : '비밀 키 확인 전'}
                </li>
              </ul>
              <p className="cm-edit-optional">선택 칸 {optionalCount(form)}/{OPTIONAL_TOTAL}개 채움 · 설계도에는 채운 칸만 보여요</p>

              {notes.length > 0 && (
                <div className="cm-edit-summary" ref={summary} tabIndex={-1} aria-label="확인할 곳">
                  <ProblemList title={`고칠 곳 ${problems.length}군데`} list={problems} />
                  <ProblemList title={`확인해 볼 곳 ${warnings.length}군데${tooMany ? '' : ' · 확인하고 체크해 주세요'}`} list={warnings} />
                  {tooMany ? <p>확인해 볼 값이 너무 많아요. 나눠서 올리거나 줄여 주세요</p> : warnings.length > 0 && (
                    <label className="cm-edit-confirm">
                      <input
                        type="checkbox"
                        checked={unconfirmed.length === 0}
                        disabled={busy}
                        onChange={(e) => confirmAll(e.target.checked)}
                      />
                      <span>{confirmLabel}</span>
                    </label>
                  )}
                </div>
              )}
              {visible.length > 0 && (
                <>
                  <div className="cm-edit-summary" ref={aiSummary} tabIndex={-1} style={{ overflowWrap: 'anywhere' }}>
                    <ProblemList title={`AI 가 찾은 확인할 곳 ${visible.length}군데`} list={visible} />
                    {review.partial && <p>글이 길어서 앞부분만 봤어요</p>}
                  </div>
                  <button type="button" className="btn btn-secondary" disabled={busy || blocked || tooMany} onClick={() => {
                    visible.forEach((f) => accepted.current.add(f.key))
                    setReview({ ...review, findings: [] })
                    submit(review.overwrite)
                  }}>{confirmAi}</button>
                </>
              )}
              {aiFailure?.text === text && (
                <>
                  <div className="cm-edit-summary" ref={aiSummary} tabIndex={-1}>
                    <p>AI 검사를 하지 못했어요. 그대로 {recipe ? '저장할까요?' : '올릴까요?'}</p>
                    <p>다시 검사하려면 아래 ‘{recipe ? '저장하기' : '설계도 올리기'}’를 눌러 주세요.</p>
                  </div>
                  <button type="button" className="btn btn-secondary" disabled={busy || blocked || tooMany} onClick={() => {
                    allowedWithoutAi.current = text
                    setAiFailure(null)
                    submit(aiFailure.overwrite)
                  }}>{recipe ? '그대로 저장하기' : '그대로 올리기'}</button>
                </>
              )}
              {failure && <p className="error-banner" role="alert">{failure}</p>}

              <ContestPick recipe={recipe} value={contestPick} onChange={setContestPick} disabled={busy} />

              {conflict && (
                <div className="cm-edit-notice cm-edit-conflict" role="alert">
                  <p>다른 탭이나 기기에서 먼저 고친 글이에요. 그대로 저장하면 그쪽에서 고친 내용이 사라져요.</p>
                  <a className="btn btn-secondary btn-sm" href={`/community/blueprint/${recipeId}`} target="_blank" rel="noopener noreferrer">올린 글 보기</a>
                  <button type="button" className="btn btn-secondary btn-sm" disabled={submitDisabled} aria-describedby={submitReason} onClick={() => submit(true)}>그래도 저장</button>
                </div>
              )}
              <button type="button" className="btn btn-primary cm-edit-submit" disabled={submitDisabled} aria-describedby={submitReason} onClick={() => submit()}>
                {reading ? 'AI 가 읽어 보는 중…' : busy ? (recipe ? '저장하는 중…' : '올리는 중…') : recipe ? '저장하기' : '설계도 올리기'}
              </button>
              {blocked && <p className="cm-edit-reason is-bad" id="cm-edit-blocked">비밀 키를 지워야 올릴 수 있어요.</p>}
              {submitReason === 'cm-edit-unsure' && (
                <p className="cm-edit-reason is-bad" id="cm-edit-unsure">확인해 볼 값을 확인하고 체크해야 올릴 수 있어요.</p>
              )}
              {submitReason === 'cm-edit-ai' && (
                <p className="cm-edit-reason is-bad" id="cm-edit-ai">AI 가 찾은 곳을 고치거나, 괜찮으면 ‘{confirmAi}’를 눌러 주세요.</p>
              )}
              <button type="button" className="btn btn-secondary cm-edit-save" disabled={busy || !!pending || !dirty} onClick={saveDraft}>
                임시저장
              </button>
              <p className={draftFailed ? 'cm-edit-reason is-bad' : 'cm-edit-reason'} role="status">
                {draftFailed
                  ? '임시 저장을 못 하고 있어요. 창을 닫으면 쓴 글이 사라져요.'
                  : dirty
                    ? '임시저장하지 않은 내용이 있어요. 이 브라우저에만 저장돼요.'
                    : savedAt
                      ? `${new Date(savedAt).toLocaleTimeString('ko-KR', { hour: '2-digit', minute: '2-digit' })}에 임시 저장했어요.`
                      : '임시저장하면 이 브라우저에 남아서, 나중에 이어서 쓸 수 있어요.'}
              </p>
            </div>

            <div className="cm-edit-card cm-edit-tips">
              <h2>올릴 때 알아 두세요</h2>
              <ul>
                <li>비밀 키를 모두 찾지는 못해요. 올리기 전에 한 번 더 봐 주세요.</li>
                <li>환경 변수는 이름만 적어요. 값은 적지 마세요.</li>
                <li>글쓴이는 커뮤니티 닉네임으로만 보여요.</li>
                <li>올리기를 누르면 글을 Claude(AI)에 보내 개인정보나 위험한 내용이 있는지 봐요. AI 도 놓칠 수 있어요. 비밀 키 모양은 보내기 전에 막거나 가려요.</li>
                <li>MCP · 스킬 · 플러그인 · 규칙 파일 · 서브에이전트의 내용과 링크는 운영자가 확인한 뒤 다른 사람에게 보여요.</li>
              </ul>
            </div>
          </aside>
        </div>

        <div className="cm-edit-undo" role="status">
          {undo && (
            <p>
              {undo.message}
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={busy}
                onClick={() => {
                  setForm(undo.form)
                  if (undo.images) setImages(undo.images)
                  if ('restored' in undo) setRestored(undo.restored)
                  if ('contestPick' in undo) setContestPick(undo.contestPick)
                  setUndo(null)
                }}
              >
                되돌리기
              </button>
            </p>
          )}
        </div>
      </form>

      {pending && (
        <DraftDialog
          title={recipe ? '고치던 내용이 있어요' : '만들던 작업이 있어요'}
          message={`${whenAt(pending.savedAt ?? Date.now())} ${pending.kind === 'auto' ? '쓰다가 닫힌' : '임시저장한'} 글이 있어요. 불러올까요?`
            + (recipe ? '' : ' 새로 쓰면 그 글은 지워져요.')}
          buttons={[
            { label: recipe ? '올린 글로 수정' : '새로 쓰기', onClick: skipDraft },
            { label: '불러오기', onClick: loadDraft, primary: true },
          ]}
        />
      )}
      {blocker.state === 'blocked' && (
        <DraftDialog
          title={recipe ? '고치던 내용이 있어요' : '만들던 작업이 있어요'}
          message="임시저장할까요? 저장하면 다음에 이어서 쓸 수 있어요."
          buttons={[
            { label: '계속 쓰기', onClick: stay },
            { label: '저장 안 하고 나가기', onClick: () => leave(false) },
            { label: '임시저장하고 나가기', onClick: () => leave(true), primary: true },
          ]}
          onEscape={stay}
          error={leaveFailed && '이 브라우저에 저장하지 못했어요. 저장 공간이 가득 찼거나 막혀 있어요. 그대로 나가면 쓴 글이 사라져요.'}
        />
      )}
      {asking && (
        <NicknameDialog
          onDone={() => {
            setAsking(null)
            submit(asking.overwrite)
          }}
          onClose={() => setAsking(null)}
        />
      )}
    </FormContext.Provider>
  )
}

/** "오늘 · 어제"에는 "에"를 붙이지 않아요 */
const whenAt = (at) => {
  const text = whenText(new Date(at).toISOString())
  return text === '오늘' || text === '어제' ? text : `${text}에`
}

const Need = () => <span className="cm-edit-badge is-need">필수</span>
const Optional = () => <span className="cm-edit-badge">선택</span>

/** 어느 칸 몇 번째 줄인지. 누르면 그 칸으로 가요 */
function ProblemList({ title, list }) {
  if (list.length === 0) return null
  return (
    <>
      <h3>{title}</h3>
      <ul>
        {list.map((item, i) => (
          <li key={i}>
            <button type="button" onClick={() => goTo(item)}>{labelOf(item.field)}{item.line ? ` ${item.line}번째 줄` : ''}</button>
            {item.quote && <q>{item.quote}</q>}
            <span>{item.message}</span>
          </li>
        ))}
      </ul>
    </>
  )
}
