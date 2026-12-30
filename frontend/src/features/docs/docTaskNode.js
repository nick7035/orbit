import { Extension } from '@tiptap/core'
import { Plugin, PluginKey } from '@tiptap/pm/state'
import { whenFree } from './docImageNode.js'
import { cardHref, linkedCards, taskTitle } from './docTasks.js'

const jobs = new PluginKey('docTaskJobs') // 보내는 중인 줄들: { id, pos }. pos 는 그 항목의 첫 글 앞이라, 위에 줄을 넣어도 글을 따라가요
const jobOf = (state, id) => jobs.getState(state)?.find((j) => j.id === id)

/** pos 가 든 체크박스 항목과 그 첫 줄의 끝자리. 없으면 null */
function lineAt(doc, pos) {
  const $pos = doc.resolve(pos)
  let depth = $pos.depth
  while (depth > 0 && $pos.node(depth).type.name !== 'taskItem') depth--
  const item = $pos.node(depth)
  return depth && item.firstChild?.isTextblock ? { item, end: $pos.start(depth) + 1 + item.firstChild.content.size } : null
}

/** 보내는 동안 이어 쓰거나 줄여 쓴 것은 같은 할 일이고, 다른 글로 바꿨으면 아니에요 */
const sameTask = (before, now) => now !== '' && (now.includes(before) || before.includes(now))

/** 줄 끝에 카드 링크를 붙여요. pos: 항목 안쪽 자리. 그 줄이 없어졌거나 다른 할 일(name 과 다름)이 됐으면 null */
export function putCard(tr, pos, { href, label }, name) {
  const at = lineAt(tr.doc, pos)
  if (!at || (name != null && !sameTask(name, taskTitle(at.item)))) return null
  const line = at.item.firstChild
  const { schema } = tr.doc.type
  const gap = /\s$/.test(line.textContent) ? '' : ' '
  return tr.insert(at.end, [
    schema.text(`${gap}(`), schema.text(label, [schema.marks.link.create({ href })]), schema.text(')'),
  ])
}

/**
 * 체크박스 줄 끝의 버튼: 카드로 보내기 → (보낸 뒤) 카드 보기.
 * TaskItem 의 원래 모양에 버튼만 더해요
 */
export const taskItemWithCard = (TaskItem, { teamId, onOpenLink }) => TaskItem.extend({
  addNodeView() {
    const draw = this.parent()
    return (props) => {
      const view = draw(props)
      const { editor, getPos } = props
      let { node } = props
      const button = document.createElement('button')
      button.type = 'button'
      button.contentEditable = 'false'
      button.className = 'doc-task-card'
      const label = () => {
        const sent = cardHref(node, teamId)
        const sending = button.getAttribute('aria-busy') === 'true'
        button.textContent = sent ? '카드 보기' : sending ? '보내는 중…' : '카드로 보내기'
        button.title = sent ? '할 일 보드에서 이 카드를 열어요' : '할 일 보드에 카드를 만들어요. 문서의 체크와 카드의 완료는 따로예요'
        button.classList.toggle('is-sent', !!sent)
        // 빈 줄이나 이미 끝낸 일은 보낼 것이 없어요
        button.hidden = !sent && (node.attrs.checked || !taskTitle(node))
      }
      button.addEventListener('mousedown', (e) => e.preventDefault())
      button.addEventListener('click', async () => {
        const sent = cardHref(node, teamId)
        if (sent) {
          onOpenLink?.(sent)
          return
        }
        if (button.getAttribute('aria-busy') === 'true') return
        button.setAttribute('aria-busy', 'true')
        label()
        await editor.sendTask(getPos())
        button.removeAttribute('aria-busy')
        label()
      })
      label()
      // 글 뒤에 두면 전체 선택(Ctrl+A)의 끝이 어긋나요. 글 앞에 두고 CSS order 로 뒤에 보여요
      view.dom.insertBefore(button, view.contentDOM)
      const { update } = view
      return {
        ...view,
        update(next, ...rest) {
          if (!update(next, ...rest)) return false
          node = next
          label()
          return true
        },
        stopEvent: (e) => button.contains(e.target),
        ignoreMutation: (m) => m.type !== 'selection' && !view.contentDOM.contains(m.target),
      }
    }
  },
})

/** editor.sendTask(항목의 자리): 카드를 만들고 줄 끝에 링크를 붙여요. 한 번에 하나씩이라 같은 제목이 둘이어도 섞이지 않아요 */
export const docTaskSender = ({ teamId, sendTask, onNote }) => Extension.create({
  name: 'docTaskSender',
  addProseMirrorPlugins: () => [new Plugin({
    key: jobs,
    state: {
      init: () => [],
      apply(tr, list) {
        const meta = tr.getMeta(jobs)
        const moved = tr.docChanged ? list.flatMap((j) => {
          const { pos, deleted } = tr.mapping.mapResult(j.pos)
          return deleted ? [] : [{ ...j, pos }]
        }) : list
        if (meta?.add) return [...moved, meta.add]
        return meta?.remove ? moved.filter((j) => j.id !== meta.remove) : moved
      },
    },
  })],
  onCreate() {
    const { editor } = this
    let queue = Promise.resolve()
    const run = async (id) => {
      const job = !editor.isDestroyed && jobOf(editor.state, id)
      const item = job && lineAt(editor.state.doc, job.pos)?.item
      const name = item ? taskTitle(item) : ''
      if (!name || cardHref(item, teamId)) return
      let card
      try {
        card = await sendTask(name, linkedCards(editor.state.doc, teamId))
      } catch (e) {
        if (!editor.isDestroyed) onNote(`카드로 보내지 못했어요. ${e.message}`)
        return
      }
      await whenFree(editor)
      if (editor.isDestroyed) return
      const now = jobOf(editor.state, id)
      const tr = now && putCard(editor.state.tr, now.pos, card, name)
      if (tr) editor.view.dispatch(tr)
      if (!tr) onNote({ text: `${card.label} 카드는 만들었는데 그사이 보낸 줄이 바뀌거나 없어져서 링크를 붙이지 않았어요.`, to: card.href, linkText: '카드 보기' })
      else if (card.found) onNote({ text: `이 문서에서 보낸 같은 이름의 카드(${card.label})가 있어서 새로 만들지 않고 연결했어요.` })
    }
    editor.sendTask = (at) => {
      const id = {}
      editor.view.dispatch(editor.state.tr.setMeta(jobs, { add: { id, pos: at + 2 } }))
      queue = queue.then(() => run(id)).finally(() => {
        if (!editor.isDestroyed) editor.view.dispatch(editor.state.tr.setMeta(jobs, { remove: id }))
      })
      return queue
    }
  },
})
