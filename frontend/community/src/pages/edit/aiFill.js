/**
 * "AI에게 정리 맡기기": 양식을 만든 AI 세션에 붙여 넣으면 AI 가 JSON 으로 답하고,
 * 그 답을 올리기 화면에 붙여 넣으면 빈 칸을 채워요. 서버는 거치지 않아요.
 */
import { MODELS, STACKS, TOOLS } from '../../lib/catalog.js'
import { CATEGORIES, COUNT_MAX, EFFORTS, EXPERIENCES, PLANS, ROLE_MAX, SETUP_KINDS, TAG_MAX, labelOf, newPrompt, newRole, newSetup } from './form.js'

const keys = (pairs) => pairs.map(([key, name]) => `${key}(${name})`).join(' | ')

/** AI 세션에 붙여 넣을 양식 */
export const AI_TEMPLATE = `이 프로젝트를 바이브코딩 설계도 사이트에 올리려고 해.
지금까지의 우리 대화, git 기록, README, 설정 파일(CLAUDE.md, AGENTS.md 등)을 보고
아래 JSON 하나만 \`\`\`json 코드 블록으로 답해 줘.

지킬 것
- 모르는 칸은 "" 나 [] 로 비워 둬. 지어내지 마.
- 비밀 키·토큰·비밀번호 값은 절대 넣지 마. 환경 변수는 이름만 적어.
- prompts 에는 내가 실제로 시킨 말 중 중요했던 것을 시킨 순서대로, 시킨 그대로 적어 줘.
  md 파일로 시켰다면 그 파일 내용을 그대로 넣어 줘. 한 개에 10,000자까지.
- promptCount 는 이 프로젝트를 만들면서 내가 시킨 전체 횟수야. prompts 에 넣은 개수가 아니야.
  지금 대화에서 내가 보낸 메시지 수를 세 줘. 다른 대화에서도 만들었다면 정확히 모르니 0 으로 둬.
- tools · models 는 아래 목록에 있으면 그 이름 그대로 써 줘.
  도구: ${TOOLS.join(', ')}
  모델: ${MODELS.join(', ')}
- category: ${keys(CATEGORIES)}
  놀이면 GAME, 정보를 보여 주는 곳이면 WEBSITE, 무언가를 해 주는 것이면 APP.
- effort: ${keys(EFFORTS)}
- plan: ${keys(PLANS)}
- experience: ${keys(EXPERIENCES)}
- setups 의 kind: ${keys(SETUP_KINDS)}
  같이 쓴 규칙 파일·스킬·MCP 설정·설계 문서가 있으면 내용을 그대로 넣어 줘 (키 값은 빼고).
- roles: 여러 AI 에 역할을 나눠 맡겼을 때만 적어 줘. AI 하나로 다 했으면 [] 로 둬.
  role 은 설계·검수·구현처럼 한 단어로, tool · model 은 위 목록의 이름으로, effort 는 위와 같은 값으로 적어.

{
  "title": "무엇을 만들었는지 한 줄 (80자까지)",
  "category": "",
  "siteUrl": "",
  "repoUrl": "",
  "tools": [],
  "models": [],
  "stacks": [],
  "effort": "",
  "plan": "",
  "experience": "",
  "durationNote": "걸린 시간 (예: 주말 이틀)",
  "promptCount": 0,
  "costNote": "",
  "workflow": "만든 순서 (예: 화면 → 서버 → 배포)",
  "deployNote": "배포한 곳",
  "envNames": [],
  "stuckNote": "막혔던 곳과 어떻게 풀었는지",
  "stuckBad": "안 됐던 프롬프트",
  "stuckFixed": "고친 프롬프트",
  "prompts": [{ "body": "", "resultNote": "어떤 결과가 나왔는지" }],
  "setups": [{ "kind": "RULE_FILE", "name": "CLAUDE.md", "note": "", "content": "", "url": "", "source": "" }],
  "roles": [{ "role": "검수", "tool": "", "model": "", "effort": "", "note": "" }]
}`

export class AiFillError extends Error {}

/**
 * 터미널에서 복사하면 긴 줄이 화면 폭에서 접힌 자리에 진짜 줄바꿈과 들여쓰기가 끼어요.
 * JSON 글자("…") 안의 진짜 줄바꿈은 원래 있을 수 없으니(줄바꿈은 \n 으로 써요) 띄어쓰기 하나로 바꿔요.
 * 글자 밖(칸 사이)의 줄바꿈은 그대로 둬요
 */
function unwrapStrings(json) {
  let out = ''
  let inString = false
  for (let i = 0; i < json.length; i++) {
    const c = json[i]
    if (inString && c === '\\') {
      out += c + (json[i + 1] ?? '')
      i++
    } else if (inString && (c === '\n' || c === '\r')) {
      while (i + 1 < json.length && /\s/.test(json[i + 1])) i++
      if (!out.endsWith(' ')) out += ' '
    } else {
      if (c === '"') inString = !inString
      out += inString && c === '\t' ? ' ' : c
    }
  }
  return out
}

/** AI 답에서 JSON 을 꺼내요. 앞뒤 말 · 코드 블록 · 끝 쉼표는 봐줘요 */
export function parseAiAnswer(answer) {
  const text = answer.replace(/^﻿/, '').trim()
  if (!text) throw new AiFillError('AI 답을 붙여 넣어 주세요.')
  const fenced = /```(?:json)?\s*\n([\s\S]*?)\n\s*```/i.exec(text)
  const body = fenced ? fenced[1] : text
  const start = body.indexOf('{')
  const end = body.lastIndexOf('}')
  if (start < 0 || end < start) throw new AiFillError('AI 답에서 { … } 로 된 JSON 을 찾지 못했어요. JSON 부분을 다시 붙여 넣어 주세요.')
  const json = body.slice(start, end + 1)
  const unwrapped = unwrapStrings(json)
  const noTrailingComma = (s) => s.replace(/,(\s*[}\]])/g, '$1')
  for (const candidate of [json, unwrapped, noTrailingComma(unwrapped)]) {
    try {
      const value = JSON.parse(candidate)
      if (value && typeof value === 'object' && !Array.isArray(value)) return value
    } catch {
      // 다음 후보로
    }
  }
  throw new AiFillError('JSON 모양이 깨져 있어요. AI 에게 "JSON 만 다시 보내 줘"라고 한 뒤 붙여 넣어 주세요.')
}

const str = (v) => (typeof v === 'string' ? v.trim() : typeof v === 'number' ? String(v) : '')
const squash = (s) => s.toLowerCase().replace(/[^a-z0-9가-힣]/g, '')

// 목록 표기와 다르게 쓰기 쉬운 이름
const ALIASES = {
  chatgpt: 'Codex', openaicodex: 'Codex', codexcli: 'Codex',
  antigravity: 'Antigravity (agy)', agy: 'Antigravity (agy)', geminicli: 'Antigravity (agy)', antigravitycli: 'Antigravity (agy)',
  claudecodecli: 'Claude Code', copilot: 'GitHub Copilot', githubcopilotchat: 'GitHub Copilot',
}

/** 목록에 있는 이름이면 목록 표기로. 'claude-opus-5-5' → 'Claude Opus 5.5' */
function tags(value, known, aliases = {}) {
  const list = Array.isArray(value) ? value : typeof value === 'string' ? value.split(/[,\n]/) : []
  const out = []
  for (const item of list) {
    const raw = str(item)
    if (!raw) continue
    const key = squash(raw)
    const name = known.find((k) => squash(k) === key) ?? (Object.hasOwn(aliases, key) ? aliases[key] : raw.slice(0, TAG_MAX))
    if (!out.some((t) => t.toLowerCase() === name.toLowerCase())) out.push(name)
  }
  return out
}

/** 'MEDIUM' · 'medium' · '보통' 모두 'MEDIUM' 으로. 모르면 '' */
function choice(value, pairs) {
  const raw = str(value)
  if (!raw) return ''
  return pairs.find(([key, name]) => key.toLowerCase() === raw.toLowerCase() || name === raw)?.[0] ?? ''
}

const SETUP_ALIASES = {
  rule: 'RULE_FILE', rules: 'RULE_FILE', rulefiles: 'RULE_FILE', rulesfile: 'RULE_FILE', 규칙: 'RULE_FILE',
  claudemd: 'RULE_FILE', agentsmd: 'RULE_FILE', cursorrules: 'RULE_FILE',
  subagents: 'SUBAGENT', agent: 'SUBAGENT', agents: 'SUBAGENT', 에이전트: 'SUBAGENT',
  mcpserver: 'MCP', mcpservers: 'MCP', mcpconfig: 'MCP', mcp서버: 'MCP', mcp설정: 'MCP',
  skills: 'SKILL', 스킬: 'SKILL', plugins: 'PLUGIN',
  designdocs: 'DESIGN_DOC', design: 'DESIGN_DOC', 설계: 'DESIGN_DOC',
  references: 'REFERENCE', 참고: 'REFERENCE',
}

function setupKind(value) {
  const kind = choice(value, SETUP_KINDS)
  if (kind) return kind
  const key = squash(str(value))
  if (Object.hasOwn(SETUP_ALIASES, key)) return SETUP_ALIASES[key]
  return SETUP_KINDS.find(([id, name]) => squash(id) === key || squash(name) === key)?.[0] ?? ''
}

/** 글자(코드 포인트) 단위로 자르기 */
const cut = (s, max) => Array.from(s).slice(0, max).join('')

/** 역할 한 줄. 역할 이름이 없거나 도구 · 모델이 모두 비어 있으면 null */
function roleOf(r) {
  if (!r || typeof r !== 'object') return null
  const row = {
    role: cut(str(r.role).replace(/\s+/g, ' '), ROLE_MAX.role),
    tool: cut(tags(str(r.tool), TOOLS, ALIASES)[0] ?? '', ROLE_MAX.tool),
    model: cut(tags(str(r.model), MODELS)[0] ?? '', ROLE_MAX.model),
    effort: choice(r.effort, EFFORTS),
    note: cut(str(r.note).replace(/\s+/g, ' '), ROLE_MAX.note),
  }
  return row.role && (row.tool || row.model) ? row : null
}

/** AI 답(JSON) → 화면 글 모양의 값. 비어 있는 칸은 빠져요 */
export function toValues(json) {
  const stuck = json.stuck && typeof json.stuck === 'object' ? json.stuck : {}
  const count = Number.parseInt(str(json.promptCount), 10)
  const env = Array.isArray(json.envNames) ? json.envNames.map(str).filter(Boolean).join(', ') : str(json.envNames)
  const values = {
    title: str(json.title),
    category: choice(json.category, CATEGORIES),
    siteUrl: str(json.siteUrl),
    repoUrl: str(json.repoUrl),
    tools: tags(json.tools, TOOLS, ALIASES),
    models: tags(json.models, MODELS),
    stacks: tags(json.stacks, STACKS),
    effort: choice(json.effort, EFFORTS),
    plan: choice(json.plan, PLANS),
    experience: choice(json.experience, EXPERIENCES),
    durationNote: str(json.durationNote),
    promptCount: count > 0 ? String(count) : '',
    costNote: str(json.costNote),
    workflow: str(json.workflow),
    deployNote: str(json.deployNote),
    envNames: env,
    stuckNote: str(json.stuckNote) || str(stuck.note),
    stuckBad: str(json.stuckBad) || str(stuck.bad),
    stuckFixed: str(json.stuckFixed) || str(stuck.fixed),
    prompts: (Array.isArray(json.prompts) ? json.prompts : [])
      .map((p) => (typeof p === 'string' ? { body: p } : p ?? {}))
      .map((p) => ({ body: str(p.body), resultNote: str(p.resultNote) }))
      .filter((p) => p.body),
    setups: (Array.isArray(json.setups) ? json.setups : [])
      .filter((s) => s && typeof s === 'object')
      .map((s) => ({
        kind: setupKind(s.kind),
        name: str(s.name),
        note: str(s.note),
        content: typeof s.content === 'string' ? s.content.replace(/\r\n?/g, '\n').trimEnd() : '',
        url: str(s.url),
        source: str(s.source),
      }))
      // 이름만 비어 있으면 종류 이름으로. 아무것도 없는 설정은 빼요
      .filter((s) => s.name || s.content || s.note || s.url)
      .map((s) => ({ ...s, name: s.name || SETUP_KINDS.find(([k]) => k === s.kind)?.[1] || '' })),
    roles: (Array.isArray(json.roles) ? json.roles : []).map(roleOf).filter(Boolean).slice(0, COUNT_MAX.roles),
  }
  return values
}

const isEmpty = (v) => v == null || (Array.isArray(v) ? v.length === 0 : !String(v).trim())
const CHOICES = { category: CATEGORIES, effort: EFFORTS, plan: PLANS, experience: EXPERIENCES }

/** 칸에 넣을 모양의 AI 값 (태그는 개수 제한까지) */
const fitted = (field, value) => (Array.isArray(value) ? value.slice(0, COUNT_MAX[field]) : value)

/** 화면에 보여 줄 값: 'HIGH' → '높음', ['a', 'b'] → 'a, b' */
export function shown(field, value) {
  if (Array.isArray(value)) return value.join(', ')
  return CHOICES[field]?.find(([key]) => key === value)?.[1] ?? value
}

/** 같은 값인지 (앞뒤 빈칸 · 대소문자 · 태그 순서는 봐줘요) */
export function sameValue(a, b) {
  const norm = (v) => (Array.isArray(v) ? v.map((x) => x.trim().toLowerCase()).sort().join('\n') : String(v).trim())
  return norm(a) === norm(b)
}

/**
 * 빈 칸만 채워요. 프롬프트 · 설정은 이미 쓴 것 뒤에 이어 붙여요 (같은 내용은 빼고).
 * 돌려주는 것: { form, filled: [채운 칸 이름], kept: 이미 써 있어서 두고 넘어간 칸 수, before: 앞에 있던 프롬프트 수,
 *   differs: [{ field, label, ai }] 이미 써 있어서 두었는데 AI 답과 다른 칸 }
 */
export function fillEmpty(form, values) {
  const next = { ...form }
  const filled = []
  let kept = 0
  const differs = []
  for (const [field, value] of Object.entries(values)) {
    if (field === 'prompts' || field === 'setups' || field === 'roles' || isEmpty(value)) continue
    if (isEmpty(form[field])) {
      next[field] = fitted(field, value)
      filled.push(labelOf(field))
    } else {
      kept++
      if (!sameValue(form[field], fitted(field, value))) differs.push({ field, label: labelOf(field), ai: fitted(field, value) })
    }
  }

  const written = form.prompts.filter((p) => p.body.trim() || p.resultNote.trim())
  let before = 0
  const newPrompts = values.prompts.filter((p) => !written.some((w) => w.body.trim() === p.body))
  if (newPrompts.length > 0) {
    const all = [...written, ...newPrompts.map((p) => newPrompt(p))].slice(0, COUNT_MAX.prompts)
    if (all.length > written.length) {
      next.prompts = all
      filled.push(`프롬프트 ${all.length - written.length}개`)
      before = written.length
    }
  }

  const newSetups = values.setups.filter((s) => !form.setups.some((w) => w.name.trim() === s.name && w.content.trimEnd() === s.content))
  if (newSetups.length > 0) {
    const all = [...form.setups, ...newSetups.map((s) => newSetup(s))].slice(0, COUNT_MAX.setups)
    if (all.length > form.setups.length) {
      next.setups = all
      filled.push(`설정 ${all.length - form.setups.length}개`)
    }
  }

  // 역할: 폼에 역할 줄이 없거나 빈 줄뿐일 때만 채워요. 이미 있으면 그대로 두고 "둔 칸"으로 세요
  // (Orbit 팀에서 가져온 값에는 roles 가 없어요)
  const newRoles = values.roles ?? []
  if (newRoles.length > 0) {
    if (form.roles.some((r) => r.role.trim() || r.tool.trim() || r.model.trim() || r.note.trim())) {
      kept++
    } else {
      next.roles = newRoles.slice(0, COUNT_MAX.roles).map((r) => newRole(r))
      filled.push(`역할 ${next.roles.length}개`)
    }
  }
  return { form: next, filled, kept, before, differs }
}
