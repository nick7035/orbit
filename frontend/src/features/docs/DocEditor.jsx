import { useEffect, useImperativeHandle, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useAsk, showAlert } from '../../components/AskDialog.jsx'
import Icon from '../../components/Icon.jsx'
import { BLOCKS, addBlock, createDocEditor, headingsOf } from './docEditor.js'
import { endOf } from './docImageNode.js'
import { IMAGE_TYPES } from './docImages.js'
import { openableHref, typedHref } from './docLinks.js'
import { saveMarkdown } from './markdownBlocks.js'

/**
 * 문서 본문. 글이 바뀌어도 다시 그리지 않아요: 밖에서 ref.load(글) 로 열고, 고치면 onChange(글을 만드는 함수) 가 와요.
 * images: 그림 창구 (docImages.js), canImage: 메뉴에 이미지를 보여 줄지
 * tasks: { teamId, sendTask } 체크박스 줄을 카드로 보내기 (처음 준 것만 써요)
 * side: 블록 넣기 · 목차를 그릴 자리 (없으면 안 그려요)
 * ref: { load(text) → 보기만 되는 까닭 또는 null, focus(), busy() → 글자를 조합하거나 그림을 올리는 중인지 }
 */
export default function DocEditor({ ref, editable, label, side, images, canImage = false, tasks, onChange, onOpenLink, onNote }) {
  const box = useRef(null)
  const editorRef = useRef(null)
  const [editor, setEditor] = useState(null)
  const [slash, setSlash] = useState(null)
  const picker = useRef(null)
  const props = useRef({})
  props.current = { onChange, onOpenLink, onNote, images, canImage }

  // 부모가 바로 ref.load 를 부를 수 있게 layout effect 에서 만들어요
  useLayoutEffect(() => {
    let source = null
    const made = createDocEditor({
      element: box.current,
      label,
      onSlash: setSlash,
      onOpenLink: (href) => props.current.onOpenLink?.(href),
      images: () => props.current.images,
      canImage: () => props.current.canImage,
      tasks,
      onNote: (text) => props.current.onNote?.(text),
      onPickImage: () => picker.current?.click(),
      onChange: () => {
        // 이 순간의 문서를 붙잡아 둬요. 글은 저장할 때 만들어요
        const { doc } = made.state
        const from = source
        props.current.onChange?.(() => saveMarkdown(doc, from))
      },
    })
    made.load = (text) => {
      const opened = made.openText(text)
      source = opened.source
      made.touched = false
      made.emit('load')
      return opened.reason
    }
    made.on('focus', () => { made.touched = true })
    const stay = (e) => { if (made.uploading()) e.preventDefault() } // 그림을 올리는 중에 창을 닫으면 물어봐요
    window.addEventListener('beforeunload', stay)
    editorRef.current = made
    setEditor(made)
    return () => {
      window.removeEventListener('beforeunload', stay)
      made.destroy()
      editorRef.current = null
      setEditor(null)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useImperativeHandle(ref, () => ({
    load: (text) => editorRef.current.load(text),
    focus: () => editorRef.current?.commands.focus('start'),
    busy: () => !!editorRef.current && (editorRef.current.view.composing || editorRef.current.uploading()),
  }), [])

  useEffect(() => {
    if (editor && editor.isEditable !== editable) editor.setEditable(editable, false)
  }, [editor, editable])

  /** 글 아래 빈 곳을 누르면 끝에서 이어 써요. 표나 코드로 끝나면 그 아래에 새 줄을 만들어요 */
  const onBelow = (e) => {
    if (e.target !== e.currentTarget || !editor?.isEditable) return
    e.preventDefault()
    const last = editor.state.doc.lastChild
    if (last.isTextblock && !['codeBlock', 'rawBlock'].includes(last.type.name)) editor.commands.focus('end')
    else editor.chain().insertContentAt(editor.state.doc.content.size, { type: 'paragraph' }).focus('end').run()
  }

  const isFiles = (e) => e.dataTransfer.types.includes('Files')
  /** 글 바깥(아래 빈 곳)에 놓아도 맨 끝에 넣어요. 안 막으면 브라우저가 그 파일을 열어 문서를 떠나요 */
  const onDrop = (e) => {
    if (e.defaultPrevented || !isFiles(e)) return
    e.preventDefault()
    if (editor?.isEditable) editor.addImages([...e.dataTransfer.files], endOf(editor.state.doc))
  }

  return (
    <div className="doc-editor" onMouseDown={onBelow} onDragOver={(e) => { if (isFiles(e)) e.preventDefault() }} onDrop={onDrop}>
      <div ref={box} />
      <input ref={picker} type="file" accept={IMAGE_TYPES} multiple hidden onChange={(e) => {
        const files = [...e.target.files]
        e.target.value = ''
        if (files.length) editor.addImages(files)
      }} />
      {editor && slash && <SlashMenu {...slash} box={editor.view.dom} />}
      {editor && side && createPortal(<SideTools editor={editor} editable={editable} canImage={canImage} onPickImage={() => picker.current?.click()} />, side)}
      {editor && editable && <Tools editor={editor} onOpenLink={onOpenLink} />}
    </div>
  )
}

/** 오른쪽 도구: 블록 넣기 · 목차 */
function SideTools({ editor, editable, canImage, onPickImage }) {
  const [heads, setHeads] = useState([])
  useEffect(() => {
    const look = () => setHeads((old) => {
      const now = headingsOf(editor.state.doc)
      return JSON.stringify(old) === JSON.stringify(now) ? old : now // 글자를 칠 때마다 다시 그리지 않게
    })
    look()
    editor.on('update', look)
    editor.on('load', look)
    return () => {
      editor.off('update', look)
      editor.off('load', look)
    }
  }, [editor])
  const top = Math.min(...heads.map((h) => h.level))
  return (
    <>
      {editable && (
        <>
          <h2>블록 넣기</h2>
          {/* 눌러도 글 쓰던 자리가 풀리지 않게 mousedown 을 막아요 */}
          <div className="doc-blocks" onMouseDown={(e) => e.preventDefault()}>
            {BLOCKS.filter((b) => b.key !== 'image' || canImage).map((b) => <button key={b.key} type="button" onClick={() => (b.key === 'image' ? onPickImage() : addBlock(editor, b))}>{b.label}</button>)}
          </div>
        </>
      )}
      <h2>목차</h2>
      {heads.length === 0 && <p className="muted small">제목을 쓰면 여기에 목차가 생겨요.</p>}
      <ul className="docs-side-list">
        {heads.map((h) => (
          <li key={h.index} style={{ paddingLeft: Math.min(h.level - top, 3) * 12 }}>
            <button type="button" title={h.text} onClick={() => editor.view.dom.children[h.index]?.scrollIntoView({ block: 'start', behavior: 'smooth' })}><span>{h.text}</span></button>
          </li>
        ))}
      </ul>
    </>
  )
}

/** 화면 밖으로 나가지 않게: 아래에 자리가 없으면 위로 */
function useFloating(rect, above) {
  const ref = useRef(null)
  const [pos, setPos] = useState(null)
  const { left, top, bottom } = rect
  useLayoutEffect(() => {
    const { width, height } = ref.current.getBoundingClientRect()
    const under = bottom + 6
    const over = top - height - 6
    const y = above ? (over >= 64 ? over : under) : (under + height <= window.innerHeight - 8 ? under : over)
    setPos({ left: Math.max(8, Math.min(left, window.innerWidth - width - 8)), top: Math.max(8, y) })
  }, [left, top, bottom, above])
  return [ref, pos ?? { left: 0, top: 0, visibility: 'hidden' }]
}

function SlashMenu({ items, index, rect, pick, box }) {
  const [ref, style] = useFloating(rect, false)
  useEffect(() => {
    ref.current?.querySelector('[aria-selected="true"]')?.scrollIntoView({ block: 'nearest' })
  }, [index, ref])
  // 글 쓰는 칸에 커서를 둔 채로 고르니, 화면 읽기 도구에는 지금 고른 줄을 따로 알려 줘요
  useEffect(() => {
    box.setAttribute('aria-controls', 'doc-slash')
    box.setAttribute('aria-activedescendant', `doc-slash-${index}`)
    return () => ['aria-controls', 'aria-activedescendant'].forEach((name) => box.removeAttribute(name))
  }, [box, index])
  return createPortal(
    // 눌러도 글 쓰던 자리가 풀리지 않게 mousedown 을 막아요
    <ul id="doc-slash" className="doc-slash" role="listbox" aria-label="넣을 블록" ref={ref} style={style} onMouseDown={(e) => e.preventDefault()}>
      {items.map((item, i) => (
        <li key={item.key} id={`doc-slash-${i}`} role="option" aria-selected={i === index} onClick={() => pick(i)}>
          <span>{item.label}</span>{item.hint && <kbd>{item.hint}</kbd>}
        </li>
      ))}
    </ul>, document.body)
}

const MARKS = [
  { key: 'bold', label: '굵게', text: 'B', run: (c) => c.toggleBold() },
  { key: 'italic', label: '기울임', text: 'I', run: (c) => c.toggleItalic() },
  { key: 'strike', label: '취소선', text: 'S', run: (c) => c.toggleStrike() },
  { key: 'code', label: '코드', text: '</>', run: (c) => c.toggleCode() },
]
const TABLE = [
  { key: 'row', label: '행 추가', run: (c) => c.addRowAfter() },
  { key: 'col', label: '열 추가', run: (c) => c.addColumnAfter() },
  { key: 'row-x', label: '행 삭제', run: (c) => c.deleteRow() },
  { key: 'col-x', label: '열 삭제', run: (c) => c.deleteColumn() },
  { key: 'x', label: '표 삭제', run: (c) => c.deleteTable() },
]

/** 고른 글 위에 뜨는 꾸미기 도구, 링크 안의 링크 도구, 표 위의 표 도구. 키보드로는 Ctrl+/ 나 Alt+F10 으로 들어가고 Esc 로 나와요 */
function Tools({ editor, onOpenLink }) {
  const [view, setView] = useState(null) // { kind, rect }
  const dialog = useAsk()
  const mouse = useRef(false)
  const bar = useRef(null)

  useEffect(() => {
    const look = () => {
      if (mouse.current || editor.view.composing) return setView(null)
      if (!editor.isFocused) {
        // 도구로 옮겨 간 것이면 그대로 둬요. 어디로 갔는지는 조금 뒤에 알 수 있어요
        setTimeout(() => { if (!editor.isDestroyed && !editor.isFocused && !bar.current?.contains(document.activeElement)) setView(null) })
        return undefined
      }
      const { from, to, empty, $from, node } = editor.state.selection
      if (node?.type.name === 'image') return setView({ kind: 'image', rect: editor.view.nodeDOM(from).getBoundingClientRect() })
      const coords = (pos, side) => editor.view.coordsAtPos(pos, side)
      if (!empty && !editor.isActive('codeBlock') && !editor.isActive('rawBlock') && editor.state.doc.textBetween(from, to).trim()) {
        const a = coords(from, 1)
        return setView({ kind: 'text', rect: { left: a.left, top: a.top, bottom: coords(to, -1).bottom } })
      }
      if (empty && editor.isActive('link')) return setView({ kind: 'link', rect: coords(from) })
      for (let d = $from.depth; d > 0; d--) {
        if ($from.node(d).type.name !== 'table') continue
        const { left, top, bottom } = editor.view.nodeDOM($from.before(d)).getBoundingClientRect()
        return setView({ kind: 'table', rect: { left, top: Math.max(top, 110), bottom } })
      }
      return setView(null)
    }
    // 끌어서 고르는 동안에는 도구가 손 밑에서 뜨지 않게 뗀 다음에 보여요
    const down = (e) => { if (editor.view.dom.contains(e.target)) { mouse.current = true; setView(null) } }
    const up = () => { if (mouse.current) { mouse.current = false; setTimeout(() => !editor.isDestroyed && look()) } }
    // Alt+F10 은 노트북에서 Fn 까지 눌러야 하거나 다른 프로그램이 가져갈 때가 있어서 Ctrl+/ 도 받아요.
    // 한글 입력 중에도 맞게 글자(key) 말고 자리(code)로 봐요
    const enter = (e) => {
      const asked = (e.altKey && e.key === 'F10') || ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.code === 'Slash')
      if (!asked || !bar.current) return
      e.preventDefault()
      bar.current.querySelector('button')?.focus()
    }
    const { dom } = editor.view
    dom.addEventListener('keydown', enter)
    const events = ['transaction', 'focus', 'blur']
    events.forEach((name) => editor.on(name, look))
    document.addEventListener('mousedown', down)
    document.addEventListener('mouseup', up)
    window.addEventListener('scroll', look, true)
    window.addEventListener('resize', look)
    return () => {
      dom.removeEventListener('keydown', enter)
      events.forEach((name) => editor.off(name, look))
      document.removeEventListener('mousedown', down)
      document.removeEventListener('mouseup', up)
      window.removeEventListener('scroll', look, true)
      window.removeEventListener('resize', look)
    }
  }, [editor])

  const onKeyDown = (e) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key]
    if (e.key === 'Escape') editor.commands.focus()
    else if (step) {
      const all = [...bar.current.querySelectorAll('button')]
      all[(all.indexOf(document.activeElement) + step + all.length) % all.length].focus()
    } else return
    e.preventDefault()
  }
  const onBlur = (e) => {
    if (!bar.current?.contains(e.relatedTarget) && !editor.view.dom.contains(e.relatedTarget)) setView(null)
  }
  const run = (item) => item.run(editor.chain().focus()).run()
  const editLink = async () => {
    const old = editor.getAttributes('link').href
    const typed = await dialog.ask({ title: old ? '링크 고치기' : '링크 넣기', label: '주소', defaultValue: old, placeholder: 'https://', maxLength: 2000 })
    if (editor.isDestroyed) return
    if (typed) {
      const href = typedHref(typed)
      if (href) editor.chain().focus().extendMarkRange('link').setLink({ href }).run()
      else await showAlert({ title: '넣을 수 없는 주소예요', description: 'http · https 주소나 메일 주소를 적어 주세요.' })
    } else editor.commands.focus()
  }
  const editAlt = async () => {
    const { from, node } = editor.state.selection
    const alt = await dialog.ask({ title: '그림 설명', description: '그림이 안 보일 때와 화면을 읽어 주는 도구, AI 도구가 이 글을 써요.', label: '설명', defaultValue: node.attrs.alt ?? '', maxLength: 200 })
    if (editor.isDestroyed || alt == null || editor.state.doc.nodeAt(from) !== node) return
    editor.chain().setNodeSelection(from).updateAttributes('image', { alt }).focus().run()
  }
  const linkOn = editor.isActive('link')
  const href = linkOn ? openableHref(editor.getAttributes('link').href) : null
  const linkTools = (
    <>
      {href && <button type="button" onClick={() => onOpenLink?.(href)}>링크 열기</button>}
      <button type="button" onClick={editLink}><Icon name="link" size={14} /> {linkOn ? '주소 고치기' : '링크'}</button>
      {linkOn && <button type="button" onClick={() => editor.chain().focus().extendMarkRange('link').unsetLink().run()}>링크 떼기</button>}
    </>
  )

  return (
    <>
      {dialog.node}
      {view && (
        <Bubble rect={view.rect} bar={bar} onKeyDown={onKeyDown} onBlur={onBlur} label={{ table: '표 도구', image: '그림 도구' }[view.kind] ?? '글 꾸미기'}>
          {view.kind === 'image' && <button type="button" onClick={editAlt}>설명 고치기</button>}
          {view.kind === 'image' && <button type="button" onClick={() => editor.chain().focus().deleteSelection().run()}>그림 빼기</button>}
          {view.kind === 'text' && MARKS.map((m) => (
            <button key={m.key} type="button" className={`is-${m.key}`} aria-label={m.label} title={m.label}
              aria-pressed={editor.isActive(m.key)} onClick={() => run(m)}>{m.text}</button>
          ))}
          {['text', 'link'].includes(view.kind) && linkTools}
          {view.kind === 'table' && TABLE.map((m) => <button key={m.key} type="button" onClick={() => run(m)}>{m.label}</button>)}
        </Bubble>
      )}
    </>
  )
}

function Bubble({ rect, label, children, bar, ...on }) {
  const [ref, style] = useFloating(rect, true)
  useEffect(() => {
    bar.current = ref.current
    return () => { bar.current = null }
  }, [bar, ref])
  return createPortal(
    <div className="doc-bubble" role="toolbar" aria-label={label} ref={ref} style={style} onMouseDown={(e) => e.preventDefault()} {...on}>{children}</div>,
    document.body)
}
