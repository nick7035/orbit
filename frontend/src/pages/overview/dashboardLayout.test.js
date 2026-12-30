import test from 'node:test'
import assert from 'node:assert/strict'
import { PRESETS, catalog, fromV1, makeWidget, mergeSticky, normalize, presetLayout, sortContribution, sortFiles, sortTasks, sortUpcoming, sortWorkload, sortsFor } from './dashboardLayout.js'

const names = (list) => list.map((x) => x.name ?? x.title)
const row = (name, done, open, overdue = 0) => ({ name, done, open, overdue })

test('완료 많은 순: 완료 수가 같으면 남은 카드 적은 순, 그것도 같으면 이름순', () => {
  const rows = [row('하나', 3, 2), row('나리', 3, 1), row('가람', 3, 2), row('다온', 5, 9)]
  assert.deepEqual(names(sortWorkload(rows, 'done')), ['다온', '나리', '가람', '하나'])
  // 뒤집어도 같은 완료 수끼리의 순서는 그대로
  assert.deepEqual(names(sortWorkload(rows, 'done', true)), ['나리', '가람', '하나', '다온'])
})

test('남은 카드 많은 순: 같으면 기한 지난 카드 많은 순, 그다음 이름순', () => {
  const rows = [row('다온', 0, 2), row('가람', 0, 2), row('하나', 0, 2, 1), row('나리', 0, 4)]
  assert.deepEqual(names(sortWorkload(rows, 'open')), ['나리', '하나', '가람', '다온'])
  assert.deepEqual(names(sortWorkload(rows, 'name', true)), ['하나', '다온', '나리', '가람'])
})

test('마감 없는 카드와 담당자 없는 카드는 뒤집어도 맨 뒤', () => {
  const t = (number, daysLeft, assigneeName) => ({ number, title: String(number), daysLeft, assigneeName })
  const list = [t(1, null, null), t(2, 5, '나리'), t(3, 1, '가람'), t(4, 5, null), t(5, null, '가람')]
  const nums = (l) => l.map((x) => x.number)
  assert.deepEqual(nums(sortTasks(list, 'due')), [3, 2, 4, 1, 5])
  assert.deepEqual(nums(sortTasks(list, 'due', true)), [2, 4, 3, 1, 5])
  assert.deepEqual(nums(sortTasks(list, 'assignee')), [3, 5, 2, 4, 1])
  assert.deepEqual(nums(sortTasks(list, 'assignee', true)), [2, 3, 5, 4, 1])
})

test('기여도·일정·파일도 뒤집을 수 있다', () => {
  const m = [{ name: '나리', score: 3, tasksDone: 1 }, { name: '가람', score: 3, tasksDone: 1 }, { name: '다온', score: 9, tasksDone: 0 }]
  assert.deepEqual(names(sortContribution(m, 'score')), ['다온', '가람', '나리'])
  assert.deepEqual(names(sortContribution(m, 'score', true)), ['가람', '나리', '다온'])
  const u = [{ title: 'b', startsAt: '2026-12-02', kind: 'EVENT' }, { title: 'a', startsAt: '2026-12-01', kind: 'MEETING' }]
  assert.deepEqual(names(sortUpcoming(u, 'soon', true)), ['b', 'a'])
  const f = [{ name: 'a', updatedAt: '2026-12-01' }, { name: 'b', updatedAt: '2026-12-02' }]
  assert.deepEqual(names(sortFiles(f, 'recent')), ['b', 'a'])
  assert.deepEqual(names(sortFiles(f, 'recent', true)), ['a', 'b'])
})

test('뒤집은 정렬은 저장했다 불러와도 남고, 안 뒤집으면 칸이 없다', () => {
  const w = makeWidget('workload', { sort: 'done' })
  assert.equal('rev' in normalize({ widgets: [w] }).widgets[0], false)
  assert.equal(normalize({ widgets: [{ ...w, rev: true }] }).widgets[0].rev, true)
  // 없어진 정렬이면 기본 정렬로 돌아가고 뒤집기도 풀려요
  assert.equal('rev' in normalize({ widgets: [{ ...w, sort: 'gone', rev: true }] }).widgets[0], false)
})

test('카드 목록은 마감·만든 차례·완료한 때만 뒤집고, 다른 위젯은 정렬마다 뒤집을 수 있다', () => {
  const flips = (filter) => sortsFor(makeWidget('tasks', { cfg: { filter } })).filter((s) => s.rev).map((s) => s.key)
  assert.deepEqual(flips('all'), ['due', 'recent'])
  assert.deepEqual(flips('done'), ['done', 'due', 'recent'])
  for (const type of ['workload', 'contribution', 'upcoming', 'recentFiles']) {
    for (const s of sortsFor(makeWidget(type))) assert.ok(s.rev, `${type}/${s.key}`)
  }
})

test('최근 만든 순을 뒤집으면 카드 번호가 작은 것(오래된 것)부터', () => {
  const list = [{ number: 2 }, { number: 3 }, { number: 1 }]
  assert.deepEqual(sortTasks(list, 'recent').map((t) => t.number), [3, 2, 1])
  assert.deepEqual(sortTasks(list, 'recent', true).map((t) => t.number), [1, 2, 3])
})

test('예전에 저장한 카드 번호순은 같은 차례로 이어지고, 뒤집지 않는 정렬의 뒤집기는 풀린다', () => {
  const load = (more) => {
    const { sort, rev } = normalize({ widgets: [{ ...makeWidget('tasks', { cfg: { filter: 'all' } }), ...more }] }).widgets[0]
    return { sort, rev }
  }
  assert.deepEqual(load({ sort: 'number' }), { sort: 'recent', rev: true })
  assert.deepEqual(load({ sort: 'number', rev: true }), { sort: 'recent', rev: undefined })
  assert.deepEqual(load({ sort: 'assignee', rev: true }), { sort: 'assignee', rev: undefined })
  assert.deepEqual(load({ sort: 'due', rev: true }), { sort: 'due', rev: true })
})

test('위 막대에 있는 시계·날씨는 위젯이 아니다: 예전에 저장한 배치에서 빠지고, 추가 목록과 빠른 구성에도 없다', () => {
  const pinned = ['clock', 'weather']
  const saved = { widgets: [{ id: 'a', type: 'clock', w: 4, cfg: { style: 'analog' } }, { id: 'b', type: 'notice', w: 4 }, { id: 'c', type: 'weather', w: 4 }] }
  assert.deepEqual(normalize(saved).widgets.map((w) => w.id), ['b'])
  assert.deepEqual(fromV1({ blocks: [{ id: 'weather', size: 's' }] }).widgets, [])
  const keys = catalog([]).flatMap((g) => g.items.map((it) => it.key))
  assert.deepEqual(keys.filter((k) => pinned.includes(k)), [])
  for (const p of PRESETS) {
    const { widgets } = presetLayout(p.key, [{ id: 1, name: '할 일' }])
    assert.ok(widgets.length > 0 && !widgets.some((w) => pinned.includes(w.type)), p.key)
  }
})

// ── 두 창에서 동시에 고쳤을 때 ──

const note = (id, text, color = 'yellow') => ({ id, type: 'sticky', w: 4, cfg: { text, color } })
const list = (id, items, more = {}) => ({ id, type: 'checklist', w: 4, cfg: { title: '', hideDone: false, items, ...more } })
const item = (id, text, done = false) => ({ id, text, done })
const lay = (...widgets) => ({ preset: null, arrange: 'grid', widgets })
const merge = (server, local, base) => mergeSticky(lay(server), lay(local), new Map([[local.id, base?.cfg ?? null]]))

test('색만 바꿨으면 다른 창에서 적은 글은 그대로 둔다', () => {
  const r = merge(note('a', '새로 적은 글'), note('a', '옛 글', 'pink'), note('a', '옛 글'))
  assert.deepEqual(r.layout.widgets.map((w) => w.cfg), [{ text: '새로 적은 글', color: 'pink' }])
  assert.equal(r.merged, true)
})

test('두 창에서 글을 다르게 적었으면 메모를 둘 다 남긴다', () => {
  const r = merge(note('a', '저쪽 글'), note('a', '이쪽 글'), note('a', '옛 글'))
  assert.deepEqual(r.layout.widgets.map((w) => w.cfg.text), ['저쪽 글', '이쪽 글'])
  assert.notEqual(r.layout.widgets[0].id, r.layout.widgets[1].id)
  // 다시 올리다 또 부딪혀도 메모가 늘어나지 않아요
  const again = mergeSticky(r.layout, r.layout, r.edits)
  assert.equal(again.layout.widgets.length, 2)
  assert.equal(again.merged, false)
})

test('이어서 적은 글이면 긴 쪽 하나만 남긴다', () => {
  assert.deepEqual(merge(note('a', '안녕'), note('a', '안녕하세요'), note('a', '')).layout.widgets.map((w) => w.cfg.text), ['안녕하세요'])
  assert.deepEqual(merge(note('a', '안녕하세요'), note('a', '안녕'), note('a', '')).layout.widgets.map((w) => w.cfg.text), ['안녕하세요'])
})

test('내가 고친 것이 없으면 서버 것을 그대로 쓴다', () => {
  const r = merge(note('a', '저쪽 글'), note('a', '옛 글'), note('a', '옛 글'))
  assert.equal(r.merged, false)
  assert.equal(r.layout.widgets[0].cfg.text, '저쪽 글')
})

test('체크리스트는 항목마다 합친다', () => {
  const base = list('c', [item('1', '하나'), item('2', '둘'), item('3', '셋')])
  // 저쪽: 1 완료, 3 지움, 4 추가 / 이쪽: 2 지움, 1 글 고침, 5 추가, 완료 숨기기
  const theirs = list('c', [item('1', '하나', true), item('2', '둘'), item('4', '넷')], { title: '장보기' })
  const mine = list('c', [item('1', '하나!'), item('3', '셋'), item('5', '다섯')], { hideDone: true })
  const { cfg } = merge(theirs, mine, base).layout.widgets[0]
  assert.deepEqual(cfg.items, [item('1', '하나!', true), item('4', '넷'), item('5', '다섯')])
  assert.equal(cfg.title, '장보기')
  assert.equal(cfg.hideDone, true)
})

test('다른 창에서 위젯을 뺐어도 적은 글은 남긴다', () => {
  const r = mergeSticky(lay(), lay(note('a', '적던 글')), new Map([['a', { text: '', color: 'yellow' }]]))
  assert.deepEqual(r.layout.widgets.map((w) => w.cfg.text), ['적던 글'])
  assert.equal(mergeSticky(lay(), lay(note('a', ' ')), new Map([['a', null]])).merged, false)
})
