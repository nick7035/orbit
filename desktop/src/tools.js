// 터미널에서 켤 수 있는 AI 도구 표: 찾는 곳 · 첫 문장 넘기는 방법 · 설치 명령. Electron 을 몰라서 node --test 로 확인해요.
// 도구를 더할 때는 여기, preload.js 의 launch.tools, frontend/src/lib/appStart.js 의 START_TOOLS 를 같이 바꿔요.
// 권한 확인을 건너뛰는 옵션은 어떤 도구에도 붙이지 않아요
const path = require('node:path')

/**
 * name        확인창과 안내에 쓰는 이름
 * short       터미널 탭 이름
 * command     where 로 찾는 명령
 * promptArgs  대화형으로 켜면서 첫 문장을 넘기는 인자
 * places      where 가 못 찾을 때(앱이 켜진 뒤에 설치 등) 볼 설치 위치
 * quitsWithZero  새 폴더를 믿는지 묻는 창에서 거절해도 코드 0 으로 끝나는지 (keepsPrompt)
 * install     앱에 고정한 공식 설치 명령. 화면은 명령을 보낼 수 없어요
 */
const TOOLS = {
  claude: {
    name: 'Claude Code',
    short: 'Claude',
    command: 'claude',
    promptArgs: (prompt) => [prompt],
    places: ({ home, roaming, local }) => [
      path.join(home, '.local', 'bin', 'claude.exe'),
      roaming && path.join(roaming, 'npm', 'claude.cmd'),
      local && path.join(local, 'Microsoft', 'WinGet', 'Links', 'claude.exe'),
    ],
    quitsWithZero: false,
    // 출처: https://code.claude.com/docs/en/setup (Windows PowerShell)
    install: { by: 'Anthropic', script: 'irm https://claude.ai/install.ps1 | iex' },
    note: 'Git for Windows는 선택이에요 (Bash 도구를 쓰려면): https://git-scm.com/download/win',
  },
  codex: {
    name: 'Codex',
    short: 'Codex',
    command: 'codex',
    promptArgs: (prompt) => [prompt],
    places: ({ roaming, local }) => [
      local && path.join(local, 'Programs', 'OpenAI', 'Codex', 'bin', 'codex.exe'),
      roaming && path.join(roaming, 'npm', 'codex.cmd'),
    ],
    quitsWithZero: true,
    // 출처: https://github.com/openai/codex (README)
    install: { by: 'OpenAI', script: 'irm https://chatgpt.com/codex/install.ps1 | iex' },
  },
  agy: {
    name: 'Antigravity (agy)',
    short: 'agy',
    command: 'agy',
    // 그냥 넘기면 안 되고 -i 를 붙여야 해요 (-p 는 답만 하고 끝나요)
    promptArgs: (prompt) => ['-i', prompt],
    places: ({ local }) => [local && path.join(local, 'agy', 'bin', 'agy.exe')],
    quitsWithZero: true, // 1.6.4 에서 "No, exit" 를 골라 확인했어요
    // 출처: https://antigravity.google/docs/cli (Windows PowerShell)
    install: { by: 'Google', script: 'irm https://antigravity.google/cli/install.ps1 | iex' },
  },
}

/** 표에 있는 도구 이름이면 그대로, 아니면 null (배열 · __proto__ 같은 값도 걸러요) */
const toolId = (value) => (typeof value === 'string' && Object.hasOwn(TOOLS, value) ? value : null)

module.exports = { TOOLS, toolId }
