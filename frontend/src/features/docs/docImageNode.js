import { Extension } from '@tiptap/core'
import Image from '@tiptap/extension-image'
import { Plugin, PluginKey, TextSelection } from '@tiptap/pm/state'
import { Decoration, DecorationSet } from '@tiptap/pm/view'
import { imageProblem, splitPath } from './docImages.js'
import { isWebImage } from './docLinks.js'

const el = (tag, className, text) => {
  const node = document.createElement(tag)
  if (className) node.className = className
  if (text) node.textContent = text
  return node
}
const button = (text, onClick) => {
  const node = el('button', 'btn btn-sm', text)
  node.type = 'button'
  node.contentEditable = 'false'
  node.addEventListener('mousedown', (e) => e.preventDefault())
  node.addEventListener('click', onClick)
  return node
}

/** 화면 가까이 왔을 때 한 번 불러요. 그림이 많은 문서를 열 때 한꺼번에 받지 않게요 */
function whenNear(dom, run) {
  const watcher = new IntersectionObserver((seen) => {
    if (!seen.some((s) => s.isIntersecting)) return
    watcher.disconnect()
    run()
  }, { rootMargin: '600px' })
  watcher.observe(dom)
  return () => watcher.disconnect()
}

/**
 * 그림. 문서 옆의 파일은 이 공간에서 찾아 보여 주고, 바깥 주소는 "그림 보기" 를 눌러야 받아요:
 * 남이 쓴 글을 여는 것만으로 내 접속 정보가 나가지 않게요.
 * images(): docImages.js 의 창구. 없으면 이름만 보여 줘요
 */
export const docImage = (images) => Image.configure({ inline: true }).extend({
  addNodeView() {
    return ({ node, getPos, editor }) => {
      const { src, alt } = node.attrs
      const dom = el('span', 'doc-image')
      const title = alt || splitPath(src)?.name || String(src ?? '').split('/').at(-1) || '그림'
      const label = (text) => {
        const name = el('span', '', text)
        name.title = src ?? ''
        return name
      }
      const show = (url, { onError, extra = [] }) => {
        const img = el('img')
        img.referrerPolicy = 'no-referrer'
        img.alt = alt ?? ''
        img.addEventListener('error', onError)
        img.src = url
        dom.replaceChildren(img, ...extra)
      }
      let stop = () => {}
      let gone = false
      dom.append(label(title))

      if (isWebImage(src)) {
        dom.append(button('그림 보기', () => show(src, { onError: () => dom.replaceChildren(label(`${title} (그림을 받지 못했어요)`)) })))
      } else if (images() && splitPath(src)) {
        const load = async (again) => {
          let found
          try {
            found = await images().find(src, { again })
          } catch {
            if (!gone) dom.replaceChildren(label(`${title} (그림을 불러오지 못했어요)`), button('다시 불러오기', () => load(true)))
            return
          }
          if (gone) return
          if (!found) {
            dom.replaceChildren(label(`${title} (그림을 찾지 못했어요)`))
            return
          }
          const fix = found.movedTo && editor.isEditable ? [button('그림 위치 고치기', () => {
            const pos = getPos()
            if (pos != null && editor.isEditable) editor.view.dispatch(editor.state.tr.setNodeAttribute(pos, 'src', found.movedTo))
          })] : []
          show(found.url, {
            extra: fix,
            // 서명 주소가 끝났을 수 있어요. 한 번만 새로 받아 봐요
            onError: () => (again ? dom.replaceChildren(label(`${title} (그림을 불러오지 못했어요)`), button('다시 불러오기', () => load(true))) : load(true)),
          })
        }
        stop = whenNear(dom, () => load(false))
      }
      return {
        dom,
        ignoreMutation: () => true,
        stopEvent: (e) => e.target.closest?.('button') != null,
        selectNode: () => dom.classList.add('ProseMirror-selectednode'),
        deselectNode: () => dom.classList.remove('ProseMirror-selectednode'),
        destroy: () => { gone = true; stop() },
      }
    }
  },
})

/**
 * 기다렸다가 글을 고쳐도 되는 때까지. 충돌을 푸는 동안에는 고친 것이 저장되지 않고,
 * 한글을 조합하는 중에 다른 곳을 고치면 쓰던 글자가 깨져요
 */
export async function whenFree(editor, alive = () => !editor.isDestroyed) {
  while (alive() && (!editor.isEditable || editor.view.composing)) await new Promise((r) => { setTimeout(r, 200) })
}

const uploads = new PluginKey('docUploads')
const spotOf = (state, id) => uploads.getState(state)?.find(undefined, undefined, (spec) => spec.id === id)[0]?.from

const canHold = ($pos, type) => $pos.parent.inlineContent && $pos.parent.type.contentMatch.matchType(type) != null
const inCell = ($pos) => {
  for (let d = $pos.depth; d > 0; d--) if (/^table(Cell|Header)$/.test($pos.node(d).type.name)) return true
  return false
}
/** 그림을 둘 자리. 빈 줄이나 표의 칸이면 그 안, 글이 있는 줄이면 그 줄 아래 */
function placeFor(doc, pos, type) {
  const $pos = doc.resolve(pos)
  if (!$pos.parent.inlineContent || (canHold($pos, type) && ($pos.parent.content.size === 0 || inCell($pos)))) return pos
  return $pos.after()
}

/** 글의 맨 끝. 빈 줄로 끝나면 그 줄 */
export const endOf = (doc) => doc.content.size - (doc.lastChild.type.name === 'paragraph' && !doc.lastChild.content.size ? 1 : 0)

/** 그림을 넣고, 다음 그림이 들어갈 자리를 돌려줘요 */
export function putImage(tr, pos, image) {
  const place = placeFor(tr.doc, pos, image.type)
  const $place = tr.doc.resolve(place)
  if ($place.parent.inlineContent) {
    tr.insert(place, image)
    return place + image.nodeSize
  }
  tr.insert(place, tr.doc.type.schema.nodes.paragraph.create(null, image))
  return place + image.nodeSize + 2
}

/**
 * 그림 올리기. 올리는 동안은 그 자리에 표시만 떠 있고 글에는 아무것도 안 적어요 (실패한 그림이 글에 남지 않게).
 * editor.addImages(파일들, 자리). 자리가 없으면 커서 자리, 아직 글을 누른 적이 없으면 맨 끝이에요
 */
export const docUploads = ({ images, onNote }) => {
  const running = new Map() // 올리는 중인 것들: id → { stop, waiting(다시 올릴지 묻는 중) }
  /** 표시가 든 글을 지웠거나 다른 글을 열었으면 그만 올려요 */
  const tidy = (view) => {
    for (const [id, job] of running) {
      if (spotOf(view.state, id) != null) continue
      running.delete(id)
      job.stop.abort()
      if (!job.waiting) onNote('그림을 넣을 자리가 없어져서 올리기를 멈췄어요.')
    }
  }
  return Extension.create({
    name: 'docUploads',
    addProseMirrorPlugins: () => [new Plugin({
      key: uploads,
      view(view) {
        tidy(view) // 다른 글을 열면 이 view 가 새로 만들어져요
        return { update: tidy }
      },
      state: {
        init: () => DecorationSet.empty,
        apply(tr, set) {
          const next = set.map(tr.mapping, tr.doc)
          const meta = tr.getMeta(uploads)
          if (!meta) return next
          const rest = next.remove(next.find(undefined, undefined, (spec) => spec.id === meta.id))
          return meta.pos == null ? rest : rest.add(tr.doc, [Decoration.widget(meta.pos, meta.dom, { id: meta.id, side: 1, stopEvent: () => true, ignoreSelection: true })])
        },
      },
      props: { decorations: (state) => uploads.getState(state) },
    })],

    onCreate() {
      const { editor } = this

      editor.addImages = async (files, at = editor.touched ? editor.state.selection.to : endOf(editor.state.doc)) => {
        if (!images()) return
        const good = files.filter((f) => !imageProblem(f))
        const bad = files.map(imageProblem).filter(Boolean)
        if (bad.length) onNote(bad.join(' '))
        if (!good.length || !editor.isEditable) return

        const id = {}
        const stop = new AbortController()
        const dom = el('span', 'doc-upload')
        dom.contentEditable = 'false'
        dom.append(el('span', '', '그림 올리는 중…'))
        const job = { stop, waiting: false }
        const { doc, tr } = editor.state
        const type = editor.schema.nodes.image
        editor.view.dispatch(tr.setMeta(uploads, { id, dom, pos: placeFor(doc, Math.min(at, doc.content.size), type) }).setMeta('addToHistory', false))
        running.set(id, job)
        const alive = () => !editor.isDestroyed && !stop.signal.aborted && spotOf(editor.state, id) != null

        // 자리를 먼저 잡고 물어봐요. 기다리는 동안 위에 글을 써도 그 자리를 따라가요
        const why = await images().whyNot().catch(() => '문서가 있는 폴더를 확인하지 못해서 그림을 넣지 않았어요. 다시 넣어 주세요.')
        if (why) {
          if (!stop.signal.aborted) onNote(why)
          good.length = 0
        }

        for (const [i, file] of good.entries()) {
          const count = good.length > 1 ? ` (${i + 1}/${good.length})` : ''
          for (let done = false; !done && alive();) {
            const text = el('span', '', `그림 올리는 중…${count}`)
            dom.replaceChildren(text, button('취소', () => stop.abort()))
            try {
              const attrs = await images().add(file, {
                signal: stop.signal, onProgress: (p) => { text.textContent = `그림 올리는 중 ${Math.round(p * 100)}%${count}` },
              })
              await whenFree(editor, alive)
              if (!alive()) break
              const change = editor.state.tr
              const next = putImage(change, spotOf(editor.state, id), type.create(attrs))
              editor.view.dispatch(change.setMeta(uploads, { id, dom, pos: next }))
              done = true
            } catch (e) {
              if (!alive()) break
              // 다시 올리거나, 이 그림만 빼고 이어서 가요
              job.waiting = true
              const again = await new Promise((choose) => {
                stop.signal.addEventListener('abort', () => choose(false))
                dom.replaceChildren(el('span', 'bad', `그림을 올리지 못했어요. ${e.message}`), button('다시 올리기', () => choose(true)), button('빼기', () => choose(false)))
              })
              job.waiting = false
              done = !again
            }
          }
        }
        running.delete(id)
        if (editor.isDestroyed) return
        const spot = spotOf(editor.state, id)
        if (spot == null) return
        const end = editor.state.tr.setMeta(uploads, { id })
        // 그림이 글의 맨 끝이면 이어서 쓸 빈 줄을 둬요
        if (editor.isEditable && !why && spot >= end.doc.content.size - 1 && end.doc.lastChild.content.size) {
          const near = Math.abs(end.selection.to - spot) <= 2
          end.insert(end.doc.content.size, editor.schema.nodes.paragraph.create())
          if (near) end.setSelection(TextSelection.atEnd(end.doc))
        } else end.setMeta('addToHistory', false)
        editor.view.dispatch(end)
      }
      editor.uploading = () => running.size > 0
    },
    onDestroy() {
      running.forEach((job) => job.stop.abort())
    },
  })
}

/** 복사한 것이 그림뿐인지. 워드 · 엑셀은 글과 같이 그림 파일도 줘서, 그때는 글을 붙여넣어요 */
export function onlyPicture(data) {
  if (!data?.files.length || data.getData('text/plain').trim()) return false
  const html = data.getData('text/html')
  if (!html) return true
  const { body } = new DOMParser().parseFromString(html, 'text/html') // 이 문서의 그림은 받지 않아요
  return !body.textContent.trim() && body.querySelectorAll('img').length === 1
}
