import { Node, getSchema } from '@tiptap/core'
import StarterKit from '@tiptap/starter-kit'
import { Code } from '@tiptap/extension-code'
import { CodeBlock } from '@tiptap/extension-code-block'
import Image from '@tiptap/extension-image'
import { BulletList, ListItem, OrderedList, TaskItem, TaskList } from '@tiptap/extension-list'
import { Table, TableCell, TableHeader, TableRow } from '@tiptap/extension-table'

/**
 * 문서 편집기가 아는 블록과 꾸밈. Markdown 으로 쓸 수 있는 것만 넣어요 (밑줄 · 칸 합치기는 없어요).
 * 화면의 편집기와 markdownBlocks.js 가 같은 것을 써요.
 */

/** 예쁘게 고칠 수 없는 블록 (HTML · 맨 위 정보 · 각주 정의 …). 원문 글자 그대로 보여 주고 그대로 저장해요 */
export const RawBlock = Node.create({
  name: 'rawBlock',
  group: 'block',
  content: 'text*',
  marks: '',
  code: true,
  defining: true,
  isolating: true,
  parseHTML: () => [{ tag: 'pre[data-raw]', preserveWhitespace: 'full', priority: 100 }],
  renderHTML: () => ['pre', { 'data-raw': '', class: 'doc-raw' }, 0],
})

/** 줄 안의 원문 조각 (참조 링크 · 각주 번호 · HTML 태그). 글자로만 보이고, 통째로만 지울 수 있어요 */
export const RawInline = Node.create({
  name: 'rawInline',
  group: 'inline',
  inline: true,
  atom: true,
  marks: '_',
  addAttributes: () => ({
    src: { default: '', parseHTML: (el) => el.getAttribute('data-raw-inline'), renderHTML: () => ({}) },
  }),
  parseHTML: () => [{ tag: 'span[data-raw-inline]' }],
  renderHTML: ({ node }) => ['span', { 'data-raw-inline': node.attrs.src, class: 'doc-raw-inline' }, node.attrs.src],
  renderText: ({ node }) => node.attrs.src,
})

/** 원문에서 그냥 줄을 바꾼 자리. 줄 바꿈으로 보여 주고, 저장할 때도 그 자리에서 줄을 바꿔요 */
export const SoftBreak = Node.create({
  name: 'softBreak',
  group: 'inline',
  inline: true,
  selectable: false,
  marks: '_',
  parseHTML: () => [{ tag: 'br[data-soft]', priority: 100 }],
  renderHTML: () => ['br', { 'data-soft': '' }],
  renderText: () => '\n',
})

const hidden = (value) => ({ default: value, rendered: false })
// 항목 사이나 항목 안의 블록 사이를 빈 줄로 띄웠는지
const spread = { addAttributes() { return { ...this.parent?.(), spread: hidden(false) } } }
// 표의 칸에는 글만. Markdown 표에는 목록이나 코드 블록을 못 넣어요
const cell = { content: 'paragraph+' }

export const docExtensions = [
  StarterKit.configure({
    underline: false, code: false, codeBlock: false, bulletList: false, orderedList: false, listItem: false, trailingNode: false,
    link: { openOnClick: false, autolink: false },
  }),
  // 굵은 코드(**`이름`**)를 많이 써서, 다른 꾸밈과 같이 쓸 수 있게 해요
  Code.extend({ excludes: '' }),
  // meta: ```js title="a" 에서 언어 뒤의 글
  CodeBlock.extend({ addAttributes() { return { ...this.parent?.(), meta: hidden(null) } } }),
  BulletList.extend(spread),
  OrderedList.extend(spread),
  TaskList.extend(spread),
  ListItem.extend(spread),
  TaskItem.configure({ nested: true, a11y: { checkboxLabel: (node) => `할 일: ${node.firstChild?.textContent || '빈 줄'}` } }).extend(spread),
  Table.configure({ resizable: false }),
  TableRow,
  TableHeader.extend(cell),
  TableCell.extend(cell),
  Image.configure({ inline: true }),
  RawBlock,
  RawInline,
  SoftBreak,
]

export const docSchema = getSchema(docExtensions)
