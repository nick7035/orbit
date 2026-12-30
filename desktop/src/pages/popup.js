// Orbit 모양 팝업 (≡ 메뉴 · 알림창). 무엇을 그릴지는 앱(popup.js)이 init 으로 알려 주고, 고른 값을 done 으로 돌려줘요
const ui = window.orbitUi
const root = document.getElementById('root')

let closed = false
const done = (value) => {
  if (closed) return
  closed = true
  ui.done(value)
}

const el = (tag, attrs = {}, ...children) => {
  const node = document.createElement(tag)
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) continue
    if (k === 'class') node.className = v
    else if (k === 'text') node.textContent = v
    else if (k.startsWith('on')) node.addEventListener(k.slice(2), v)
    else node.setAttribute(k, v === true ? '' : v)
  }
  node.append(...children.filter(Boolean))
  return node
}

const INFO_ICON = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7.5v.5"/></svg>'

function renderMenu({ items, x, y }) {
  const menu = el('div', { class: 'menu', role: 'menu', 'aria-label': 'Orbit 메뉴' })
  const item = (it) => el('button', {
    type: 'button', role: 'menuitem', class: `menu-item${it.danger ? ' is-danger' : ''}`,
    disabled: it.enabled === false, onclick: () => done(it.id),
  }, el('span', { class: 'menu-label', text: it.label }), it.accel && el('span', { class: 'menu-accel', text: it.accel }))

  for (const it of items) {
    if (it.type === 'separator') menu.append(el('div', { class: 'menu-sep', role: 'separator' }))
    else if (it.type === 'group') {
      menu.append(el('div', { class: 'menu-group', role: 'group', 'aria-label': it.label },
        el('span', { class: 'menu-group-label', text: it.label }),
        ...it.items.map((sub) => el('button', {
          type: 'button', class: `menu-item${sub.checked ? ' is-on' : ''}`, onclick: () => done(sub.id),
          ...(sub.checked === undefined ? { role: 'menuitem' } : { role: 'menuitemradio', 'aria-checked': String(sub.checked) }),
        }, sub.label))))
    } else if (it.type === 'note') menu.append(el('p', { class: 'menu-foot', text: it.label }))
    else menu.append(item(it))
  }

  root.append(el('div', { class: 'menu-catch', onmousedown: () => done(null), oncontextmenu: (e) => { e.preventDefault(); done(null) } }), menu)

  // ≡ 버튼 바로 밑. 창 밖으로 나가면 안쪽으로 당겨요
  const w = menu.offsetWidth
  const h = menu.offsetHeight
  menu.style.left = `${Math.max(8, Math.min(x, window.innerWidth - w - 8))}px`
  menu.style.top = `${Math.max(8, Math.min(y, window.innerHeight - h - 8))}px`

  const buttons = () => [...menu.querySelectorAll('button:not(:disabled)')]
  buttons()[0]?.focus()
  document.addEventListener('keydown', (e) => {
    const list = buttons()
    const at = list.indexOf(document.activeElement)
    if (e.key === 'Escape') { e.preventDefault(); done(null) }
    else if (e.key === 'ArrowDown') { e.preventDefault(); list[(at + 1) % list.length]?.focus() }
    else if (e.key === 'ArrowUp') { e.preventDefault(); list[(at - 1 + list.length) % list.length]?.focus() }
    else if (e.key === 'Home') { e.preventDefault(); list[0]?.focus() }
    else if (e.key === 'End') { e.preventDefault(); list[list.length - 1]?.focus() }
  })
}

function renderMessage({ title, message, detail, buttons, defaultId, cancelId, cancelLast }) {
  const kicker = el('p', { class: 'dialog-kicker' })
  kicker.innerHTML = INFO_ICON
  kicker.append(title)
  const actions = el('div', { class: 'dialog-actions' })
  // 기본 버튼(파란색)이 오른쪽 끝에 오도록 나머지를 앞에 둬요. cancelLast 면 그 오른쪽에 취소를 둬요
  const rank = (i) => (cancelLast && i === cancelId ? 2 : i === defaultId ? 1 : 0)
  const order = buttons.map((_, i) => i).sort((a, b) => rank(a) - rank(b))
  for (const i of order) {
    actions.append(el('button', {
      type: 'button', class: `btn${i === defaultId ? ' btn-primary' : ''}`, onclick: () => done(i),
    }, buttons[i]))
  }
  const dialog = el('section', { class: 'dialog', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'msg', 'aria-describedby': detail ? 'detail' : undefined },
    kicker,
    el('h2', { id: 'msg', text: message }),
    detail && el('p', { id: 'detail', class: 'dialog-detail', text: detail }),
    actions)
  root.append(el('div', { class: 'backdrop' }, dialog))
  actions.querySelector('.btn-primary')?.focus() // Enter 는 기본 버튼
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') { e.preventDefault(); done(cancelId) }
  })
}

ui.init().then((init) => {
  if (!init) return
  document.documentElement.dataset.theme = init.theme === 'dark' ? 'dark' : 'light'
  if (init.kind === 'menu') renderMenu(init)
  else renderMessage(init)
})
