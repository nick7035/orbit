// 터미널 창 화면: 탭 둘(PowerShell · AI 도구). 어느 도구인지는 앱이 알려 줘요. 탭마다 xterm 하나와 세션 하나
/* global Terminal, FitAddon */
(async () => {
  const api = window.orbitTerminal
  const info = await api.info()
  if (!info) return
  document.documentElement.dataset.theme = info.theme
  const folder = document.getElementById('folder')
  folder.textContent = info.folder
  folder.title = info.folder
  const { tool } = info
  document.querySelector('#tabs [data-kind="ai"]').textContent = tool.short

  const css = getComputedStyle(document.documentElement)
  const color = (name) => css.getPropertyValue(name).trim()
  const theme = {
    background: color('--bg'), foreground: color('--ink'), cursor: color('--accent'), selectionBackground: color('--selection'),
    black: color('--muted'), brightBlack: color('--muted'),
    red: color('--red'), brightRed: color('--red'),
    green: color('--green'), brightGreen: color('--green'),
    yellow: color('--yellow'), brightYellow: color('--yellow'),
    blue: color('--accent'), brightBlue: color('--accent'),
    magenta: color('--magenta'), brightMagenta: color('--magenta'),
    cyan: color('--cyan'), brightCyan: color('--cyan'),
    white: color('--ink-2'), brightWhite: color('--ink'),
  }

  const INSTALL_GUIDE = [
    `${tool.name} 가 설치돼 있지 않아요.`,
    ...[
      `PowerShell에서 설치:  ${tool.script}`,
      tool.note,
      '설치 후 이 탭에서 "새로 시작" → 처음 한 번 로그인',
    ].filter(Boolean).map((line, i) => `${i + 1}) ${line}`),
    '',
    `위의 "${tool.short} 설치하기" 버튼을 누르면 이 창에서 바로 설치할 수 있어요.`,
  ]

  const early = [] // 번호를 받기 전에 온 출력
  const tabs = {}
  let active = 'powershell'

  function makeTab(kind) {
    const el = document.querySelector(`.screen[data-kind="${kind}"]`)
    const term = new Terminal({ cursorBlink: true, fontSize: 14, fontFamily: "'JetBrains Mono', D2Coding, Consolas, monospace", theme })
    const fit = new FitAddon.FitAddon()
    term.loadAddon(fit)
    el.hidden = kind !== active
    term.open(el)
    // 골라 둔 글자가 있으면 Ctrl+C 는 복사 (없으면 그대로 터미널에 보내요)
    term.attachCustomKeyEventHandler((e) => !(e.ctrlKey && e.key === 'c' && term.hasSelection()))
    const tab = { kind, el, term, fit, id: null, starting: false, started: false, installing: false }
    term.onData((data) => { if (tab.id !== null) api.write(tab.id, data) })
    tabs[kind] = tab
    return tab
  }

  const byId = (id) => Object.values(tabs).find((t) => t.id === id)

  // 탭에 붙기 전에 끝난 프로세스 (곧바로 실패한 설치 등). 붙을 때 끝난 것으로 처리해요
  const exitedEarly = new Set()
  const EARLY_MAX = 2000 // 아무 탭에도 붙지 않는 출력이 쌓이지 않게 오래된 것부터 버려요

  api.onData((from, chunk) => {
    const tab = byId(from)
    if (tab) tab.term.write(chunk)
    else {
      early.push([from, chunk])
      if (early.length > EARLY_MAX) early.splice(0, early.length - EARLY_MAX)
    }
  })
  api.onExit((from) => {
    const tab = byId(from)
    if (!tab) {
      exitedEarly.add(from)
      if (exitedEarly.size > 50) exitedEarly.delete(exitedEarly.values().next().value)
      return
    }
    exited(tab)
  })

  function exited(tab) {
    tab.id = null
    if (tab.installing) {
      // 설치 스크립트가 끝났으면 도구를 다시 찾아서 시작해요 (못 찾으면 안내가 다시 나와요)
      tab.installing = false
      tab.term.writeln(`\r\n설치가 끝났어요. ${tool.short} 를 시작해 볼게요...\r\n`)
      start(tab)
      return
    }
    tab.term.writeln('\r\n끝났어요. "새로 시작"을 눌러 주세요.')
  }

  const installBtn = document.getElementById('install')
  installBtn.textContent = `${tool.short} 설치하기`

  function attach(tab, id) {
    tab.id = id
    for (const item of early.splice(0)) {
      const [from, chunk] = item
      if (from === tab.id) tab.term.write(chunk)
      else early.push(item)
    }
    if (exitedEarly.delete(id)) {
      // 붙기도 전에 이미 끝났어요 (설치 중 상태가 그대로 멈춰 있지 않게)
      exited(tab)
      return
    }
    if (tab.kind === active) tab.term.focus()
  }

  async function install() {
    const tab = tabs.ai
    if (tab.starting || tab.installing) return
    tab.starting = true
    let already = false
    let installed = null
    try {
      if (tab.id !== null) await api.kill(tab.id)
      tab.id = null
      const result = await api.installTool({ cols: tab.term.cols, rows: tab.term.rows })
      if (Number.isInteger(result)) {
        tab.installing = true
        tab.term.reset()
        installBtn.hidden = true
        installed = result
      } else if (result === 'ALREADY') {
        already = true
      } else if (result === 'BUSY') {
        tab.term.writeln('\r\n앱 확인창을 먼저 닫아 주세요.')
      } else {
        tab.term.writeln('\r\n설치하지 않았어요.')
      }
    } catch (e) {
      tab.term.writeln(`\r\n설치를 시작하지 못했어요: ${e.message}`)
    } finally {
      tab.starting = false
    }
    // 설치가 아주 빨리 끝나면 attach 안에서 start 를 불러서, starting 을 푼 뒤에 붙여요
    if (installed !== null) attach(tab, installed)
    if (already) start(tab)
  }

  async function start(tab) {
    if (tab.starting) return
    tab.starting = true
    tab.started = true
    tab.installing = false // 설치 중에 "새로 시작" 하면 그 설치는 끝낸 거예요 (다음에 꺼질 때 설치가 끝난 줄 알지 않게)
    try {
      if (tab.id !== null) await api.kill(tab.id)
      tab.id = null
      tab.term.reset()
      const created = await api.create({ cols: tab.term.cols, rows: tab.term.rows, kind: tab.kind })
      if (created === 'TOOL_MISSING') {
        INSTALL_GUIDE.forEach((line) => tab.term.writeln(line))
        tab.missing = true
        installBtn.hidden = active !== 'ai'
        return
      }
      if (created == null) {
        tab.term.writeln('터미널을 열 수 없어요.')
        return
      }
      tab.missing = false
      installBtn.hidden = true
      attach(tab, created)
    } catch (e) {
      tab.term.writeln(`터미널을 열지 못했어요: ${e.message}`)
    } finally {
      tab.starting = false
    }
  }

  function refit(tab) {
    if (tab.el.hidden) return
    tab.fit.fit()
    if (tab.id !== null) api.resize(tab.id, tab.term.cols, tab.term.rows)
  }

  function show(kind) {
    active = kind
    document.querySelectorAll('#tabs button').forEach((b) => b.setAttribute('aria-selected', String(b.dataset.kind === kind)))
    for (const tab of Object.values(tabs)) tab.el.hidden = tab.kind !== kind
    const tab = tabs[kind]
    refit(tab)
    installBtn.hidden = !(kind === 'ai' && tab.missing)
    if (!tab.started) start(tab)
    tab.term.focus()
  }

  makeTab('powershell')
  makeTab('ai')
  document.querySelectorAll('#tabs button').forEach((b) => b.addEventListener('click', () => show(b.dataset.kind)))
  installBtn.addEventListener('click', install)
  document.getElementById('restart').addEventListener('click', () => start(tabs[active]))
  new ResizeObserver(() => refit(tabs[active])).observe(document.getElementById('screens'))
  show(info.tab === 'ai' ? 'ai' : 'powershell')
  // 이미 열린 창에서 "Claude와 같이 보기" 를 다시 누르면 그 탭으로 바꿔요
  api.onShow?.((kind) => { if (tabs[kind]) show(kind) })
})()
