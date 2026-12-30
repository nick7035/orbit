import { useRef, useState } from 'react'
import { isMobilePath } from '../../paths.js'
import { isComposingKey } from '../../ime.js'
import { useNavigate } from 'react-router-dom'
import Avatar from '../../components/Avatar.jsx'
import FileTypeIcon from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import VoteCard from '../vote/VoteCard.jsx'
import ReportChatCard from '../../pages/report/ReportChatCard.jsx'
import { formatBytes, formatTime } from '../../format.js'
import { canDeleteMessage, deletedText } from './chatRules.js'
import ContextMenu, { copyToClipboard } from '../../components/ContextMenu.jsx'

const LONG_PRESS_MS = 500

/** 글 안의 @이름 을 멘션 칩으로, http(s) 주소를 누를 수 있는 링크로 보여 줘요 (멘션은 실제로 멘션된 사람만) */
function renderContent(content, mentions, plain = false) {
  // 여러 개 고르기 중에는 링크를 누르면 열리지 않고 메시지가 골라져야 해서 글자로만 보여 줘요
  const linkify = plain ? (text) => [text] : linkifyText
  if (!mentions?.length) return linkify(content, 0)
  const names = mentions.map((m) => m.name).sort((a, b) => b.length - a.length)
  const re = new RegExp(`@(${names.map((n) => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'g')
  const out = []
  let last = 0
  for (const m of content.matchAll(re)) {
    out.push(...linkify(content.slice(last, m.index), last))
    out.push(<span key={`m${m.index}`} className="mention">{m[0]}</span>)
    last = m.index + m[0].length
  }
  out.push(...linkify(content.slice(last), last))
  return out
}

const URL_RE = /https?:\/\/[^\s<>"']+/g
/** 주소 끝에 붙은 문장 부호(마침표·쉼표·닫는 괄호 등)는 링크에서 빼요 */
const TRAILING = /[.,!?;:)\]}'"…]+$/

/** 글 조각에서 주소를 찾아 링크로 바꿔요. offset 은 key 를 겹치지 않게 하려고 받아요 */
function linkifyText(text, offset) {
  const out = []
  let last = 0
  for (const m of text.matchAll(URL_RE)) {
    const url = m[0].replace(TRAILING, '')
    if (!url || !/^https?:\/\/[^/\s]/.test(url)) continue
    out.push(text.slice(last, m.index))
    out.push(<ChatLink key={`u${offset + m.index}`} url={url} />)
    last = m.index + url.length
  }
  out.push(text.slice(last))
  return out
}

/**
 * 채팅 속 링크. 다른 사이트는 새 탭으로 열고,
 * 우리 앱 주소(같은 주소로 접속 중일 때, 예: 팀 클라우드 파일 링크)는 새로고침 없이 이 창에서 바로 그 화면으로 가요
 */
function ChatLink({ url }) {
  const navigate = useNavigate()
  let inside = null
  try {
    const u = new URL(url)
    if (u.origin === window.location.origin) inside = `${u.pathname}${u.search}${u.hash}`
  } catch { /* 이상한 주소는 그냥 새 탭으로 */ }
  return (
    <a className="msg-link" href={url} target="_blank" rel="noopener noreferrer"
      onClick={(e) => {
        e.stopPropagation() // 메시지 고르기·꾹 누르기와 겹치지 않게
        if (inside && !e.ctrlKey && !e.metaKey && !e.shiftKey && e.button === 0) {
          e.preventDefault()
          if (isMobilePath(inside)) window.location.assign(inside)
          else navigate(inside)
        }
      }}>
      {url}
    </a>
  )
}

/**
 * 메시지 하나. 복사·선택·수정·공지로 올리기·지우기는 메시지 메뉴에서 해요:
 *   마우스 우클릭, 휴대폰은 꾹 누르기, 키보드는 Tab 으로 가면 보이는 ⋯ 버튼 (메뉴 키·Shift+F10 도 돼요)
 * 여러 개 고르기(selecting)일 때는 메시지를 누르면 골라지고, Shift 를 누르고 누르면 사이도 같이 골라져요
 * @param last 이어 보낸 묶음의 마지막 메시지인지 (시간을 늘 보여 줘요)
 * @param unread 아직 안 읽은 사람들 (숫자로 보여 주고, 모두 읽으면 사라져요)
 * @param myRole 내 팀 역할 (LEADER·MANAGER·MEMBER). 지우기와 "공지로 올리기"(팀장·관리자)에 써요
 * @param onMakeNotice(message) 있으면 팀장·관리자 메뉴에 "공지로 올리기"
 * @param onCopied() 복사했을 때 (화면에 잠깐 알려 줘요)
 * @param onOpenFile(file) 파일 미리보기 (채팅 안에서), onShowInCloud(file) 팀 클라우드로 가서 보기
 * @param onSelectStart(message) 메뉴의 "선택": 여러 개 고르기를 이 메시지부터 시작
 * @param onToggleSelect(message, shiftKey) 여러 개 고르기 중에 누르면
 */
export default function MessageItem({ message: m, meId, myRole, travel = false, compact, last = true, unread, highlight, selecting, selected, onSelectStart, onToggleSelect, onEdit, onDelete, onHide, onReply, onShowOriginal, onMakeNotice, onVoteUpdated, onOpenFile, onShowInCloud, onCopied }) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(m.content ?? '')
  const [menu, setMenu] = useState(null) // { x, y }
  const press = useRef(null) // 꾹 누르기 { timer, x, y }
  const moreRef = useRef(null)
  const mine = m.sender && String(m.sender.id) === String(meId)
  const canDelete = canDeleteMessage(m, meId, myRole)
  const canNotice = !!onMakeNotice && (myRole === 'LEADER' || myRole === 'MANAGER') && m.type === 'TEXT'
  const canEdit = mine && m.type === 'TEXT'

  const items = []
  if (!m.deleted && onReply && ['TEXT', 'FILE', 'VOTE'].includes(m.type)) {
    items.push({ key: 'reply', label: '답장', icon: 'reply', onSelect: () => onReply(m) })
  }
  if (!m.deleted && m.type === 'TEXT' && m.content) {
    items.push({
      key: 'copy', label: '복사', icon: 'copy',
      onSelect: async () => {
        // 메시지 안에서 글자를 골라 두었으면 그 부분만
        const sel = window.getSelection?.()
        const picked = sel && !sel.isCollapsed && document.getElementById(`msg-${m.id}`)?.contains(sel.anchorNode) ? sel.toString() : ''
        if (await copyToClipboard(picked || m.content)) onCopied?.()
      },
    })
  }
  if (!m.deleted && onSelectStart) {
    items.push({ key: 'select', label: '선택', icon: 'checkCircle', onSelect: () => onSelectStart(m) })
  }
  if (!m.deleted && m.type === 'FILE' && m.file && !m.file.deleted) {
    items.push({ key: 'open', label: '미리보기', icon: 'eye', onSelect: () => onOpenFile?.(m.file) })
    if (onShowInCloud) items.push({ key: 'cloud', label: '팀 클라우드에서 보기', icon: 'folder', onSelect: () => onShowInCloud(m.file) })
  }
  if (!m.deleted && canEdit) {
    items.push({ key: 'edit', label: '수정', icon: 'edit', onSelect: () => { setDraft(m.content); setEditing(true) } })
  }
  if (!m.deleted && canNotice) {
    items.push({ key: 'notice', label: '공지로 올리기', icon: 'megaphone', onSelect: () => onMakeNotice(m) })
  }
  if (onHide) {
    items.push({ key: 'hide', label: '나에게서 삭제', icon: 'eyeOff', danger: true, onSelect: () => onHide(m) })
  }
  if (!m.deleted && canDelete) {
    items.push({ key: 'delete', label: mine ? '모두에게서 삭제' : `${m.sender?.name ?? '알림'} 메시지 삭제 (모두에게서)`, icon: 'trash', danger: true, onSelect: () => onDelete(m) })
  }
  const hasMenu = items.length > 0 && !editing

  const openAt = (x, y) => setMenu({ x, y })
  const openFromButton = () => {
    const r = moreRef.current?.getBoundingClientRect()
    if (r) openAt(mine ? r.left : r.right, r.bottom + 4)
  }

  // 우클릭 (키보드 메뉴 키·Shift+F10 은 좌표가 0 이라 ⋯ 버튼 자리에서 열어요)
  const selectable = selecting && !m.deleted
  const onContextMenu = (e) => {
    if (selecting) {
      e.preventDefault()
      if (selectable) onToggleSelect?.(m, e.shiftKey)
      return
    }
    if (!hasMenu) return
    e.preventDefault()
    if (e.clientX === 0 && e.clientY === 0) openFromButton()
    else openAt(e.clientX, e.clientY)
  }

  // 휴대폰: 꾹 누르기 (iOS 는 contextmenu 가 안 와서 직접 재요)
  const cancelPress = () => {
    if (press.current) window.clearTimeout(press.current.timer)
    press.current = null
  }
  const onPointerDown = (e) => {
    if (selecting || !hasMenu || e.pointerType !== 'touch') return
    const { clientX: x, clientY: y } = e
    press.current = {
      x, y,
      timer: window.setTimeout(() => {
        press.current = null
        swallowClick.current = true // 손을 뗄 때의 클릭이 파일 열기 등으로 가지 않게
        openAt(x, y)
      }, LONG_PRESS_MS),
    }
  }
  const swallowClick = useRef(false)
  const onClickCapture = (e) => {
    if (selecting) {
      // 고르는 중에는 파일 열기·투표 대신 고르기만
      e.preventDefault()
      e.stopPropagation()
      if (selectable) onToggleSelect?.(m, e.shiftKey)
      return
    }
    if (!swallowClick.current) return
    swallowClick.current = false
    e.preventDefault()
    e.stopPropagation()
  }
  const onPointerMove = (e) => {
    if (press.current && Math.hypot(e.clientX - press.current.x, e.clientY - press.current.y) > 8) cancelPress()
  }

  const [savingEdit, setSavingEdit] = useState(false)
  const savingRef = useRef(false) // Enter·저장을 빠르게 두 번 눌러도 한 번만 보내요
  const saveEdit = async () => {
    if (savingRef.current) return
    const v = draft.trim()
    if (!v || v === m.content) { setEditing(false); return }
    savingRef.current = true
    setSavingEdit(true)
    try {
      await onEdit(m, v)
      setEditing(false)
    } catch {
      // 저장 실패: 편집창과 쓴 글을 그대로 둬요 (이유는 화면 위에 보여요)
    } finally {
      savingRef.current = false
      setSavingEdit(false)
    }
  }

  // 주간 리포트 카드 (매주 월요일에 서버가 올려요)
  if (m.refType === 'REPORT' && !m.deleted) return <ReportChatCard message={m} />

  const side = (
    <span className="msg-side">
      {!m.deleted && unread?.length > 0 && (
        <span className="msg-unread num" role="img" aria-label={`${unread.length}명이 안 읽음`} title={`안 읽은 사람: ${unread.map((u) => u.name).join(', ')}`}>
          {unread.length}
        </span>
      )}
      <time className="msg-time">{formatTime(m.createdAt)}</time>
    </span>
  )

  return (
    <article className={`msg${compact ? ' compact' : ''}${last ? '' : ' is-followed'}${mine ? ' mine' : ''}${menu ? ' is-menu' : ''}${highlight ? ' is-highlight' : ''}${selecting ? ' is-selecting' : ''}${selected ? ' is-selected' : ''}`} id={`msg-${m.id}`}
      onContextMenu={onContextMenu} onPointerDown={onPointerDown} onPointerMove={onPointerMove}
      onPointerUp={cancelPress} onPointerCancel={cancelPress} onClickCapture={onClickCapture}>
      {selecting && (
        <button type="button" className="msg-check" role="checkbox" aria-checked={!!selected} disabled={!selectable}
          aria-label={`${m.sender?.name ?? '알림'} ${formatTime(m.createdAt)} 메시지 선택`}>
          {selected && <Icon name="check" size={13} />}
        </button>
      )}
      {!mine && <div className="msg-gutter">{!compact && <Avatar user={m.sender} />}</div>}
      <div className="msg-body">
        {!compact && !mine && (
          <div className="msg-meta">
            <b>{m.sender?.name ?? '시스템'}</b>
          </div>
        )}
        {m.deleted ? (
          <div className="msg-line">
            <p className="msg-text msg-bubble is-deleted">{deletedText(m, travel)}</p>
            {side}
          </div>
        ) : m.type === 'FILE' ? (
          <div className="msg-line is-card">
            <FileBubble message={m} onOpenFile={onOpenFile} />
            {side}
          </div>
        ) : m.type === 'VOTE' && m.vote ? (
          <div className="msg-line is-card">
            <VoteCard vote={m.vote} meId={meId} myRole={myRole} onUpdated={(v) => onVoteUpdated(m.id, v)} />
            {side}
          </div>
        ) : editing ? (
          <div className="msg-edit">
            <textarea className="textarea" value={draft} rows={2} autoFocus aria-label="메시지 수정"
              onChange={(e) => setDraft(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && !e.shiftKey && !isComposingKey(e)) { e.preventDefault(); saveEdit() }
                if (e.key === 'Escape') setEditing(false)
              }} />
            <div style={{ display: 'flex', gap: 6 }}>
              <button type="button" className="btn btn-primary" onClick={saveEdit} disabled={savingEdit}>{savingEdit ? '저장 중…' : '저장'}</button>
              <button type="button" className="btn" onClick={() => setEditing(false)}>취소</button>
            </div>
          </div>
        ) : (
          <div className="msg-line">
            <p className={`msg-text msg-bubble${m.mentions?.some((x) => String(x.id) === String(meId)) ? ' is-mentioned' : ''}${m.reply ? ' has-reply' : ''}`}>
              {m.reply && <ReplyQuote reply={m.reply} onOpen={selecting ? undefined : onShowOriginal} />}
              {renderContent(m.content ?? '', m.mentions, selecting)}
              {m.editedAt && <span className="msg-edited"> (수정됨)</span>}
            </p>
            {side}
          </div>
        )}
      </div>
      {hasMenu && !selecting && (
        <div className="msg-actions">
          <button type="button" ref={moreRef} className="icon-btn" aria-label="메시지 메뉴" aria-haspopup="menu" aria-expanded={!!menu}
            onClick={openFromButton}>
            <Icon name="more" size={15} />
          </button>
        </div>
      )}
      {menu && (
        <ContextMenu x={menu.x} y={menu.y} items={items} label={`${m.sender?.name ?? '알림'} 메시지 메뉴`} onClose={() => setMenu(null)} />
      )}
    </article>
  )
}

/** 파일 말풍선: ReUI FileTypeIcon · 이름 · 크기. 누르면 채팅 안에서 미리보기가 열려요 */
function FileBubble({ message: m, onOpenFile }) {
  const f = m.file
  const newVersion = /새 버전/.test(m.content ?? '')
  if (!f) {
    return <p className="msg-text msg-bubble">{m.content}</p>
  }
  return (
    <button type="button" className={`msg-file${f.deleted ? ' is-deleted' : ''}`} onClick={() => onOpenFile?.(f)} disabled={f.deleted}
      title={f.deleted ? '휴지통에 있는 파일이에요' : `${f.name} 미리보기`}>
      <FileTypeIcon name={f.name} size={36} />
      <span className="msg-file-info">
        <b>{f.name}</b>
        <small className="num">
          {f.deleted ? '휴지통으로 옮겨졌어요' : [formatBytes(f.sizeBytes), newVersion ? '새 버전' : null].filter(Boolean).join(' · ')}
        </small>
      </span>
      {!f.deleted && <span className="msg-file-open" aria-hidden="true"><Icon name="eye" size={15} /></span>}
    </button>
  )
}

/** 답장 말풍선 위에 붙는 원래 메시지 (누르면 그 메시지로 가요) */
function ReplyQuote({ reply, onOpen }) {
  const text = reply.deleted ? '삭제된 메시지예요'
    : reply.type === 'FILE' ? `파일 · ${reply.content ?? ''}`
      : reply.type === 'VOTE' ? `투표 · ${reply.content ?? ''}`
        : reply.content ?? ''
  return (
    <span className="msg-reply" role={onOpen ? 'button' : undefined} tabIndex={onOpen ? 0 : undefined}
      onClick={onOpen ? (e) => { e.stopPropagation(); onOpen(reply.id) } : undefined}
      onKeyDown={onOpen ? (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onOpen(reply.id) } } : undefined}
      title="원래 메시지 보기">
      <b>{reply.sender?.name ?? '알림'}에게 답장</b>
      <span className="msg-reply-text">{text}</span>
    </span>
  )
}
