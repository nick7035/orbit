/**
 * 올리기 · 고치기 화면이 쓰는 글의 모양과 검사.
 * 화면 안에서는 빈 칸을 '' 로 두고, 서버로 보낼 때(toPayload) client.js 의 form 모양으로 바꿔요.
 * 칸 이름은 서버가 알려 주는 것과 같아요: title, tools[0], prompts[0].body, setups[2].content
 */
import { MODELS, STACKS, TOOLS, modelsFor } from '../../lib/catalog.js'
import { CATEGORIES, EFFORTS, EXPERIENCES, FIELD, PLANS, ROLE_NAMES, SETUP_KINDS } from '../../lib/labels.js'
import { linkProblem } from '../../lib/links.js'
import { withHttps } from '../../../../src/lib/webUrl.js'

export { CATEGORIES, EFFORTS, EXPERIENCES, MODELS, PLANS, ROLE_NAMES, SETUP_KINDS, STACKS, TOOLS, modelsFor }

/** DB 칸 크기(설계 3장)와 같아요 */
export const MAX = {
  title: 80, siteUrl: 500, repoUrl: 500, costNote: 100, durationNote: 40, workflow: 2000, deployNote: 1000,
  envNames: 1000, stuckNote: 2000, stuckBad: 4000, stuckFixed: 4000,
}
export const PROMPT_MAX = { body: 10000, resultNote: 500 }
export const SETUP_MAX = { name: 100, note: 500, content: 30000, url: 500, source: 200 }
export const ROLE_MAX = { role: 40, tool: 40, model: 40, note: 200 }
export const COUNT_MAX = { tools: 10, models: 10, stacks: 20, prompts: 50, setups: 30, roles: 10, images: 8 }
export const TAG_MAX = 40

const TEXTS = [...Object.keys(MAX), 'category', 'effort', 'plan', 'experience']
const LABELS = { ...FIELD, setups: '설정', roles: '역할', imageTokens: FIELD.images, result: '결과물' }
const PROMPT_LABELS = { body: '내용', resultNote: '결과' }

/** 필수가 아닌 칸 중 채운 것. 레시피에는 채운 칸만 보여요 */
const OPTIONAL = ['stacks', 'effort', 'plan', 'costNote', 'durationNote', 'promptCount', 'experience', 'workflow', 'deployNote', 'envNames', 'stuckNote', 'stuckBad', 'stuckFixed', 'setups', 'roles']
export const OPTIONAL_TOTAL = OPTIONAL.length
export const optionalCount = (form) => OPTIONAL.filter((name) => (Array.isArray(form[name]) ? form[name].length > 0 : form[name].trim() !== '')).length
const SETUP_LABELS = { kind: '종류', name: '이름', note: '설명', content: '내용', url: '링크', source: '출처' }
const ROLE_LABELS = { role: '이름', tool: '도구', model: '모델', effort: '생각 깊이', note: '설명' }
const PART_LABELS = { prompts: PROMPT_LABELS, setups: SETUP_LABELS, roles: ROLE_LABELS }

/** 'prompts[0].body' → '프롬프트 1 내용' */
export function labelOf(field) {
  const [, list, index, part] = /^(\w+)\[(\d+)\](?:\.(\w+))?$/.exec(field) ?? []
  if (!list) return LABELS[field] ?? field
  const partLabel = PART_LABELS[list]?.[part]
  return partLabel ? `${LABELS[list]} ${Number(index) + 1} ${partLabel}` : (LABELS[list] ?? field)
}

/** 잘못을 보여 줄 칸. 태그는 하나하나가 아니라 묶음(tools)에 보여요 */
export const ownerOf = (field) => {
  if (field.startsWith('imageTokens') || field === 'result') return 'images'
  if (field === 'roles') return 'roles-add'
  return field.replace(/^(tools|models|stacks)\[\d+\]$/, '$1')
}

/** 'prompts[0].body' 자리에 있는 값 */
export function valueAt(form, field) {
  return field.split(/[.[\]]+/).filter(Boolean).reduce((value, key) => value?.[key], form)
}

// 프롬프트 · 설정 · 역할 줄을 React 가 구분하는 번호. 서버로는 보내지 않아요
let nextKey = 1
export const newPrompt = (fields) => ({ body: '', resultNote: '', ...fields, key: nextKey++ })
export const newSetup = (fields) => ({ kind: 'MCP', name: '', note: '', content: '', url: '', source: '', ...fields, key: nextKey++ })

export const newRole = (fields) => ({ role: '', tool: '', model: '', effort: '', note: '', ...fields, key: nextKey++ })

const orEmpty = (row) => Object.fromEntries(Object.entries(row).map(([k, v]) => [k, v ?? '']))

/** 상세(Recipe)나 임시 저장한 글을 화면의 글로. 없으면 빈 글 */
export function toForm(source = {}) {
  const prompts = (source.prompts ?? []).map((p) => newPrompt(orEmpty(p)))
  return {
    ...Object.fromEntries(TEXTS.map((name) => [name, source[name] ?? ''])),
    promptCount: String(source.promptCount ?? ''),
    tools: source.tools ?? [],
    models: source.models ?? [],
    stacks: source.stacks ?? [],
    prompts: prompts.length > 0 ? prompts : [newPrompt()],
    // 편집 칸 6개만. review · reviewReason 이 폼과 임시 저장에 섞이지 않게
    setups: (source.setups ?? []).map(({ kind, name, note, content, url, source }) => newSetup(orEmpty({ kind, name, note, content, url, source }))),
    // 역할도 편집 칸 5개만 (null 은 '')
    roles: (source.roles ?? []).map(({ role, tool, model, effort, note }) => newRole(orEmpty({ role, tool, model, effort, note }))),
  }
}

const same = (a, b) => a.toLowerCase() === b.toLowerCase()

/**
 * 고른 도구 · 모델에 역할 줄에 적은 것을 더한 결과 (계산만 해요. form.tools 는 바뀌지 않아요).
 * 표기: 이미 고른 이름 → 목록(TOOLS · MODELS)의 이름 → 쓴 그대로 (대소문자만 다르면 같은 이름).
 * roles: 줄마다 맞춰진 도구 · 모델 (비면 '')
 */
function mergeRoleTags(form) {
  const merge = (chosen, known, pick) => {
    const all = []
    for (const name of chosen) {
      const s = name.trim()
      if (s && !all.some((x) => same(x, s))) all.push(s)
    }
    const names = form.roles.map((r) => {
      const s = pick(r).trim()
      if (!s) return ''
      const found = all.find((x) => same(x, s))
      if (found) return found
      const name = known.find((x) => same(x, s)) ?? s
      all.push(name)
      return name
    })
    return { all, names }
  }
  const tools = merge(form.tools, TOOLS, (r) => r.tool)
  const models = merge(form.models, MODELS, (r) => r.model)
  return { tools: tools.all, models: models.all, roles: form.roles.map((_, i) => ({ tool: tools.names[i], model: models.names[i] })) }
}

/** 고른 것에 역할에서 더해진 것까지 합친 { tools, models }. 체크리스트 · "하나 이상" · "합쳐 10개" · 모델 추천이 써요 */
export function withRoleTags(form) {
  const { tools, models } = mergeRoleTags(form)
  return { tools, models }
}

// 앞쪽 빈 줄은 지우지 않아요. 지우면 서버가 알려 주는 줄 번호가 화면과 어긋나요
const text = (value) => value.trimEnd() || null
const line = (value) => value.trim() || null

/** 서버로 보낼 모양 (client.js 의 form). 빈 줄도 빼지 않아서 칸 번호가 화면과 같아요 */
export function toPayload(form, imageTokens) {
  const count = form.promptCount.trim()
  // tools · models 는 고른 것만 보내요 (합치는 곳은 서버 하나). 역할 줄의 도구 · 모델만 위 표기로 맞춰 보내요
  const merged = mergeRoleTags(form).roles
  return {
    title: form.title.trim(),
    category: form.category || null,
    siteUrl: line(withHttps(form.siteUrl)),
    repoUrl: line(withHttps(form.repoUrl)),
    tools: form.tools,
    models: form.models,
    stacks: form.stacks,
    effort: form.effort || null,
    plan: form.plan || null,
    costNote: line(form.costNote),
    durationNote: line(form.durationNote),
    promptCount: /^\d+$/.test(count) ? Number(count) : null,
    experience: form.experience || null,
    workflow: text(form.workflow),
    deployNote: text(form.deployNote),
    envNames: text(form.envNames),
    stuckNote: text(form.stuckNote),
    stuckBad: text(form.stuckBad),
    stuckFixed: text(form.stuckFixed),
    prompts: form.prompts.map((p) => ({ body: p.body.trimEnd(), resultNote: text(p.resultNote) })),
    setups: form.setups.map((s) => ({
      kind: s.kind, name: s.name.trim(), note: text(s.note), content: text(s.content), url: line(withHttps(s.url)), source: line(s.source),
    })),
    roles: form.roles.map((r, i) => ({
      role: r.role.trim(), tool: merged[i].tool || null, model: merged[i].model || null, effort: r.effort || null, note: line(r.note),
    })),
    imageTokens,
  }
}

/**
 * 애매한 값을 "진짜 키가 아니에요"로 확인한 것을 기억하는 열쇠: 칸 + \0 + 종류 + \0 + 그 줄의 글(앞뒤 공백 뺌).
 * 프롬프트 · 설정 · 역할은 번호 대신 줄의 key 를 써서, 순서가 바뀌어도 확인이 이어져요.
 * 줄은 toPayload 로 만든 글(서버가 본 글)을 서버와 같은 기준으로 나눠 찾아요. 글이 아니거나 줄이 없으면 null
 */
export function warningKey(form, { field, line, kind }, payload = toPayload(form, [])) {
  const value = valueAt(payload, field)
  if (typeof value !== 'string') return null
  const lineText = value.split(/\r\n|\r|\n/)[line - 1]
  if (lineText === undefined) return null
  const place = fieldKey(form, field)
  return place ? `${place}\0${kind}\0${lineText.trim()}` : null
}

export function fieldKey(form, field) {
  const [, list, index, part] = /^(prompts|setups|roles)\[(\d+)\]\.(\w+)$/.exec(field) ?? []
  const row = list ? form[list][Number(index)] : null
  if (list && !row) return null
  return list ? `${list}#${row.key}.${part}` : field
}

/** 검사 결과의 애매한 값(WARN)마다 열쇠(key)를 붙여요. form 은 그 검사를 한 글이에요 */
export function withKeys(form, list) {
  const payload = toPayload(form, [])
  return list.map((s) => (s.level === 'WARN' ? { ...s, key: warningKey(form, s, payload) } : s))
}

/** 결과물이 있는지: 제대로 된 링크나, 실패하지 않은 사진 */
export const hasResult = (form, images) =>
  !linkProblem(form.siteUrl) || !linkProblem(form.repoUrl) || images.some((i) => i.status !== 'failed')

/** 보내기 전 검사. 화면 순서대로 [{ field, message }] */
export function validate(form, images, needsSite = false) {
  const problems = []
  const add = (field, message) => problems.push({ field, message })
  const checkLength = (field, value, max) => {
    if (value.length > max) add(field, `${max.toLocaleString()}자까지 쓸 수 있어요. 지금 ${value.length.toLocaleString()}자예요.`)
  }
  const checkUrl = (field, value) => {
    const problem = value.trim() && linkProblem(value)
    if (problem) add(field, problem)
  }
  // 도구 · 모델은 역할에 적은 것까지 합쳐서 봐요. 이름 길이는 고른 것에만 (역할 줄은 줄의 칸에서 한 번만 알려요)
  const merged = withRoleTags(form)
  const checkTags = (field, required) => {
    const all = merged[field] ?? form[field]
    if (required && all.length === 0) add(field, '하나 이상 골라 주세요.')
    if (form[field].length > COUNT_MAX[field]) add(field, `${COUNT_MAX[field]}개까지 고를 수 있어요.`)
    else if (all.length > COUNT_MAX[field]) add(field, `역할에 적은 것까지 합쳐 ${COUNT_MAX[field]}개까지 넣을 수 있어요.`)
    if (form[field].some((tag) => tag.length > TAG_MAX)) add(field, `하나에 ${TAG_MAX}자까지 쓸 수 있어요.`)
  }

  if (!form.title.trim()) add('title', '제목을 적어 주세요.')
  checkLength('title', form.title, MAX.title)
  if (!form.category) add('category', '카테고리를 골라 주세요.')
  for (const field of ['siteUrl', 'repoUrl']) {
    checkUrl(field, form[field])
    checkLength(field, form[field], MAX[field])
  }
  if (images.some((i) => i.status === 'failed')) add('images', '올리지 못한 사진을 삭제하거나 다시 올려 주세요.')
  if (needsSite && !form.siteUrl.trim()) add('siteUrl', '투표하는 사람이 직접 해 볼 수 있게 사이트 주소를 넣어 주세요.')
  if (!needsSite && !hasResult(form, images)) {
    add('result', '사이트 링크, 저장소 링크, 사진 중 하나는 있어야 해요.')
  }
  checkTags('tools', true)
  checkTags('models', true)
  checkTags('stacks', false)
  form.prompts.forEach((p, i) => {
    if (!p.body.trim()) add(`prompts[${i}].body`, form.prompts.length > 1 ? '프롬프트를 적거나 이 칸을 삭제해 주세요.' : '프롬프트를 적어 주세요.')
    for (const [part, max] of Object.entries(PROMPT_MAX)) checkLength(`prompts[${i}].${part}`, p[part], max)
  })
  form.setups.forEach((s, i) => {
    if (!s.name.trim()) add(`setups[${i}].name`, '이름을 적거나 이 설정을 삭제해 주세요.')
    if (!SETUP_KINDS.some(([key]) => key === s.kind)) add(`setups[${i}].kind`, '종류를 골라 주세요.')
    checkUrl(`setups[${i}].url`, s.url)
    for (const [part, max] of Object.entries(SETUP_MAX)) checkLength(`setups[${i}].${part}`, s[part], max)
  })
  form.roles.forEach((r, i) => {
    if (!r.role.trim()) add(`roles[${i}].role`, '역할 이름을 적거나 이 줄을 삭제해 주세요.')
    if (!r.tool.trim() && !r.model.trim()) add(`roles[${i}].model`, '도구나 모델 중 하나는 적어 주세요.')
    for (const [part, max] of Object.entries(ROLE_MAX)) checkLength(`roles[${i}].${part}`, r[part].trim(), max)
  })
  const count = form.promptCount.trim()
  if (count && !(/^\d+$/.test(count) && Number(count) >= 1 && Number(count) <= 100000)) {
    add('promptCount', '1에서 100,000 사이 숫자로 적어 주세요.')
  }
  for (const field of ['costNote', 'durationNote', 'workflow', 'deployNote', 'envNames', 'stuckNote', 'stuckBad', 'stuckFixed']) {
    checkLength(field, form[field], MAX[field])
  }
  return problems
}
