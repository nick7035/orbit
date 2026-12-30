import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useLocation, useNavigate } from 'react-router-dom'
import { toggleTheme, useTheme } from '../theme.js'
import ContextMenu, { copyToClipboard, tidyMenu } from './ContextMenu.jsx'
import { useWorkspace } from './AppShell.jsx'
import { usesTripPlan } from '../teamMenus.js'
import { APP_HOME, isMobilePath } from '../paths.js'
import { getLoginUser } from '../auth.js'
import { guardLeave } from '../navGuard.js'
import { toId } from '../avatars.js'
import { getDm, openDm } from '../features/dm/dmStore.js'

/**
 * 앱 전체 우클릭 메뉴. 어디를 눌러도 브라우저 메뉴 대신 이 메뉴가 떠요.
 * 화면이 직접 띄우는 메뉴(팀 대화 메시지·채팅방, 할 일 카드, 팀 클라우드 파일)가 먼저예요 (preventDefault 하면 여기선 안 열어요).
 *
 * 메뉴는 누른 곳에서 위로 올라가며 묶음을 모아요:
 *   1) 누른 것 자체  입력칸(잘라내기·복사·붙여넣기·모두 선택) / 고른 글자(복사·웹 검색) / 사진·영상 저장 / 링크 열기 / 사람 / 버튼
 *      링크·버튼에 화면 묶음이 붙어 있으면 그 묶음이 대신해요
 *   2) 속한 곳      화면이 menuScope(...) 로 붙여 둔 묶음 (위젯·일정·알림·팀·파일 트리 등). 가까운 것부터
 *   3) 페이지       뒤로 · 앞으로 · 새로고침 · 다크/라이트 · 대시보드로
 * 복사는 입력칸·고른 글자에만 둬요 (설명·링크·이름 복사 같은 건 넣지 않아요). 새 탭으로 열기도 없어요
 *
 * 항목에 메뉴가 없는 빈 곳에는 usePageMenu(build) 로 올려 둔 "이 화면" 묶음이 나와요 (항목 메뉴가 있으면 안 붙여요)
 *
 * 화면에서 묶음 붙이기:
 *   <li ref={menuScope(() => ({ title: '일정', items: [...] }))}>   // ref 를 이미 쓰면 mergeRefs
 *   items 는 ContextMenu 와 같아요 ({ key, label, icon, onSelect, danger, disabled, hint }, { divider: true })
 * 화면이 메뉴 하나를 통째로 띄우고 싶으면: openContextMenu(e, items, label)
 *
 * 마켓은 일반 웹 페이지처럼 브라우저 우클릭 메뉴를 그대로 써요 (<AppContextMenu native />).
 * 그래서 마켓 화면의 menuScope·usePageMenu 묶음은 뜨지 않고, ⋯ 버튼이 부르는 openContextMenu 만 떠요
 */

const scopes = new WeakMap() // 요소 → () => ({ title, items })
let opener = null

/** 이 요소(와 그 안)를 우클릭하면 메뉴에 묶음을 더해요. 콜백 ref 예요 */
export function menuScope(build) {
  return (el) => {
    if (el) scopes.set(el, build)
  }
}

const pageMenus = [] // 화면이 usePageMenu 로 올려 둔 묶음
const NOT_PAGE = '.ws-side, .ws-topbar, [role="dialog"], .modal, .modal-backdrop' // 사이드바·위 막대·창 안에는 화면 묶음을 안 붙여요

/**
 * 화면 전체의 우클릭 묶음. build() 는 우클릭할 때 불려서 { title, items } 를 돌려줘요 (없으면 null).
 * 누른 곳에 menuScope 묶음이 있거나 입력칸이면 붙이지 않아요
 */
export function usePageMenu(build) {
  const latest = useRef(build)
  useEffect(() => { latest.current = build })
  useEffect(() => {
    const entry = () => latest.current()
    pageMenus.push(entry)
    return () => { pageMenus.splice(pageMenus.indexOf(entry), 1) }
  }, [])
}

/** 메뉴 하나를 통째로 띄우기 (화면 전용) */
export function openContextMenu(e, items, label) {
  e.preventDefault()
  e.stopPropagation()
  const r = e.currentTarget?.getBoundingClientRect?.()
  opener?.({ x: e.clientX || (r ? r.right - 8 : 0), y: e.clientY || (r ? r.top + 8 : 0), items: tidyMenu(items), label })
}

/** 여러 ref 를 한 요소에 */
export function mergeRefs(...refs) {
  return (el) => refs.forEach((r) => {
    if (typeof r === 'function') r(el)
    else if (r) r.current = el
  })
}

const EDITABLE = 'textarea, [contenteditable=""], [contenteditable="true"], input:not([type]), input[type="text"], input[type="search"], input[type="email"], input[type="url"], input[type="tel"], input[type="number"], input[type="password"]'
const PRESSABLE = 'button, [role="button"], [role="tab"], [role="switch"], [role="checkbox"], [role="radio"], [role="option"], [role="menuitem"], summary, select, input[type="checkbox"], input[type="radio"], input[type="file"], input[type="range"], input[type="date"], input[type="datetime-local"], input[type="time"], label'

/** 사람에게 보이는 이름 (버튼 글·aria-label·title·말풍선) */
function visibleText(el) {
  let out = ''
  el.childNodes.forEach((n) => {
    if (n.nodeType === Node.TEXT_NODE) out += n.textContent
    else if (n.nodeType === Node.ELEMENT_NODE && n.getAttribute('aria-hidden') !== 'true' && !n.classList.contains('avatar')) out += ` ${visibleText(n)}`
  })
  return out
}

function nameOf(el) {
  const raw = el.getAttribute('aria-label') || el.getAttribute('data-tip') || el.getAttribute('title')
    || visibleText(el) || el.getAttribute('value') || ''
  const name = raw.replace(/\s+/g, ' ').trim()
  return name.length > 24 ? `${name.slice(0, 24)}…` : name
}

/** 고르는 칸의 이름: aria-label, 아니면 감싼 label 글 (안의 목록 글은 빼고) */
function pickerName(el) {
  const label = el.labels?.[0]
  const raw = el.getAttribute('aria-label')
    || (label ? [...label.childNodes].filter((n) => n !== el && !n.contains?.(el)).map((n) => n.textContent).join(' ') : '')
  return raw.replace(/\s+/g, ' ').trim()
}

/** 입력칸에 글 넣기 (React 가 바뀐 걸 알 수 있게 input 이벤트까지) */
function insertText(el, text) {
  el.focus()
  if (el.isContentEditable) {
    document.execCommand('insertText', false, text)
    return
  }
  const start = el.selectionStart ?? el.value.length
  const end = el.selectionEnd ?? el.value.length
  const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')?.set
  const next = el.value.slice(0, start) + text + el.value.slice(end)
  setter ? setter.call(el, next) : (el.value = next)
  el.dispatchEvent(new Event('input', { bubbles: true }))
  const at = start + text.length
  try { el.setSelectionRange(at, at) } catch { /* number 칸 등은 커서를 못 옮겨요 */ }
}

/** @param native true 면 우클릭은 브라우저에 맡기고, openContextMenu 로 여는 메뉴만 그려요 */
export default function AppContextMenu({ native = false }) {
  const [menu, setMenu] = useState(null) // { x, y, items, label }
  const [toast, setToast] = useState('')
  const navigate = useNavigate()
  const location = useLocation()
  const theme = useTheme()
  const { activeTeam, activeTeamId } = useWorkspace()
  // 여행 팀의 첫 화면은 대시보드가 아니라 여행 계획이에요 (HomePage)
  const planHome = usesTripPlan(activeTeam) ? `/teams/${activeTeamId}/itinerary` : null

  useEffect(() => {
    opener = setMenu
    return () => { if (opener === setMenu) opener = null }
  }, [])

  useEffect(() => {
    if (native) return undefined
    const flash = (text) => {
      setToast(text)
      window.setTimeout(() => setToast(''), 1600)
    }
    const copy = async (text, done) => { if (await copyToClipboard(text)) flash(done) }
    // 저장 안 한 편집이 있는 화면이면 먼저 물어봐요 (링크를 누를 때와 같게)
    const leave = (to) => guardLeave(() => navigate(to, { replace: !!window.history.state?.hdGuard }))
    const go = (href) => {
      let url
      try {
        url = new URL(href, window.location.href)
      } catch {
        return // 이상한 주소는 열지 않아요
      }
      if (url.origin === window.location.origin && isMobilePath(url.pathname)) return window.location.assign(url.href)
      if (url.origin === window.location.origin) leave(url.pathname + url.search + url.hash)
      else window.open(url.href, '_blank', 'noopener')
    }

    const onContextMenu = (e) => {
      if (e.defaultPrevented) return // 화면이 직접 메뉴를 띄웠어요
      const t = e.target instanceof Element ? e.target : e.target?.parentElement
      if (!t || t.closest('.ctx-menu')) return
      e.preventDefault()

      const sections = []
      const own = []

      // 1) 누른 것 자체 ----------------------------------------------------
      const editable = t.closest(EDITABLE)
      const sel = window.getSelection()
      const picked = sel && !sel.isCollapsed ? sel.toString() : ''
      if (editable && !editable.disabled) {
        const readOnly = editable.readOnly || editable.getAttribute('aria-readonly') === 'true'
        const hasSel = editable.isContentEditable ? !!picked
          : (editable.selectionStart ?? 0) !== (editable.selectionEnd ?? 0)
        const isPassword = editable.type === 'password'
        own.push(
          { key: 'undo', label: '실행 취소', icon: 'restore', hint: 'Ctrl+Z', disabled: readOnly, onSelect: () => { editable.focus(); document.execCommand('undo') } },
          { divider: true },
          { key: 'cut', label: '잘라내기', icon: 'clip', hint: 'Ctrl+X', disabled: readOnly || !hasSel || isPassword, onSelect: () => { editable.focus(); document.execCommand('cut') } },
          { key: 'copy', label: '복사', icon: 'copy', hint: 'Ctrl+C', disabled: !hasSel || isPassword, onSelect: () => { editable.focus(); document.execCommand('copy') } },
          {
            key: 'paste', label: '붙여넣기', icon: 'file', hint: 'Ctrl+V', disabled: readOnly,
            onSelect: async () => {
              try {
                insertText(editable, await navigator.clipboard.readText())
              } catch {
                flash('붙여넣기 권한이 없어요. Ctrl+V 로 붙여 넣어 주세요')
              }
            },
          },
          { key: 'all', label: '모두 선택', icon: 'checklist', hint: 'Ctrl+A', onSelect: () => { editable.focus(); editable.select ? editable.select() : document.execCommand('selectAll') } },
        )
      } else if (picked.trim()) {
        const short = picked.trim().replace(/\s+/g, ' ')
        own.push(
          { key: 'copy', label: '복사', icon: 'copy', hint: 'Ctrl+C', onSelect: () => copy(picked, '복사했어요') },
          { key: 'search', label: `웹에서 "${short.length > 12 ? `${short.slice(0, 12)}…` : short}" 검색`, icon: 'search', onSelect: () => window.open(`https://www.google.com/search?q=${encodeURIComponent(short)}`, '_blank', 'noopener') },
        )
      }

      const media = t.closest('img, video')
      // 프로필 사진(.avatar)은 저장 메뉴를 주지 않아요 (사진을 올린 사람 말고는 내려받지 않게)
      if (media && !media.closest('.avatar') && (media.currentSrc || media.src)) {
        const src = media.currentSrc || media.src
        const kind = media.tagName === 'VIDEO' ? '영상' : '사진'
        own.push(
          { divider: true },
          {
            key: 'media-save', label: `${kind} 저장`, icon: 'download',
            onSelect: () => {
              const a = document.createElement('a')
              a.href = src
              a.download = media.getAttribute('alt') || ''
              document.body.appendChild(a)
              a.click()
              a.remove()
            },
          },
        )
      }

      const link = t.closest('a[href]')
      let linkUrl = null
      try {
        linkUrl = link ? new URL(link.getAttribute('href'), window.location.href).href : null
      } catch {
        // 주소가 이상한 링크는 "열기" 를 넣지 않아요
      }
      if (link && linkUrl && !scopes.has(link)) {
        const url = linkUrl
        own.push(
          { divider: true },
          { key: 'link-open', label: `열기${nameOf(link) ? ` · ${nameOf(link)}` : ''}`, icon: 'arrowRight', onSelect: () => (link.download ? link.click() : go(url)) },
        )
      }

      const person = t.closest('[data-user-name]')
      if (person) {
        const name = person.getAttribute('data-user-name')
        const teamId = location.pathname.match(/^\/teams\/(\d+)/)?.[1] ?? activeTeamId
        const peerId = toId(person.getAttribute('data-user-id'))
        const canDm = peerId !== null && getDm().ready === true && peerId !== toId(getLoginUser()?.id)
        own.push(
          { divider: true },
          { title: name },
          canDm && { key: 'user-dm', label: '1:1 대화', icon: 'chat', onSelect: () => openDm({ id: peerId, name }) },
          teamId && { key: 'user-mention', label: `팀 대화에서 @${name} 부르기`, icon: 'at', onSelect: () => navigate(`/teams/${teamId}/chat?mention=${encodeURIComponent(name)}`) },
        )
      }

      // 버튼 자체에 화면 메뉴가 붙어 있으면 (팀 전환기 등) 그 메뉴가 첫 동작을 이미 갖고 있어요
      const press = !editable && !link && t.closest(PRESSABLE)
      if (press && !scopes.has(press)) {
        const disabled = press.disabled || press.getAttribute('aria-disabled') === 'true'
        // 고르는 칸(목록·날짜)은 click() 으로 안 열려서 showPicker 로 펼쳐요
        const picker = press.matches('select, input[type="date"], input[type="datetime-local"], input[type="time"]')
        const name = picker ? pickerName(press) : nameOf(press)
        own.push(
          { divider: true },
          {
            key: 'press', label: `${picker ? '펼치기' : '누르기'}${name ? ` · ${name}` : ''}`, icon: picker ? 'chevronDown' : 'checkCircle', disabled,
            onSelect: () => {
              press.focus?.()
              if (picker) {
                try { press.showPicker() } catch { /* 못 펼치면 칸에 맞춰만 둬요 */ }
              } else press.click()
            },
          },
        )
      }
      if (own.length) sections.push(own)

      // 2) 속한 곳 (화면이 붙여 둔 묶음, 가까운 것부터) ---------------------
      let scoped = false
      for (let el = t; el && el !== document.body; el = el.parentElement) {
        const build = scopes.get(el)
        if (!build) continue
        const s = build(t)
        if (s?.items?.length) sections.push([s.title && { title: s.title }, ...s.items])
        if (s?.items?.some(Boolean)) scoped = true
        if (sections.length >= 4) break
      }
      // 따로 메뉴가 없는 곳에는 "이 화면" 묶음
      if (!scoped && !editable && !t.closest(NOT_PAGE)) {
        for (let i = pageMenus.length - 1; i >= 0 && sections.length < 4; i -= 1) {
          const s = pageMenus[i]()
          if (s?.items?.some(Boolean)) sections.push([s.title && { title: s.title }, ...s.items])
        }
      }

      // 3) 페이지 ----------------------------------------------------------
      const dark = document.documentElement.dataset.theme === 'dark'
      sections.push([
        { title: '페이지' },
        { key: 'back', label: '뒤로', icon: 'arrowLeft', hint: 'Alt+←', disabled: window.history.length <= 1, onSelect: () => navigate(-1) },
        { key: 'forward', label: '앞으로', icon: 'arrowRight', hint: 'Alt+→', onSelect: () => navigate(1) },
        { key: 'reload', label: '새로고침', icon: 'restore', hint: 'F5', onSelect: () => window.location.reload() },
        { key: 'theme', label: dark ? '라이트 모드로' : '다크 모드로', icon: dark ? 'sun' : 'moon', onSelect: () => toggleTheme() },
        location.pathname !== (planHome ?? APP_HOME) && { key: 'home', label: planHome ? '여행 계획으로' : '대시보드로', icon: 'home', onSelect: () => leave(planHome ?? APP_HOME) },
      ])

      const items = tidyMenu(sections.flatMap((s, i) => (i ? [{ divider: true }, ...s] : s)))
      setMenu({ x: e.clientX, y: e.clientY, items, label: '메뉴' })
    }
    document.addEventListener('contextmenu', onContextMenu)
    return () => document.removeEventListener('contextmenu', onContextMenu)
  }, [native, navigate, location.pathname, theme, activeTeamId, planHome])

  return (
    <>
      {menu && <ContextMenu x={menu.x} y={menu.y} items={menu.items} label={menu.label} onClose={() => setMenu(null)} />}
      {toast && createPortal(<p className="ctx-toast" role="status">{toast}</p>, document.body)}
    </>
  )
}
