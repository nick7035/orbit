// 화면 공유 선택 창: 화면/창 탭 → 썸네일 고르기 → 공유 시작 (Esc·바깥 누르기 = 취소, Enter·두 번 누르기 = 시작)
const api = window.orbitPicker
const $ = (id) => document.getElementById(id)
const grid = $('grid')
const startBtn = $('start')

let data = { screens: [], windows: [] }
let kind = 'screens'
let selected = null // 고른 항목 id
let finished = false

const SCREEN_ICON = '<svg class="src-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8M12 16v4"/></svg>'
const WINDOW_ICON = '<svg class="src-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 9h18"/></svg>'
const CHECK = '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m5 12 5 5 9-10"/></svg>'

function finish(id) {
  if (finished) return
  finished = true
  api.done(id ?? null)
}

function setKind(next) {
  kind = next
  for (const tab of document.querySelectorAll('[role=tab]')) {
    const on = tab.dataset.kind === kind
    tab.setAttribute('aria-selected', String(on))
    tab.tabIndex = on ? 0 : -1
  }
  const list = data[kind]
  // 탭을 바꾸면 그 탭의 첫 항목을 골라 둬요 (이미 고른 게 이 탭에 있으면 그대로)
  if (!list.some((s) => s.id === selected)) selected = list[0]?.id ?? null
  render()
}

function render() {
  const list = data[kind]
  grid.replaceChildren()
  $('empty').hidden = list.length > 0
  for (const s of list) {
    const b = document.createElement('button')
    b.type = 'button'
    b.className = 'src'
    b.setAttribute('role', 'radio')
    b.setAttribute('aria-checked', String(s.id === selected))
    b.tabIndex = s.id === selected ? 0 : -1
    b.dataset.id = s.id
    b.title = s.name

    const img = document.createElement('img')
    img.className = 'src-thumb'
    img.alt = ''
    img.draggable = false
    if (s.thumb) img.src = s.thumb

    const name = document.createElement('span')
    name.className = 'src-name'
    if (s.icon) {
      const icon = document.createElement('img')
      icon.className = 'src-icon'
      icon.alt = ''
      icon.src = s.icon
      name.append(icon)
    } else {
      name.insertAdjacentHTML('beforeend', kind === 'screens' ? SCREEN_ICON : WINDOW_ICON)
    }
    const label = document.createElement('span')
    label.textContent = s.name
    name.append(label)

    const check = document.createElement('span')
    check.className = 'src-check'
    check.innerHTML = CHECK

    b.append(img, check, name)
    b.addEventListener('click', () => select(s.id))
    b.addEventListener('dblclick', () => { select(s.id); finish(s.id) })
    grid.append(b)
  }
  startBtn.disabled = !selected
}

function select(id, focus = false) {
  selected = id
  for (const b of grid.querySelectorAll('.src')) {
    const on = b.dataset.id === id
    b.setAttribute('aria-checked', String(on))
    b.tabIndex = on ? 0 : -1
    if (on && focus) b.focus()
  }
  startBtn.disabled = !selected
}

// 방향키로 고르기 (격자 3열)
grid.addEventListener('keydown', (e) => {
  const items = [...grid.querySelectorAll('.src')]
  const i = items.indexOf(document.activeElement)
  if (i < 0) return
  const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').length
  const step = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: cols, ArrowUp: -cols }[e.key]
  if (!step) return
  e.preventDefault()
  const next = items[Math.min(items.length - 1, Math.max(0, i + step))]
  select(next.dataset.id, true)
})

for (const tab of document.querySelectorAll('[role=tab]')) {
  tab.addEventListener('click', () => setKind(tab.dataset.kind))
  tab.addEventListener('keydown', (e) => {
    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return
    e.preventDefault()
    const next = kind === 'screens' ? 'windows' : 'screens'
    setKind(next)
    $(`tab-${next}`).focus()
  })
}

$('close').addEventListener('click', () => finish(null))
$('cancel').addEventListener('click', () => finish(null))
startBtn.addEventListener('click', () => selected && finish(selected))
$('backdrop').addEventListener('mousedown', (e) => { if (e.target === e.currentTarget) finish(null) })
window.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') finish(null)
  else if (e.key === 'Enter' && selected && !e.target.closest?.('[role=tab], #cancel, #close')) {
    e.preventDefault()
    finish(selected)
  }
})

api.init().then((init) => {
  if (!init) { finish(null); return }
  document.documentElement.dataset.theme = init.theme === 'dark' ? 'dark' : 'light'
  data = { screens: init.screens || [], windows: init.windows || [] }
  $('count-screens').textContent = String(data.screens.length)
  $('count-windows').textContent = String(data.windows.length)
  setKind(data.screens.length > 0 ? 'screens' : 'windows')
  ;(grid.querySelector('[aria-checked=true]') || startBtn).focus()
})
