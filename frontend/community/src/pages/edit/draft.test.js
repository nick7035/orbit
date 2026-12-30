import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import { clearDrafts, holdDraft, latestDraft, liveDrafts, newDraftId, removeDraft, takeDraft, writeDraft } from './draft.js'

// localStorage 처럼 열쇠가 Object.keys 로 보여요
function storage() {
  const box = {}
  const hidden = (name, value) => Object.defineProperty(box, name, { value })
  hidden('getItem', (key) => (Object.hasOwn(box, key) ? box[key] : null))
  hidden('setItem', (key, value) => { box[key] = String(value) })
  hidden('removeItem', (key) => { delete box[key] })
  return box
}
const draft = (title, savedAt) => ({ form: { title }, images: [], savedAt })

beforeEach(() => { globalThis.localStorage = storage() })

test('탭 두 개의 자동 저장이 서로 덮지 않아요', () => {
  const [a, b] = [newDraftId(), newDraftId()]
  assert.notEqual(a, b)
  writeDraft(7, undefined, a, draft('A', 1), 'auto')
  writeDraft(7, undefined, b, draft('B', 2), 'auto')
  removeDraft(7, undefined, b, 'auto')
  assert.equal(latestDraft(7, undefined).form.title, 'A')
})

test('다른 창에서 쓰고 있는 글은 빼고, 닫힌 창의 글 중 가장 최근 것을 물어요', () => {
  writeDraft(7, undefined, 't1', draft('닫힘', 1), 'auto')
  writeDraft(7, undefined, 't2', draft('쓰는 중', 3), 'auto')
  writeDraft(7, undefined, 't3', draft('저장', 2), 'saved')
  assert.equal(latestDraft(7, undefined).id, 't2')
  const found = latestDraft(7, undefined, new Set(['t2']))
  assert.deepEqual([found.id, found.kind, found.form.title], ['t3', 'saved', '저장'])
  assert.equal(latestDraft(7, undefined, new Set(['t1', 't2', 't3'])), null)
})

test('같은 때 저장했으면 버튼으로 저장한 것을 골라요', () => {
  writeDraft(7, 12, 't1', draft('자동', 5), 'auto')
  writeDraft(7, 12, 't1', draft('버튼', 5), 'saved')
  assert.equal(latestDraft(7, 12).kind, 'saved')
})

test('다른 사람과 다른 글의 것은 섞이지 않아요', () => {
  writeDraft(7, 12, 't1', draft('12번', 1))
  writeDraft(71, 1, 't1', draft('71 회원', 1))
  assert.equal(latestDraft(7, 1), null)
  assert.equal(latestDraft(7, undefined), null)
  assert.equal(latestDraft(1, 1), null)
  assert.equal(latestDraft(7, 12).form.title, '12번')
})

test('창마다 나누기 전에 저장한 글도 불러와요', () => {
  localStorage.setItem('orbit.community.draft.7.new', JSON.stringify(draft('예전 저장', 1)))
  localStorage.setItem('orbit.community.draft.7.new.auto', JSON.stringify(draft('예전 자동', 2)))
  const found = latestDraft(7, undefined)
  assert.deepEqual([found.id, found.kind, found.form.title], ['', 'auto', '예전 자동'])
  assert.equal(takeDraft(7, undefined, '', 't9'), true)
  assert.deepEqual(Object.keys(localStorage).sort(), ['orbit.community.draft.7.new.t9', 'orbit.community.draft.7.new.t9.auto'])
  // 다른 창이 먼저 가져갔어요
  assert.equal(takeDraft(7, undefined, '', 't10'), false)
})

test('로그아웃하면 모든 창의 것을 지워요', () => {
  writeDraft(7, undefined, 't1', draft('A', 1))
  writeDraft(7, 12, 't2', draft('B', 1), 'auto')
  writeDraft(71, undefined, 't3', draft('다른 회원', 1))
  clearDrafts(7)
  assert.deepEqual(Object.keys(localStorage), ['orbit.community.draft.71.new.t3'])
})

test('열린 창만 쓰는 중으로 봐요', async (t) => {
  const held = new Map()
  t.mock.getter(globalThis, 'navigator', () => ({
    locks: {
      request: async (name, run) => { held.set(name, 1); await run(); held.delete(name) },
      query: async () => ({ held: [...held.keys(), 'other'].map((name) => ({ name })) }),
    },
  }))
  const release = holdDraft('t1')
  assert.deepEqual([...await liveDrafts()], ['t1'])
  release()
  await new Promise(setImmediate)
  assert.deepEqual([...await liveDrafts()], [])
})

test('잠금이 없는 브라우저에서도 멈추지 않아요', async (t) => {
  t.mock.getter(globalThis, 'navigator', () => undefined)
  holdDraft('t1')()
  assert.equal((await liveDrafts()).size, 0)
})
