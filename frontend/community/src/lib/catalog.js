/**
 * 고르는 칸에 미리 보여 줄 도구 · 모델 · 기술 스택. 목록 화면의 거르기와 올리기 화면이 같이 써요.
 * 없는 이름은 "직접 쓰기"로 넣을 수 있어요. 이름을 바꾸면 예전 글은 예전 이름으로 남아요.
 */

export const TOOLS = ['Claude Code', 'Codex', 'Antigravity (agy)', 'Cursor', 'GitHub Copilot', 'Windsurf', 'v0']

/** 회사별 모델, 새것부터 (2026-12-22 기준). 아직 많이 쓰는 이전 모델도 남겨요 */
const MODEL_GROUPS = {
  claude: ['Claude Fable 5.2', 'Claude Opus 5.6', 'Claude Sonnet 5.6', 'Claude Haiku 5.5', 'Claude Opus 5.5', 'Claude Sonnet 5.5'],
  gpt: ['GPT-6.3 Astra', 'GPT-6.2 Astra', 'GPT-6.2 Sol', 'GPT-6 Luna'],
  gemini: ['Gemini 4 Neon', 'Gemini 4 Carbon', 'Gemini Helium', 'Gemini 4 Hydrogen'],
}
export const MODELS = Object.values(MODEL_GROUPS).flat()

/**
 * 정해진 모델만 쓰는 도구: 회사(MODEL_GROUPS 의 이름)나 모델 이름.
 * 여기 없는 도구(Cursor · Copilot 처럼 여러 회사 모델을 고르는 것)는 모델을 전부 보여요
 */
const TOOL_MODELS = {
  'Claude Code': ['claude'],
  Codex: ['gpt'],
  // agy 는 Gemini 와 함께 Claude Opus · Sonnet 도 골라 쓸 수 있어요 (agy models, 2026-12)
  'Antigravity (agy)': ['gemini', 'Claude Opus 5.5', 'Claude Sonnet 5.5'],
}

/** 고른 도구에서 쓸 수 있는 모델. 도구를 안 골랐거나 여러 회사 모델을 쓰는 도구가 있으면 전부 */
export function modelsFor(tools) {
  if (tools.length === 0 || tools.some((tool) => !TOOL_MODELS[tool])) return MODELS
  const models = tools.flatMap((tool) => TOOL_MODELS[tool]).flatMap((name) => MODEL_GROUPS[name] ?? [name])
  return [...new Set(models)]
}

export const STACKS = [
  'React', 'Next.js', 'Vite', 'TypeScript', 'Tailwind CSS', 'Node.js', 'Python', 'Spring Boot',
  'PostgreSQL', 'Supabase', 'Firebase',
]
