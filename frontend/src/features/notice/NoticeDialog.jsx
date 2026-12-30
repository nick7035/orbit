import { useEffect, useRef, useState } from 'react'
import { del, get, patch, post, put } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { formatFull } from '../../format.js'

/**
 * 공지 목록 · 보기 · 쓰기 창.
 * 왼쪽은 목록(고정 먼저), 오른쪽은 고른 공지. 팀장·관리자는 쓰기·고치기·고정·지우기와 확인 현황을 볼 수 있어요.
 *   initialId: 처음 보여 줄 공지 (없으면 맨 위)
 *   compose:   있으면 쓰기 화면으로 열어요 ({ title, body, sourceMessageId } 채팅에서 "공지로 올리기")
 */
export default function NoticeDialog({ teamId, travel = false, data, loadFailed, initialId, compose, onRead, onChanged, onClose }) {
  const { notices, canWrite, available } = data
  const [selectedId, setSelectedId] = useState(() => (notices.some((n) => n.id === initialId) ? initialId : notices[0]?.id ?? null))
  const [mode, setMode] = useState(compose && canWrite ? 'new' : 'view') // view | new | edit
  const [error, setError] = useState('')
  // 채팅에서 "공지로 올리기" 로 받은 초안. "새 공지" 를 다시 누르면 버려요 (상관없는 공지에 채팅 메시지가 붙지 않게)
  const [draft, setDraft] = useState(compose ?? null)
  const [busy, setBusy] = useState(false)
  const [clash, setClash] = useState(false) // 고치는 사이 다른 사람이 이 공지를 고쳤어요
  const editing = useRef(null) // { pinned: 고치기 시작할 때의 고정, updatedAt: 내가 보고 고치는 글이 저장된 때 }
  const ask = useAsk()
  // 고른 공지가 없으면(목록이 늦게 왔을 때 등) 맨 위 공지를 보여 줘요
  const selected = notices.find((n) => n.id === selectedId) ?? (selectedId == null ? notices[0] ?? null : null)
  const shownId = selected?.id ?? null

  // 창이 열린 채로 다른 공지 알림을 눌렀거나, 목록이 늦게 와도 그 공지를 찾아 보여 줘요
  const shownInitial = useRef(null)
  useEffect(() => {
    if (initialId == null || shownInitial.current === initialId) return
    if (notices.some((n) => n.id === initialId)) {
      shownInitial.current = initialId
      setSelectedId(initialId)
      setMode('view')
      setError('')
    } else {
      setError('그 공지를 찾을 수 없어요. 지워졌을 수 있어요.')
    }
  }, [initialId, notices])

  const save = async (form) => {
    setError('')
    try {
      if (mode === 'edit' && selected) {
        // 고정은 바꿨을 때만 보내요. 그사이 다른 사람이 바꾼 고정을 되돌리지 않게
        const { pinned, ...text } = form
        await patch(`/api/teams/${teamId}/notices/${selected.id}`, {
          ...text, ...(pinned !== editing.current.pinned && { pinned }), baseUpdatedAt: editing.current.updatedAt,
        })
        setClash(false)
        await onChanged()
      } else {
        const res = await post(`/api/teams/${teamId}/notices`, { ...form, sourceMessageId: draft?.sourceMessageId ?? null })
        await onChanged()
        setDraft(null)
        setSelectedId(res.id)
      }
      setMode('view')
      return true
    } catch (e) {
      if (e.code === 'NOTICE_CHANGED') {
        await onChanged() // 지금 저장된 글을 받아 아래에 보여 줘요
        setClash(true)
      } else setError(e.message)
      return false
    }
  }

  const remove = async (n) => {
    const ok = await ask.confirm({
      title: `'${n.title}' 공지를 지울까요?`,
      description: '확인 기록도 함께 지워지고 되돌릴 수 없어요.',
      confirmText: '삭제',
      danger: true,
    })
    if (!ok || busy) return
    setBusy(true)
    try {
      await del(`/api/teams/${teamId}/notices/${n.id}`)
      await onChanged()
      setSelectedId(null) // 지운 뒤에는 새 목록의 맨 위를 보여 줘요
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  const togglePin = async (n) => {
    if (busy) return
    setBusy(true)
    try {
      await put(`/api/teams/${teamId}/notices/${n.id}/pin`, { pinned: !n.pinned })
      await onChanged()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal title="팀 공지" onClose={onClose} width={820}>
      {ask.node}
      {loadFailed ? (
        <p className="muted">공지를 불러오지 못했어요. 잠시 후 다시 열어 주세요.</p>
      ) : !available ? (
        <p className="muted">서버 DB 에 공지 표가 아직 없어요. 담당자가 마이그레이션(V35)을 적용하면 쓸 수 있어요.</p>
      ) : (
        <div className="notice-dialog">
          <aside className="notice-list" aria-label="공지 목록">
            {canWrite && (
              <button type="button" className="btn btn-primary btn-sm notice-new" onClick={() => { setMode('new'); setDraft(null); setError('') }}>
                <Icon name="plus" size={14} /> 새 공지
              </button>
            )}
            {notices.length === 0 && <p className="muted small notice-empty">아직 공지가 없어요</p>}
            {notices.map((n) => (
              <button
                key={n.id}
                type="button"
                className={`notice-item${n.id === shownId && mode === 'view' ? ' on' : ''}${n.mustRead && !n.readByMe ? ' is-unread' : ''}`}
                aria-current={n.id === shownId && mode === 'view' ? 'true' : undefined}
                onClick={() => { setSelectedId(n.id); setMode('view'); setError('') }}
              >
                <span className="notice-item-tags">
                  {n.pinned && <Icon name="pin" size={12} title="고정" />}
                  {n.mustRead && <span className="notice-tag is-must">필독</span>}
                </span>
                <b>{n.title}</b>
                <small className="muted">{n.author?.name ?? '나간 팀원'} · {formatFull(n.createdAt)}</small>
              </button>
            ))}
          </aside>

          <section className="notice-detail">
            {error && <p className="error-banner" role="alert">{error}</p>}
            {mode === 'edit' && clash && selected && (
              <div className="notice-clash" role="alert">
                <b>고치는 사이 다른 사람이 이 공지를 고쳤어요</b>
                <p className="muted small">지금 저장된 글이에요. 내가 쓰던 글은 아래에 그대로 있고, 저장하면 아래 글로 바뀌어요.</p>
                <blockquote><b>{selected.title}</b>{selected.body && <p>{selected.body}</p>}</blockquote>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => {
                  editing.current = { ...editing.current, updatedAt: selected.updatedAt }
                  setClash(false)
                }}>확인했어요, 이어서 고칠게요</button>
              </div>
            )}
            {mode !== 'view' ? (
              <NoticeForm
                locked={mode === 'edit' && clash}
                key={mode === 'edit' ? `edit-${selected?.id}` : draft ? 'new-chat' : 'new'}
                initial={mode === 'edit' ? selected : { title: draft?.title ?? '', body: draft?.body ?? '', mustRead: false, pinned: true }}
                fromChat={mode === 'new' && !!draft?.sourceMessageId}
                submitLabel={mode === 'edit' ? '저장' : '올리기'}
                onSubmit={save}
                onCancel={() => { setMode('view'); setError('') }}
              />
            ) : selected ? (
              <NoticeView
                key={selected.id}
                teamId={teamId}
                notice={selected}
                canWrite={canWrite}
                onRead={onRead}
                onEdit={() => { editing.current = { pinned: selected.pinned, updatedAt: selected.updatedAt }; setClash(false); setMode('edit'); setError('') }}
                managing={busy}
                onTogglePin={() => togglePin(selected)}
                onDelete={() => remove(selected)}
              />
            ) : (
              <p className="muted notice-empty">{canWrite ? '왼쪽 위 "새 공지"로 첫 공지를 써 보세요.' : `${travel ? '리더' : '팀장'}·관리자가 공지를 올리면 여기에 보여요.`}</p>
            )}
          </section>
        </div>
      )}
    </Modal>
  )
}

function NoticeView({ teamId, notice: n, canWrite, managing, onRead, onEdit, onTogglePin, onDelete }) {
  const [busy, setBusy] = useState(false)
  const [reads, setReads] = useState(null)
  const [readsError, setReadsError] = useState('')
  // 확인 현황을 펼쳐 둔 채 누가 확인하면(내 확인·실시간 갱신) 명단도 다시 받아요
  const readsOpen = !!reads
  useEffect(() => {
    if (!readsOpen) return undefined
    let alive = true
    get(`/api/teams/${teamId}/notices/${n.id}/reads`).then((r) => { if (alive) setReads(r) }).catch(() => {})
    return () => { alive = false }
  }, [n.readCount, readsOpen, teamId, n.id])

  const showReads = async () => {
    if (reads) {
      setReads(null)
      return
    }
    try {
      setReads(await get(`/api/teams/${teamId}/notices/${n.id}/reads`))
      setReadsError('')
    } catch (e) {
      setReadsError(e.message)
    }
  }

  return (
    <article className="notice-view">
      <header>
        <div className="notice-item-tags">
          {n.pinned && <span className="notice-tag"><Icon name="pin" size={11} /> 고정</span>}
          {n.mustRead && <span className="notice-tag is-must">필독</span>}
        </div>
        <h3>{n.title}</h3>
        <p className="muted small notice-meta">
          {n.author && <Avatar user={n.author} size="sm" />}
          {n.author?.name ?? '나간 팀원'} · {formatFull(n.createdAt)}
          {n.updatedAt && n.updatedAt !== n.createdAt && ' · 수정됨'}
        </p>
      </header>
      {n.body ? <p className="notice-body">{n.body}</p> : <p className="muted small">내용 없이 제목만 있어요</p>}

      <footer className="notice-foot">
        {n.mustRead && (n.readByMe ? (
          <span className="notice-done"><Icon name="check" size={14} /> 확인했어요</span>
        ) : (
          <button type="button" className="btn btn-primary btn-sm" disabled={busy}
            onClick={async () => {
              setBusy(true)
              setReadsError('')
              try {
                await onRead(n.id)
              } catch (e) {
                setReadsError(e.message)
              } finally {
                setBusy(false)
              }
            }}>
            <Icon name="check" size={13} /> 확인했어요
          </button>
        ))}
        {canWrite && (
          <div className="notice-manage">
            {n.mustRead && (
              <button type="button" className="link-button small" onClick={showReads} aria-expanded={!!reads}>
                <span className="num">{n.readCount}/{n.memberCount}</span>명 확인 {reads ? '접기' : '보기'}
              </button>
            )}
            <button type="button" className="icon-btn" aria-label={n.pinned ? '고정 풀기' : '띠에 고정'} data-tip={n.pinned ? '고정 풀기' : '띠에 고정'} onClick={onTogglePin} disabled={managing}>
              <Icon name="pin" size={15} />
            </button>
            <button type="button" className="icon-btn" aria-label="수정" data-tip="수정" onClick={onEdit}>
              <Icon name="edit" size={15} />
            </button>
            <button type="button" className="icon-btn" aria-label="삭제" data-tip="삭제" onClick={onDelete} disabled={managing}>
              <Icon name="trash" size={15} />
            </button>
          </div>
        )}
      </footer>
      {readsError && <p className="hint bad" role="alert">{readsError}</p>}
      {reads && (
        <div className="notice-reads">
          <div>
            <b>확인 <span className="num">{reads.read.length}</span></b>
            <ul>{reads.read.map((r) => <li key={r.user.id}>{r.user.name} <small className="muted">{formatFull(r.readAt)}</small></li>)}</ul>
          </div>
          <div>
            <b>아직 <span className="num">{reads.unread.length}</span></b>
            <ul>{reads.unread.map((u) => <li key={u.id}>{u.name}</li>)}</ul>
            {reads.unread.length === 0 && <p className="muted small">모두 확인했어요</p>}
          </div>
        </div>
      )}
    </article>
  )
}

function NoticeForm({ initial, fromChat, submitLabel, locked = false, onSubmit, onCancel }) {
  const [form, setForm] = useState({
    title: initial?.title ?? '',
    body: initial?.body ?? '',
    mustRead: !!initial?.mustRead,
    pinned: initial?.pinned ?? true,
  })
  const [busy, setBusy] = useState(false)
  const set = (key) => (e) => setForm({ ...form, [key]: e.target.type === 'checkbox' ? e.target.checked : e.target.value })

  return (
    <form
      className="notice-form"
      onSubmit={async (e) => {
        e.preventDefault()
        if (!form.title.trim()) return
        setBusy(true)
        await onSubmit({ ...form, title: form.title.trim() })
        setBusy(false)
      }}
    >
      {fromChat && <p className="muted small">채팅 메시지를 공지로 올려요. 제목과 내용을 다듬어도 돼요.</p>}
      <label className="field" htmlFor="notice-title">
        <span>제목</span>
        <input id="notice-title" value={form.title} maxLength={100} onChange={set('title')} placeholder="공지 제목" autoFocus />
      </label>
      <label className="field" htmlFor="notice-body">
        <span>내용</span>
        <textarea id="notice-body" rows={8} maxLength={5000} value={form.body} onChange={set('body')}
          placeholder="공지 내용" />
      </label>
      <div className="notice-form-opts">
        <label className="check"><input type="checkbox" checked={form.mustRead} onChange={set('mustRead')} /> 필독 (팀원이 확인했어요를 눌러요)</label>
        <label className="check"><input type="checkbox" checked={form.pinned} onChange={set('pinned')} /> 팀 대화·할 일 보드 위 띠에 고정</label>
      </div>
      <div className="row">
        <button type="button" className="btn btn-secondary grow" onClick={onCancel} disabled={busy}>취소</button>
        <button type="submit" className="btn btn-primary grow" disabled={busy || locked || !form.title.trim()}>{busy ? '저장 중…' : submitLabel}</button>
      </div>
    </form>
  )
}
