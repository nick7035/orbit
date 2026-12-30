import { test } from 'node:test'
import assert from 'node:assert/strict'
import { latestDeletedAt, purgeQueries } from './trashRequest.js'

const at = (...times) => latestDeletedAt(times.map((deletedAt) => ({ deletedAt })))

test('마이크로초까지 견줘서 가장 늦은 것을 골라요', () => {
  assert.equal(at('2026-12-28T06:00:00.123456Z', '2026-12-28T06:00:00.123457Z', '2026-12-28T06:00:00.123Z'), '2026-12-28T06:00:00.123457Z')
  assert.equal(at('2026-12-28T06:00:00.5Z', '2026-12-28T06:00:00.45Z'), '2026-12-28T06:00:00.5Z')
  assert.equal(at('2026-12-28T06:00:01Z', '2026-12-28T06:00:00.999999Z'), '2026-12-28T06:00:01Z')
  assert.equal(at('2026-12-28T15:00:00.000001+09:00', '2026-12-28T06:00:00Z'), '2026-12-28T15:00:00.000001+09:00')
  assert.equal(at(), null)
})

test('폴더만 지워도 ids= 를 붙이고, + 는 바꿔 보내요', () => {
  assert.deepEqual(purgeQueries([], [{ id: 3 }], '2026-12-28T15:00:00+09:00'),
    ['ids=&folderIds=3&until=2026-12-28T15%3A00%3A00%2B09%3A00'])
  assert.deepEqual(purgeQueries([{ id: 1 }, { id: 2 }], [{ id: 3 }], null, 2), ['ids=1,2', 'ids=&folderIds=3'])
  assert.deepEqual(purgeQueries([], [], null), [])
})
