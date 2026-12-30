import { useEffect, useRef, useState } from 'react'
import { useTheme } from '../../theme.js'
import { removeDraft } from '../../lib/docDrafts.js'
import { kstShort } from '../../format.js'
import CopyButton from '../../components/CopyButton.jsx'
import { LiveDoc } from './live.js'
import { languageOf, monaco } from './monaco.js'
import Icon from '../../components/Icon.jsx'

const STATE_LABEL = {
  loading: '불러오는 중…',
  saved: '저장됨',
  dirty: '편집 중',
  saving: '저장 중…',
  error: '연결 문제 — 다시 시도 중',
  failed: '저장 안 됨',
}

/** 팀원 색 (사용자 id 로 정해요) */
export const PEER_COLORS = ['#e8590c', '#2f9e44', '#1971c2', '#9c36b5', '#c2255c', '#0c8599', '#f08c00', '#5f3dc4']
export const peerColor = (userId) => PEER_COLORS[Math.abs(Number(userId)) % PEER_COLORS.length]

/**
 * 파일 하나 편집기 (Monaco + 실시간 공동 편집).
 * @param peers  이 파일을 보고 있는 다른 팀원 [{userId, name, line, column}]
 * @param onCursor 내 커서가 움직였을 때 (줄, 칸)
 * @param onLeft 닫을 때 보내지 못한 코드가 있으면 (live.js 의 onLeft)
 * @param flushRef 바깥(커밋·불러오기)에서 "지금 바로 저장"을 부를 수 있게 넣어 줘요
 */
export default function CodeEditor({ docId, path, peers, onCursor, onGone, onError, onLeft, onStateChange, flushRef, readOnly }) {
  const theme = useTheme()
  const boxRef = useRef(null)
  const liveRef = useRef(null)
  const editorRef = useRef(null)
  // 읽기 전용은 세 가지를 합쳐요: 내용을 받기 전, 서버가 읽기 전용이라고 한 문서, 보호 브랜치(readOnly prop)
  const roRef = useRef({ loaded: false, server: false, prop: !!readOnly })
  roRef.current.prop = !!readOnly
  const applyReadOnly = (editor) => {
    const r = roRef.current
    if (!editor || liveRef.current?.failed) return // 저장이 막힌 문서(live.fail)는 계속 읽기 전용
    editor.updateOptions({ readOnly: !r.loaded || r.server || r.prop })
  }
  const decoRef = useRef(null)
  const widgetsRef = useRef(new Map()) // userId → 이름표 위젯
  const [state, setState] = useState('loading')
  const [notice, setNotice] = useState('')
  // 다른 사람 변경에 같이 온 커서 위치 (위치 알림보다 빨라요)
  const [typing, setTyping] = useState(() => new Map())
  const [drafts, setDrafts] = useState([]) // 이 PC 에 남았지만 파일이 바뀌어서 넣지 못한 코드
  const cbRef = useRef({ onCursor, onGone, onError, onLeft, onStateChange, path })
  cbRef.current = { onCursor, onGone, onError, onLeft, onStateChange, path }

  useEffect(() => {
    monaco.editor.setTheme(theme === 'dark' ? 'orbit-dark' : 'orbit-light')
  }, [theme])

  useEffect(() => {
    const editor = monaco.editor.create(boxRef.current, {
      value: '',
      language: languageOf(path),
      theme: theme === 'dark' ? 'orbit-dark' : 'orbit-light',
      automaticLayout: true,
      minimap: { enabled: false },
      fontFamily: "'IBM Plex Mono', ui-monospace, 'D2Coding', Consolas, monospace",
      fontSize: 13.5,
      tabSize: 2,
      scrollBeyondLastLine: false,
      readOnly: true, // 내용을 받기 전까지
      renderWhitespace: 'selection',
      fixedOverflowWidgets: true,
      // top: 첫 줄에서도 팀원 이름표가 글자를 가리지 않게. bottom: 끝까지 내리면 마지막 줄이 오른쪽 아래 대화 버튼 위로 오게
      padding: { top: 14, bottom: 64 },
    })
    editorRef.current = editor
    roRef.current.loaded = false // 새 파일: 내용을 받을 때까지 읽기 전용
    roRef.current.server = false
    decoRef.current = editor.createDecorationsCollection([])

    const live = new LiveDoc({
      docId,
      editor,
      path: () => cbRef.current.path,
      onLeft: (how, name) => cbRef.current.onLeft?.(how, name),
      onDraft: (draft) => setDrafts((list) => [...list.filter((d) => d.key !== draft.key), draft]),
      onState: (s) => {
        setState(s)
        cbRef.current.onStateChange?.(s)
      },
      onError: (msg) => cbRef.current.onError?.(msg),
      onReady: (_, serverReadOnly) => {
        roRef.current.loaded = true
        roRef.current.server = !!serverReadOnly
        applyReadOnly(editor)
      },
      onGone: () => cbRef.current.onGone?.(),
      onReset: (how) => {
        if (how === 'kept') setNotice('다른 사람이 GitHub 에서 새로 불러왔어요. 내가 친 내용은 다시 넣었어요.')
        else if (how === 'dropped') setNotice('다른 사람이 GitHub 에서 새로 불러와서 저장 안 된 내용 일부가 사라졌을 수 있어요.')
        else setNotice('최신 내용으로 다시 맞췄어요.')
        setTimeout(() => setNotice(''), 6000)
      },
      onRemote: (m) => {
        if (!m.userId || !m.line) return
        setTyping((prev) => new Map(prev).set(m.userId, { userId: m.userId, name: m.name, line: m.line, column: m.column, at: Date.now() }))
      },
      selection: () => {
        const p = editor.getPosition()
        return p ? { line: p.lineNumber, column: p.column } : {}
      },
    })
    liveRef.current = live
    live.start()
    if (flushRef) flushRef.current = () => live.flush()

    // 되돌리기는 Yjs 로 (내가 친 것만 되돌려요. 다른 사람 입력은 그대로)
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyZ, () => live.undo())
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyMod.Shift | monaco.KeyCode.KeyZ, () => live.redo())
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyY, () => live.redo())
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => live.flush())

    const sub = editor.onDidChangeCursorPosition((e) => {
      if (live.applyingRemote) return
      cbRef.current.onCursor?.(e.position.lineNumber, e.position.column)
    })
    // 창을 닫을 때: 보내지 못한 코드는 이 PC 에 둬요. 둘 자리가 없을 때만 닫기 전에 물어요
    const onUnload = (e) => {
      if (live.unsent() && !live.keepDraft()) e.preventDefault()
      live.sendOutbox()
    }
    window.addEventListener('beforeunload', onUnload)

    return () => {
      if (flushRef?.current) flushRef.current = null
      window.removeEventListener('beforeunload', onUnload)
      sub.dispose()
      // 편집기와 먼저 떼고, 남은 변경은 보내서 저장해요 (기다리지 않아요)
      live.close()
      widgetsRef.current.clear() // 이름표는 이 편집기의 것이라 다음 편집기에서 다시 만들어요
      decoRef.current = null
      editorRef.current = null
      editor.getModel()?.dispose()
      editor.dispose()
    }
  }, [docId]) // eslint-disable-line react-hooks/exhaustive-deps

  // 이름만 바뀌면 편집기는 그대로 두고 색칠하는 언어만 바꿔요 (커서와 되돌리기가 남아요)
  useEffect(() => {
    const model = editorRef.current?.getModel()
    if (model) monaco.editor.setModelLanguage(model, languageOf(path))
  }, [path])

  // 편집 중에 보호 설정이 바뀌어도 바로 반영해요
  useEffect(() => { applyReadOnly(editorRef.current) }, [readOnly]) // eslint-disable-line react-hooks/exhaustive-deps

  // 다른 팀원 커서: 세로줄 + 이름표 (이름표는 위젯이라 글자 사이에 끼어들지 않아요)
  useEffect(() => {
    const editor = editorRef.current
    const model = editor?.getModel()
    if (!model || !decoRef.current) return
    const merged = new Map()
    for (const p of peers || []) merged.set(p.userId, p)
    for (const t of typing.values()) {
      const p = merged.get(t.userId)
      if (!p || (t.at || 0) >= (p.at || 0)) merged.set(t.userId, { ...p, ...t })
    }
    const list = [...merged.values()].filter((p) => p.line > 0 && p.line <= model.getLineCount())
    decoRef.current.set(list.map((p) => {
      const idx = Math.abs(Number(p.userId)) % PEER_COLORS.length
      const col = Math.min(p.column || 1, model.getLineMaxColumn(p.line))
      return {
        range: new monaco.Range(p.line, col, p.line, col),
        options: {
          className: `peer-caret peer-${idx}`,
          stickiness: monaco.editor.TrackedRangeStickiness.NeverGrowsWhenTypingAtEdges,
          hoverMessage: { value: p.name },
        },
      }
    }))
    const widgets = widgetsRef.current
    const keep = new Set()
    for (const p of list) {
      keep.add(p.userId)
      const idx = Math.abs(Number(p.userId)) % PEER_COLORS.length
      const col = Math.min(p.column || 1, model.getLineMaxColumn(p.line))
      let w = widgets.get(p.userId)
      if (!w) {
        const node = document.createElement('div')
        node.className = `peer-label peer-bg-${idx}`
        w = {
          node, pos: null,
          getId: () => `peer-${p.userId}`,
          getDomNode: () => node,
          getPosition: () => ({ position: w.pos, preference: [monaco.editor.ContentWidgetPositionPreference.ABOVE, monaco.editor.ContentWidgetPositionPreference.BELOW] }),
        }
        widgets.set(p.userId, w)
        w.pos = { lineNumber: p.line, column: col }
        node.textContent = p.name
        editor.addContentWidget(w)
      } else {
        w.pos = { lineNumber: p.line, column: col }
        w.node.textContent = p.name
        editor.layoutContentWidget(w)
      }
    }
    for (const [id, w] of widgets) {
      if (!keep.has(id)) {
        editor.removeContentWidget(w)
        widgets.delete(id)
      }
    }
  }, [peers, typing, state])

  // 커서 위치는 잠시 뒤 사라져요 (위치 알림이 이어받아요)
  useEffect(() => {
    if (!typing.size) return
    const t = setTimeout(() => setTyping((prev) => {
      const now = Date.now()
      return new Map([...prev].filter(([, v]) => now - v.at < 30_000))
    }), 30_000)
    return () => clearTimeout(t)
  }, [typing])

  return (
    <div className="code-editor">
      <div className="code-editor-bar">
        <span className="code-path" title={path}>{path}</span>
        {readOnly
          ? <span className="code-state"><Icon name="lock" size={12} className="icon-inline" />보기만</span>
          : <span className={`code-state state-${state}`} aria-live="polite">{STATE_LABEL[state] || state}</span>}
      </div>
      {notice && <div className="code-notice" role="status">{notice}</div>}
      {drafts.map((d) => (
        <div key={d.key} className="code-notice code-draft" role="status">
          <span className="grow">{kstShort(new Date(d.at))}에 보내지 못한 코드가 이 PC 에 남아 있어요. 그사이 파일이 바뀌어서 자동으로 넣지 않았어요.</span>
          <CopyButton text={d.text} label="코드 복사" />
          <button type="button" className="btn btn-ghost btn-sm"
            onClick={() => { removeDraft(d.key); setDrafts((list) => list.filter((x) => x.key !== d.key)) }}>지우기</button>
        </div>
      ))}
      <div className="code-editor-box" ref={boxRef} />
    </div>
  )
}
