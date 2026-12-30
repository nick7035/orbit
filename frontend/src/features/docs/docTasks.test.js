import { beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { Transform } from '@tiptap/pm/transform'

globalThis.localStorage = { getItem: () => null, setItem() {}, removeItem() {} }
globalThis.window = { location: { origin: 'https://orbit.example' }, addEventListener() {} }
const { cardHref, cardIdOf, linkedCards, openDocTasks, taskTitle } = await import('./docTasks.js')
const { putCard } = await import('./docTaskNode.js')
const { openMarkdown, saveMarkdown } = await import('./markdownBlocks.js')

let cards, made, lost
globalThis.fetch = async (url, { method = 'GET', body } = {}) => {
  const ok = (data) => new Response(JSON.stringify({ success: true, data }), { status: 200 })
  if (method === 'GET') return ok({ columns: [{ tasks: cards.filter((c) => !c.completedAt) }, { tasks: cards.filter((c) => c.completedAt) }] })
  const card = { id: 100 + cards.length, number: cards.length + 1, completedAt: null, ...JSON.parse(body) }
  cards.push(card)
  made.push(card)
  if (lost) {
    lost = false
    throw new TypeError('fetch failed')
  }
  return ok(card)
}
beforeEach(() => {
  cards = []
  made = []
  lost = false
})

const items = (raw) => {
  const { doc, source } = openMarkdown(raw)
  const found = []
  doc.descendants((node, pos) => { if (node.type.name === 'taskItem') found.push({ node, pos }) })
  return { doc, source, found }
}
const send = (name, linked = new Set(), file = 7) => openDocTasks(5, file, () => '회의 메모')(name, linked)

test('카드 제목은 그 줄의 글자만이에요', () => {
  const title = (raw) => taskTitle(items(raw).found[0].node)
  assert.equal(title('- [ ] **로그인** `화면` [만들기](https://a.kr)\n  - [ ] 작은 일\n'), '로그인 화면 만들기')
  assert.equal(title('- [ ] 앞<br>뒤 ![그림](a.png)\n'), '앞뒤 그림')
  assert.equal(title('- [ ] 두 줄\n  이어짐\n'), '두 줄 이어짐')
  assert.equal(title(`- [ ] ${'가'.repeat(300)}\n`).length, 200)
  const emoji = title(`- [ ] ${'가'.repeat(199)}😀\n`)
  assert.equal(emoji, '가'.repeat(199)) // 이모지가 반으로 잘리지 않아요
})

test('이 공간의 카드 링크만 "보냄" 으로 봐요', () => {
  assert.equal(cardIdOf('/teams/5/board?task=34', 5), 34)
  for (const href of ['/teams/6/board?task=34', '/teams/5/board', 'https://evil.kr/teams/5/board?task=34', '/teams/5/board?task=34&x', null]) assert.equal(cardIdOf(href, 5), null, String(href))
  const { doc, found } = items('- [ ] 큰 일\n  - [ ] 작은 일 ([#3](/teams/5/board?task=33))\n')
  assert.equal(cardHref(found[0].node, 5), null) // 안쪽 할 일의 링크는 내 것이 아니에요
  assert.equal(cardHref(found[1].node, 5), '/teams/5/board?task=33')
  assert.deepEqual([...linkedCards(doc, 5)], [33])
})

test('줄 끝에 링크를 붙이고, 다른 글은 그대로예요', () => {
  const raw = '# 할 일\n\n* [ ] 로그인 **만들기**\n  * [x] 작은 일\n* [ ] 다음\n\n끝 글\n'
  const { doc, source, found } = items(raw)
  const tr = putCard(new Transform(doc), found[0].pos + 1, { href: '/teams/5/board?task=34', label: '#12' })
  const saved = saveMarkdown(tr.doc, source)
  assert.equal(saved, raw.replace('**만들기**', '**만들기** ([#12](/teams/5/board?task=34))'))
  assert.equal(cardHref(items(saved).found[0].node, 5), '/teams/5/board?task=34')
  assert.equal(putCard(new Transform(doc), 1, { href: 'x', label: 'x' }), null) // 줄이 없어졌어요
})

test('보내는 동안 줄이 바뀌면 같은 할 일일 때만 링크를 붙여요', () => {
  const card = { href: '/teams/5/board?task=34', label: '#12' }
  const put = (raw, name, pos = 2) => {
    const { doc, source, found } = items(raw)
    const tr = putCard(new Transform(doc), found[0].pos + pos, card, name)
    return tr && saveMarkdown(tr.doc, source)
  }
  const link = '([#12](/teams/5/board?task=34))'
  assert.equal(put('- [ ] 로그인 만들기 오늘까지\n', '로그인 만들기'), `- [ ] 로그인 만들기 오늘까지 ${link}\n`)
  assert.equal(put('- [ ] 결제 오류\n', '로그인 만들기'), null)
  assert.equal(put('- [ ]\n- [ ] 로그인 만들기\n', '로그인 만들기'), null)
  // 항목의 둘째 문단을 가리키게 돼도 첫 줄 끝에 붙여요
  assert.equal(put('- [ ] 첫 줄\n\n  둘째 문단\n', '첫 줄', 6), `- [ ] 첫 줄 ${link}\n\n  둘째 문단\n`)
})

test('담당자 없이, 문서 이름과 주소를 적어 만들어요', async () => {
  assert.deepEqual(await send('로그인 만들기'), { href: '/teams/5/board?task=100', label: '#1', found: false })
  assert.equal(made[0].title, '로그인 만들기')
  assert.equal(made[0].description, '문서 ‘회의 메모’ 에서 보냈어요\nhttps://orbit.example/teams/5/docs/7')
  assert.equal('assigneeId' in made[0], false)
})

test('답을 못 받았으면 다시 보낼 때 그 카드를 찾아 연결해요', async () => {
  lost = true
  await assert.rejects(send('로그인 만들기'))
  assert.deepEqual(await send('로그인 만들기'), { href: '/teams/5/board?task=100', label: '#1', found: true })
  assert.equal(made.length, 1)
})

test('다른 문서 · 다른 제목 · 끝낸 카드 · 이미 연결된 카드는 새로 만들어요', async () => {
  await send('청소')
  await send('청소', new Set(), 70) // /docs/7 과 /docs/70 은 달라요
  assert.equal(made.length, 2)
  await send('빨래')
  assert.equal(made.length, 3)
  await send('청소', new Set([100])) // 같은 제목의 다른 줄
  assert.equal(made.length, 4)
  cards.forEach((c) => { c.completedAt = '끝' })
  await send('청소')
  assert.equal(made.length, 5)
})
