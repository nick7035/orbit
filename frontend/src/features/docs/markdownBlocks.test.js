import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import { EditorState, TextSelection } from '@tiptap/pm/state'
import { liftListItem, sinkListItem, splitListItem } from '@tiptap/pm/schema-list'
import { Transform } from '@tiptap/pm/transform'
import { docSchema } from './docSchema.js'
import { openMarkdown, saveMarkdown } from './markdownBlocks.js'

const ROOT = new URL('../../../../', import.meta.url)
const SKIP = new Set(['node_modules', 'dist', 'target', 'build', 'release'])
const markdownFiles = (dir) => readdirSync(dir, { withFileTypes: true }).flatMap((f) => {
  if (f.isDirectory()) return f.name.startsWith('.') || SKIP.has(f.name) ? [] : markdownFiles(new URL(`${encodeURIComponent(f.name)}/`, dir))
  return f.name.endsWith('.md') ? [new URL(encodeURIComponent(f.name), dir)] : []
})
const FILES = markdownFiles(ROOT)

/** 열고 → 고치고 → 저장 */
function edit(text, change) {
  const { doc, source } = openMarkdown(text)
  const tr = new Transform(doc)
  change(tr)
  return saveMarkdown(tr.doc, source)
}
/** 글자 find 의 자리 [시작, 끝] */
function at(tr, find) {
  let found
  tr.doc.descendants((node, pos) => {
    if (!found && node.isText && node.text.includes(find)) {
      const from = pos + node.text.indexOf(find)
      found = [from, from + find.length]
    }
  })
  assert.ok(found, `"${find}" 이 없어요`)
  return found
}
const swap = (find, to) => (tr) => tr.replaceWith(...at(tr, find), docSchema.text(to))
const block = (tr, i) => {
  let from = 0
  for (let k = 0; k < i; k++) from += tr.doc.child(k).nodeSize
  return [from, from + tr.doc.child(i).nodeSize]
}
const p = (text) => docSchema.nodes.paragraph.create(null, text ? docSchema.text(text) : null)
const types = (text) => openMarkdown(text).doc.children.map((n) => n.type.name)
/** 편집기 명령을 글자 find 자리에서 */
const command = (find, run) => (tr) => {
  let state = EditorState.create({ doc: tr.doc })
  state = state.apply(state.tr.setSelection(TextSelection.create(state.doc, at(tr, find)[1])))
  assert.ok(run(state, (made) => made.steps.forEach((step) => tr.step(step))))
}

test('저장소의 모든 .md 는 열고 저장해도 한 글자도 안 바뀌어요', () => {
  assert.ok(FILES.length > 0) // 공개용 사본은 내부 문서를 빼서 .md 가 적어요
  for (const file of FILES) {
    const text = readFileSync(file, 'utf8')
    const { doc, source, reason } = openMarkdown(text)
    assert.equal(reason, null, file.pathname)
    assert.ok(saveMarkdown(doc, source) === text, decodeURIComponent(file.pathname))
  }
})

test('저장소의 모든 .md 에서 문단 하나를 고치면 그 문단의 줄만 바뀌어요', () => {
  let edited = 0
  for (const file of FILES) {
    const text = readFileSync(file, 'utf8')
    const { doc, source } = openMarkdown(text)
    const picks = doc.children.map((n, i) => [n, i]).filter(([n]) => n.type.name === 'paragraph')
    if (!picks.length) continue
    const i = picks[picks.length >> 1][1]
    const tr = new Transform(doc)
    tr.insert(block(tr, i)[1] - 1, docSchema.text('끝에 더한 글'))
    const saved = saveMarkdown(tr.doc, source)
    const src = source.blocks[i].src.replaceAll('\n', source.eol)
    const start = text.indexOf(src)
    assert.ok(start >= 0)
    assert.ok(saved.startsWith(text.slice(0, start)), decodeURIComponent(file.pathname))
    assert.ok(saved.endsWith(text.slice(text.lastIndexOf(src) + src.length)), decodeURIComponent(file.pathname))
    assert.ok(saved.includes('끝에 더한 글'))
    edited++
  }
  assert.ok(edited > 0)
})

test('특별한 문법도 그대로 둬요', () => {
  for (const text of [
    '', '\n', '\n\n글', '끝 줄바꿈 없음', '\uFEFF# BOM\n', '줄\r\n바꿈\r\n\r\n- 가\r\n- 나\r\n',
    '---\ntitle: 가\n---\n\n# 제목\n', '<!-- 주석 -->\n\n<div>\n\n글\n\n</div>\n', '글[^1]\n\n[^1]: 각주\n    둘째 줄\n',
    '[글][이름] 과 [이름] 과 ![그림][이름]\n\n[이름]: https://example.com "제목"\n', '- 가\n\n  ```js\n  코드\n  ```\n- 나\n',
    '    들여 쓴 코드\n', '제목\n===\n\n* 가\n* 나\n\n+ 다\n', '1. 가\n1. 나\n1. 다\n', '3) 가\n4) 나\n', '***\n\n___\n',
    '| 가 | 나 |\n| :-- | --: |\n| 1   | `a\\|b` |\n', '글  \n둘\\\n셋\n', '- [ ] \n- [x]\n', '&amp; &copy; \\* <https://e.com>\n',
  ]) {
    const { doc, source } = openMarkdown(text)
    assert.equal(saveMarkdown(doc, source), text)
  }
})

test('고칠 수 없는 문법은 원문 블록으로 열고, 원문을 고친 대로 저장해요', () => {
  assert.deepEqual(types('---\na: 1\n---\n\n<div>\n글\n</div>\n\n[^1]: 각주\n\n- [ ] 가\n- 나\n\n# 제목\n'),
    ['rawBlock', 'rawBlock', 'rawBlock', 'rawBlock', 'heading'])
  assert.equal(edit('---\na: 1\n---\n\n글\n', swap('a: 1', 'a: 2')), '---\na: 2\n---\n\n글\n')
  assert.equal(edit('<b>\n가\n</b>\n\n글\n', swap('가', '나')), '<b>\n나\n</b>\n\n글\n')
})

test('줄바꿈이 섞인 글은 보기만 해요', () => {
  assert.equal(openMarkdown('가\r\n나\n').reason, 'MIXED_NEWLINES')
  assert.equal(openMarkdown('가\r나').reason, 'MIXED_NEWLINES')
  assert.equal(openMarkdown('가\r\n나\r\n').reason, null)
})

test('참조 링크가 있는 문단을 고쳐도 링크가 남아요', () => {
  const text = '여기 [글][이름] 과 [이름] 이요[^1]\n\n[이름]: https://example.com\n\n[^1]: 각주\n'
  assert.equal(edit(text, swap('여기', '저기')), text.replace('여기', '저기'))
})

test('\\r\\n 과 BOM 은 고친 뒤에도 그대로예요', () => {
  assert.equal(edit('\uFEFF가\r\n\r\n- 나\r\n- 다\r\n', swap('나', '라')), '\uFEFF가\r\n\r\n- 라\r\n- 다\r\n')
})

test('목록에서 하나만 체크하면 다른 항목은 그대로예요', () => {
  const text = '*   [ ] __가__\n*   [ ] 나\n     이어진 줄\n*   [X] 다\n'
  const saved = edit(text, (tr) => tr.setNodeAttribute(at(tr, '이어진')[0] - 4, 'checked', true))
  assert.equal(saved, '*   [ ] __가__\n* [x] 나\n  이어진 줄\n*   [X] 다\n')
})

test('번호 목록에 항목을 넣고 빼면 번호를 다시 매겨요', () => {
  const text = '1. 가\n2. 나\n3. 다\n'
  assert.equal(edit(text, (tr) => tr.insert(at(tr, '나')[0] - 2, docSchema.nodes.listItem.create(null, p('새것')))), '1. 가\n2. 새것\n3. 나\n4. 다\n')
  assert.equal(edit(text, (tr) => tr.delete(at(tr, '가')[0] - 2, at(tr, '가')[1] + 2)), '1. 나\n2. 다\n')
  assert.equal(edit('1. 가\n1. 나\n', (tr) => tr.insert(1, docSchema.nodes.listItem.create(null, p('새것')))), '1. 새것\n1. 가\n1. 나\n')
})

test('목록에서 엔터 · 들여쓰기 · 내어쓰기', () => {
  const { listItem } = docSchema.nodes
  assert.equal(edit('- 가\n- 나\n', command('가', splitListItem(listItem))), '- 가\n-\n- 나\n')
  assert.equal(edit('- 가\n- 나\n- 다\n', command('나', sinkListItem(listItem))), '- 가\n  - 나\n- 다\n')
  assert.equal(edit('- 가\n  - 나\n- 다\n', command('나', liftListItem(listItem))), '- 가\n- 나\n- 다\n')
})

test('들여 쓴 목록을 고쳐도 앞 항목 안으로 들어가지 않아요', () => {
  const saved = edit('```\n코드\n```\n\n  - 가\n  - 나\n\n      다\n', (tr) => {
    tr.delete(...block(tr, 0))
    swap('나', '라')(tr)
  })
  const list = openMarkdown(saved).doc.firstChild
  assert.equal(list.childCount, 2)
  assert.equal(list.child(1).childCount, 2)
})

test('표 한 칸을 고치면 다른 줄은 그대로예요', () => {
  const text = '| 이름   | 값 |\n| :----- | --: |\n| 가     | 1 |\n| 나     | 2 |\n'
  assert.equal(edit(text, swap('2', '3|4')), '| 이름   | 값 |\n| :----- | --: |\n| 가     | 1 |\n| 나 | 3\\|4 |\n')
})

test('칸 안에서 줄을 바꾸면 <br> 로 써요', () => {
  const text = '| 가 |\n|---|\n| 1<br>2 |\n'
  assert.equal(openMarkdown(text).doc.firstChild.child(1).child(0).child(0).child(1).type.name, 'hardBreak')
  assert.equal(edit(text, swap('1', '3')), '| 가 |\n|---|\n| 3<br>2 |\n')
})

test('블록을 지우고 · 옮기고 · 끼우고 · 나누고 · 합쳐요', () => {
  const text = '# 가\n나\n\n\n다\n\n> 라\n'
  assert.equal(edit(text, (tr) => tr.delete(...block(tr, 1))), '# 가\n\n다\n\n> 라\n')
  assert.equal(edit(text, (tr) => {
    const node = tr.doc.child(3)
    tr.delete(...block(tr, 3)).insert(0, node)
  }), '> 라\n\n# 가\n나\n\n\n다\n')
  assert.equal(edit(text, (tr) => tr.insert(block(tr, 2)[0], p('새 글'))), '# 가\n나\n\n새 글\n\n다\n\n> 라\n')
  assert.equal(edit('가나\n\n다\n', (tr) => tr.split(2)), '가\n\n나\n\n다\n')
  assert.equal(edit('가\n\n나\n\n다\n', (tr) => tr.join(3)), '가나\n\n다\n')
  assert.equal(edit('가\n', (tr) => tr.insert(0, p())), '가\n')
  assert.equal(edit('가\n', (tr) => tr.delete(1, 2)), '')
})

test('제목을 문단으로 바꿔도 아랫줄 글과 합쳐지지 않아요', () => {
  assert.equal(edit('# 가\n나\n', (tr) => tr.setNodeMarkup(0, docSchema.nodes.paragraph)), '가\n\n나\n')
})

test('되돌리면 처음 글이에요', () => {
  const text = '제목\n===\n\n* 가\n* 나\n\n|a|b|\n|-|-|\n|1|2|\n'
  assert.equal(edit(text, (tr) => {
    swap('가', '다')(tr)
    swap('2', '3')(tr)
    tr.delete(...block(tr, 0))
    for (let i = tr.steps.length - 1; i >= 0; i--) tr.step(tr.steps[i].invert(tr.docs[i]))
  }), text)
})

test('나란한 두 목록은 합쳐지지 않게 기호를 바꿔요', () => {
  const saved = edit('- 가\n\n글\n\n- 나\n', (tr) => tr.delete(...block(tr, 1)))
  assert.deepEqual(types(saved), ['bulletList', 'bulletList'])
})

test('맨 앞의 가로줄은 머리말로 읽히지 않아요', () => {
  assert.deepEqual(types('---\n\n- 가\n- 나\n'), ['horizontalRule', 'bulletList'])
  const saved = edit('가\n\n---\n\n나\n', (tr) => tr.insert(0, docSchema.nodes.horizontalRule.create()))
  assert.deepEqual(types(saved), ['horizontalRule', 'paragraph', 'horizontalRule', 'paragraph'])
  assert.equal(edit('---\na: 1\n---\n\n나\n', (tr) => tr.insert(0, p('위에 쓴 글'))), '---\na: 1\n---\n\n위에 쓴 글\n\n나\n')
})

test('원문이 가로줄로 시작해도 뒤에 가로줄을 넣으면 머리말이 되지 않아요', () => {
  const rule = docSchema.nodes.horizontalRule.create()
  const saved = edit('---\n\n가\n\n나\n', (tr) => tr.insert(tr.doc.content.size, rule))
  assert.deepEqual(types(saved), ['horizontalRule', 'paragraph', 'paragraph', 'horizontalRule'])
  assert.ok(saved.startsWith('***\n\n가\n\n나\n'))
  // 머리말이 되지 않으면 원문 그대로 둬요
  assert.equal(edit('---\n\n가\n', swap('가', '나')), '---\n\n나\n')
})

test('기호는 꼭 필요할 때만 \\ 를 붙여요', () => {
  const write = (text) => edit('글\n', swap('글', text))
  for (const text of ['a & b [글] snake_case 2*3', '2~3일, 14~59일', 'https://e.com/a_b?c=1&d=2', '값 < 3 > 1', '100% (약 1.5배)!']) {
    assert.equal(write(text), `${text}\n`)
  }
  for (const text of ['*가*', '# 가', '- 가', '1. 가', '`가`', '<b>가</b>', '&amp;', '[가](나)', '~~가~~', '> 가', '---', '| 가 |']) {
    const { doc } = openMarkdown(write(text))
    assert.equal(doc.childCount, 1)
    assert.equal(doc.firstChild.type.name, 'paragraph')
    assert.equal(doc.textContent, text)
    assert.ok(doc.firstChild.children.every((n) => !n.marks.length && n.isText))
  }
})

test('굵게 뒤에 조사가 붙어도 별표가 글자로 보이지 않아요', () => {
  const { bold } = docSchema.marks
  const write = (text, find) => edit('글\n', (tr) => {
    swap('글', text)(tr)
    tr.addMark(...at(tr, find), bold.create())
  })
  assert.equal(write('이건 굵게를', '굵게'), '이건 **굵게**를\n')
  assert.equal(write('이건 굵게(강조)를', '굵게(강조)'), '이건 **굵게(강조**)를\n')
  assert.equal(write('이건 "굵게"를', '"굵게"'), '이건 **"굵게**"를\n')
  assert.equal(write('가 굵게 나', ' 굵게 '), '가 **굵게** 나\n')
})

test('무작위로 고쳐도 글자와 구조를 잃지 않고, 다시 저장해도 같아요', () => {
  let seed = 20261225
  const rnd = (n) => {
    seed = (seed * 1103515245 + 12345) & 0x7fffffff
    return Math.floor((seed / 0x7fffffff) * n) % n
  }
  const words = ['가나', '*', '[글]', '`', '1. ', '- ', '# ', '(강조)', '_a_', ' ', '<b>', '&amp;', '|', '\\', '~~', 'https://e.com/a_b']
  const letters = (doc) => doc.children.map((n) => n.textContent).sort().join('').replace(/\s/g, '')
  const sample = FILES.filter((_, i) => i % 6 === 0)
  for (const file of sample) {
    const text = readFileSync(file, 'utf8')
    const { doc, source } = openMarkdown(text)
    const tr = new Transform(doc)
    for (let k = 0; k < 4; k++) {
      const spots = []
      tr.doc.descendants((n, pos) => {
        if (n.isTextblock && n.type.name !== 'rawBlock') spots.push([pos + 1, pos + 1 + n.content.size])
      })
      if (!spots.length) break
      const [from, to] = spots[rnd(spots.length)]
      const here = from + rnd(to - from + 1)
      if (k % 2) tr.addMark(here, to, docSchema.marks[['bold', 'italic', 'strike'][rnd(3)]].create())
      else tr.insert(here, docSchema.text(words[rnd(words.length)]))
    }
    const saved = saveMarkdown(tr.doc, source)
    const back = openMarkdown(saved)
    const name = decodeURIComponent(file.pathname)
    assert.equal(back.doc.childCount, tr.doc.childCount, name)
    assert.equal(letters(back.doc), letters(tr.doc), name)
    assert.equal(saveMarkdown(back.doc, back.source), saved, name)
  }
})

test('글이 곧 주소인 링크는 뒤에 조사가 붙어도 주소가 그대로예요', () => {
  const change = swap('확인', '보세요')
  assert.equal(edit('<https://orbit.kr/docs>에서 확인\n', change), '<https://orbit.kr/docs>에서 보세요\n')
  assert.equal(edit('[https://orbit.kr/docs](https://orbit.kr/docs)에서 확인\n', change), '<https://orbit.kr/docs>에서 보세요\n')
  assert.equal(edit('[`https://orbit.kr`](https://orbit.kr) 확인\n', change), '[`https://orbit.kr`](https://orbit.kr) 보세요\n')
  assert.equal(edit('**<https://orbit.kr/a_b>**에서 확인\n', change), '**<https://orbit.kr/a_b>**에서 보세요\n')
  // 주소만 적어도 되는 곳은 그대로 깔끔하게
  for (const text of ['https://orbit.kr/a_b 확인\n', '(https://orbit.kr) 확인\n', 'https://orbit.kr, 확인\n', 'http://localhost:8081/a 확인\n']) {
    assert.equal(edit(text, change), text.replace('확인', '보세요'))
  }
})

test('글자가 없는 링크도 사라지지 않아요', () => {
  assert.equal(edit('[](https://orbit.kr/a)\n\n본문\n', swap('본문', '고침')), '[](https://orbit.kr/a)\n\n고침\n')
  assert.equal(edit('앞 [ ](https://orbit.kr/a) 뒤\n', swap('앞', '고침')), '고침 [ ](https://orbit.kr/a) 뒤\n')
  assert.equal(edit('- [](#a)\n- 둘\n\n&#32;\n\n끝\n', swap('둘', '셋')), '- [](#a)\n- 셋\n\n&#32;\n\n끝\n')
})

test('글자로 쓴 \\[ \\] 는 체크박스가 아니에요', () => {
  assert.deepEqual(types('- \\[ \\]\n'), ['bulletList'])
  assert.deepEqual(types('- [ ]\n'), ['taskList'])
  assert.equal(edit('- \\[ \\]\n- 둘\n', swap('[ ]', '[ ] 예시')), '- \\[ ] 예시\n- 둘\n')
})

test('바뀐 곳만 확인해도 뒤의 글이 먹히는 것을 알아요. 못 쓰는 글도 글자는 다 돌려줘요', () => {
  const text = '<div>\n상자\n</div>\n\n가운데\n\n끝 **글**\n'
  const { doc, source } = openMarkdown(text)
  const tr = new Transform(doc)
  tr.insert(at(tr, '<div>')[0], docSchema.text('```\n'))
  assert.throws(() => saveMarkdown(tr.doc, source), (e) => e.code === 'DOC_UNSAFE' && ['```', '상자', '가운데', '끝 **글**'].every((w) => e.text.includes(w)))
  // 앞의 <pre> 를 닫지 않아 참조 정의까지 잘라 읽을 수 없어도 저장돼요
  const open = '[이름]: https://a.kr\n\n하나\n\n둘\n\n<pre>\n열린\n'
  assert.equal(edit(open, swap('둘', '셋')), open.replace('둘', '셋'))
})

test('큰 문서도 글자 하나 고칠 때마다 통째로 다시 읽지 않아요', () => {
  const text = Array.from({ length: 1500 }, (_, i) => `## 제목 ${i}\n\n**굵은 글**과 [링크](https://a.kr/${i})\n\n- [ ] 할 일\n`).join('\n')
  const { doc, source } = openMarkdown(text)
  const tr = new Transform(doc)
  swap('제목 700', '고친 제목')(tr)
  const start = performance.now()
  for (let i = 0; i < 5; i++) assert.equal(saveMarkdown(tr.doc, source), text.replace('제목 700', '고친 제목'))
  const each = (performance.now() - start) / 5
  assert.ok(each < 150, `${Math.round(each)}ms`) // 통째로 읽으면 400ms 가 넘어요
})
