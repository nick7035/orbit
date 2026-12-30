import { Editor, Extension } from '@tiptap/core'
import { Placeholder } from '@tiptap/extensions'
import { Fragment, Slice } from '@tiptap/pm/model'
import { EditorState, Plugin, PluginKey } from '@tiptap/pm/state'
import { matchText } from '../cloud/cloudSearch.js'
import { docImage, docUploads, onlyPicture } from './docImageNode.js'
import { isPassingHref, keepableHref, openableHref } from './docLinks.js'
import { docTaskSender, taskItemWithCard } from './docTaskNode.js'
import { docExtensions } from './docSchema.js'
import { HEAD } from './markdownNodes.js'
import { openMarkdown, writeMarkdown } from './markdownBlocks.js'

/** "/" 메뉴에 나오는 블록. words: 이 말로도 찾아요 */
export const BLOCKS = [
  { key: 'h1', label: '제목 1', hint: '#', words: 'heading 큰제목', run: (c) => c.setNode('heading', { level: 1 }) },
  { key: 'h2', label: '제목 2', hint: '##', words: 'heading', run: (c) => c.setNode('heading', { level: 2 }) },
  { key: 'h3', label: '제목 3', hint: '###', words: 'heading 작은제목', run: (c) => c.setNode('heading', { level: 3 }) },
  { key: 'bullet', label: '목록', hint: '-', words: 'list 글머리', run: (c) => c.toggleBulletList() },
  { key: 'ordered', label: '번호 목록', hint: '1.', words: 'number list 숫자', run: (c) => c.toggleOrderedList() },
  { key: 'task', label: '체크박스', hint: '[ ]', words: 'todo check 할일', run: (c) => c.toggleTaskList() },
  { key: 'table', label: '표', words: 'table', run: (c) => c.insertTable({ rows: 3, cols: 3, withHeaderRow: true }) },
  { key: 'code', label: '코드', hint: '```', words: 'code', run: (c) => c.setNode('codeBlock') },
  { key: 'quote', label: '인용', hint: '>', words: 'quote', run: (c) => c.toggleBlockquote() },
  { key: 'rule', label: '구분선', hint: '---', words: 'line divider 가로줄', run: (c) => c.setHorizontalRule() },
  // 파일을 고른 다음에 넣어요 (onPickImage)
  { key: 'image', label: '이미지', words: 'image picture 그림 사진', run: (c) => c },
]

const inTable = ($pos) => {
  for (let d = $pos.depth; d > 0; d--) if ($pos.node(d).type.name === 'table') return true
  return false
}

/**
 * 줄 맨 앞의 "/찾는말". 열렸으면 { from, to, query }.
 * 한글을 조합하는 중에도 글자가 문서에 들어와 있어서 그대로 찾을 수 있어요
 */
export function slashAt(state) {
  const { empty, $from } = state.selection
  if (!empty || $from.parent.type.name !== 'paragraph' || inTable($from)) return null
  const before = $from.parent.textBetween(0, $from.parentOffset, undefined, '\ufffc')
  const query = before.match(/^\/([^\s/]{0,12})$/)?.[1]
  return query === undefined ? null : { from: $from.start(), to: $from.pos, query }
}

/** 목차. index: 문서의 몇 번째 블록인지 */
export function headingsOf(doc) {
  const out = []
  doc.forEach((node, _, index) => {
    const text = node.type.name === 'heading' ? node.textContent.trim() : ''
    if (text) out.push({ index, level: node.attrs.level, text })
  })
  return out
}

/**
 * 옆의 버튼으로 블록 넣기. 제목 · 목록 · 인용은 지금 줄을 바꾸고, 표 · 코드 · 구분선은 쓰던 줄을 건드리지 않게 그 아래에 넣어요.
 * 아직 글을 누른 적이 없으면(editor.touched) 맨 끝에 넣어요
 */
export function addBlock(editor, item) {
  const { doc, selection } = editor.state
  const $from = editor.touched ? selection.$from : null
  const line = $from ? $from.parent : doc.lastChild
  const empty = line.type.name === 'paragraph' && line.content.size === 0
  // 코드 · 원문 블록은 제목으로 바꾸면 깨지고, 표의 칸에는 글만 들어가요. 그 아래에 새로 넣어요
  const closed = $from && (line.type.spec.code || inTable($from))
  const below = closed || (!empty && (!$from || ['table', 'code', 'rule'].includes(item.key)))
  const chain = editor.chain()
  if (below) {
    const at = $from?.depth ? $from.after(1) : doc.content.size
    chain.insertContentAt(at, { type: 'paragraph' }).setTextSelection(at + 1)
  } else if (!$from) chain.setTextSelection(doc.content.size - 1)
  return item.run(chain).focus().run()
}

/** 붙여넣는 것에서 곧 끊기는 임시 주소를 빼요. 뺀 것이 없으면 받은 그대로 돌려줘요 */
export function dropPassing(slice) {
  let found = false
  const clean = (fragment) => {
    const out = []
    fragment.forEach((node) => {
      if (node.type.name === 'image' && isPassingHref(node.attrs.src)) {
        found = true
        return
      }
      const marks = node.marks.filter((m) => m.type.name !== 'link' || !isPassingHref(m.attrs.href))
      if (marks.length !== node.marks.length) found = true
      out.push((node.isLeaf ? node : node.copy(clean(node.content))).mark(marks))
    })
    return Fragment.from(out)
  }
  const content = clean(slice.content)
  return found ? new Slice(content, slice.openStart, slice.openEnd) : slice
}

const slashKey = new PluginKey('docSlash')

/** onSlash({ items, index, rect, pick }) 또는 onSlash(null). 메뉴 모양은 화면이 그려요 */
const Slash = Extension.create({
  name: 'docSlash',
  priority: 1000, // Enter · 화살표를 목록 나누기보다 먼저 받아요
  addOptions: () => ({ onSlash: () => {}, onPickImage: () => {}, canImage: () => false }),
  addProseMirrorPlugins() {
    const { editor, options } = this
    let open = null // { from, to, query, items, index }
    let dismissed = null // Esc 로 닫은 자리
    let pickAfterCompose = false

    const show = (view) => {
      if (!open) return options.onSlash(null)
      const { left, top, bottom } = view.coordsAtPos(open.from)
      return options.onSlash({ items: open.items, index: open.index, rect: { left, top, bottom }, pick })
    }
    const close = (view) => {
      open = null
      show(view)
    }
    function pick(index = open?.index) {
      const item = open?.items[index]
      if (!item) return
      const { from, to } = open
      close(editor.view)
      item.run(editor.chain().focus().deleteRange({ from, to })).run()
      if (item.key === 'image') options.onPickImage()
    }
    const update = (view) => {
      const at = view.editable && view.hasFocus() ? slashAt(view.state) : null
      if (!at) {
        dismissed = null
        if (open) close(view)
        return
      }
      if (dismissed === at.from) return
      if (open?.from === at.from && open.query === at.query) return
      // 목록 항목 안의 제목처럼 그 자리에 못 넣는 것은 빼요
      const items = BLOCKS.filter((b) => (b.key !== 'image' || options.canImage()) && matchText(`${b.label} ${b.words}`, at.query)
        && b.run(editor.can().chain().deleteRange(at)).run())
      open = items.length ? { ...at, items, index: 0 } : null
      show(view)
    }
    const isEnter = (e) => e.code === 'Enter' || e.code === 'NumpadEnter'

    return [new Plugin({
      key: slashKey,
      view: () => ({ update, destroy: () => options.onSlash(null) }),
      props: {
        handleKeyDown(view, e) {
          if (!open) return false
          const step = { ArrowDown: 1, ArrowUp: -1 }[e.key]
          if (step) {
            open.index = (open.index + step + open.items.length) % open.items.length
            show(view)
          } else if (e.key === 'Enter' || e.key === 'Tab') pick()
          else if (e.key === 'Escape') {
            dismissed = open.from
            close(view)
          } else return false
          return true
        },
        handleDOMEvents: {
          // 한글을 조합하는 중에 누른 Enter 는 handleKeyDown 에 안 와요. 조합이 끝난 다음에 골라요
          keydown(view, e) {
            if (open && isEnter(e) && (e.isComposing || e.keyCode === 229)) pickAfterCompose = true
            return false
          },
          beforeinput(view, e) {
            if (!pickAfterCompose || !/^insert(Paragraph|LineBreak)$/.test(e.inputType)) return false
            e.preventDefault()
            return true
          },
          compositionend(view) {
            if (!pickAfterCompose) return false
            setTimeout(() => {
              pickAfterCompose = false
              if (!view.isDestroyed) {
                update(view)
                pick()
              }
            }, 30)
            return false
          },
          blur(view) {
            pickAfterCompose = false
            if (open) close(view)
            return false
          },
        },
      },
    })]
  },
})

/** 문서 편집기에서만 쓰는 것. 블록 종류(스키마)는 docSchema.js 와 같아야 해요 */
function editorExtensions({ onSlash, onPickImage, canImage, images, onNote, tasks, onOpenLink }) {
  return [
    ...docExtensions.map((ext) => {
      if (ext.name === 'image') return docImage(images)
      if (ext.name === 'taskItem' && tasks) return taskItemWithCard(ext, { teamId: tasks.teamId, onOpenLink })
      if (ext.name !== 'starterKit') return ext
      return ext.configure({
        link: {
          ...ext.options.link, isAllowedUri: keepableHref,
          HTMLAttributes: { target: '_blank', rel: 'noopener noreferrer nofollow' },
        },
      })
    }),
    Placeholder.configure({
      placeholder: ({ editor, node }) => {
        if (node.type.name === 'heading') return `제목 ${node.attrs.level}`
        if (node.type.name !== 'paragraph') return ''
        return editor.isEmpty ? '내용을 써 보세요. / 를 누르면 표 · 체크박스 같은 블록을 고를 수 있어요' : '/ 를 눌러 블록 고르기'
      },
    }),
    Slash.configure({ onSlash, onPickImage, canImage }),
    docUploads({ images, onNote }),
    ...(tasks ? [docTaskSender({ ...tasks, onNote })] : []),
  ]
}

/**
 * @param onOpenLink 링크를 눌렀을 때 (고치는 중에는 Ctrl · ⌘ 와 같이). 열 수 있는 주소만 와요
 * @param images () => 그림 창구 (docImages.js). 없으면 그림은 이름만 보여요
 * @param onPickImage 메뉴에서 이미지를 골랐을 때. 파일을 고르게 한 다음 editor.addImages 를 불러 주세요
 * @param canImage () => 메뉴에 이미지를 보여 줄지
 * @param tasks { teamId, sendTask } 체크박스 줄을 카드로 (docTasks.js). 없으면 버튼이 없어요
 * @param onNote 못 한 까닭. 글자 또는 { text, to, linkText }
 */
export function createDocEditor({ element, editable = true, label = '문서 내용', onChange, onSlash = () => {}, onOpenLink, images = () => null, onPickImage, canImage, tasks, onNote = () => {} }) {
  const editor = new Editor({
    element,
    editable,
    extensions: editorExtensions({ onSlash, onPickImage, canImage, images, onNote, tasks, onOpenLink }),
    onUpdate: () => onChange?.(),
    editorProps: {
      attributes: { class: 'doc-body', role: 'textbox', 'aria-multiline': 'true', 'aria-label': label, spellcheck: 'false', 'aria-description': '글을 고르고 Ctrl+/ 를 누르면 꾸미기 도구로 가요' },
      // AI 가 준 Markdown 을 붙여넣으면 예쁜 블록으로 (Ctrl+Shift+V 는 글자 그대로)
      clipboardTextParser(text, $context, plain, view) {
        if (plain || inTable($context) || (HEAD.test(text) && !editor.isEmpty)) return null
        const { doc } = openMarkdown(text.replace(/\r\n?/g, '\n'), view.state.schema)
        // 앞뒤가 문단이면 쓰던 줄에 이어 붙이고, 목록 · 제목이면 모양을 지켜요
        const open = (node) => (node.type.name === 'paragraph' ? 1 : 0)
        return new Slice(doc.content, open(doc.firstChild), open(doc.lastChild))
      },
      transformPasted(slice) {
        const kept = dropPassing(slice)
        if (kept !== slice) onNote('Orbit 안의 그림 · 파일 주소는 곧 끊겨서 뺐어요. 그림은 파일로 넣어 주세요.')
        return kept
      },
      // 복사한 글을 다른 곳에 붙이면 Markdown 으로
      clipboardTextSerializer(slice, view) {
        const only = slice.content.childCount === 1 && slice.content.firstChild
        if (only && only.isTextblock) return only.textBetween(0, only.content.size, '\n', (n) => n.attrs.src ?? '\n')
        try {
          return writeMarkdown(view.state.schema.topNodeType.create(null, slice.content)).trimEnd()
        } catch {
          return slice.content.textBetween(0, slice.content.size, '\n\n', '\n')
        }
      },
      handlePaste(view, e) {
        if (!onlyPicture(e.clipboardData)) return false
        editor.addImages([...e.clipboardData.files])
        return true
      },
      handleDrop(view, e) {
        if (view.dragging || !e.dataTransfer?.files.length) return false // 문서 안에서 옮기는 것은 그대로
        e.preventDefault()
        editor.addImages([...e.dataTransfer.files], view.posAtCoords({ left: e.clientX, top: e.clientY })?.pos)
        return true
      },
      handleDOMEvents: {
        click(view, e) {
          const link = e.target.closest?.('a')
          if (!link) return false
          e.preventDefault()
          const href = openableHref(link.getAttribute('href'))
          if (href && (!view.editable || e.ctrlKey || e.metaKey)) onOpenLink?.(href)
          return false
        },
      },
    },
  })

  /** 글을 열어요. 되돌리기 기록도 새로 시작해요. @returns 원문 정보와 보기만 되는 까닭 */
  editor.openText = (text) => {
    const { doc, source, reason } = openMarkdown(text, editor.schema)
    // setContent 는 문서를 새로 만들어서 원문을 못 찾아요. 이 문서 객체를 그대로 넣어야 해요
    editor.view.updateState(EditorState.create({ doc, plugins: editor.state.plugins }))
    return { source, reason }
  }
  return editor
}
