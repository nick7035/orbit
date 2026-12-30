import test from 'node:test'
import assert from 'node:assert/strict'
import { CHIP_SORTS, firstSort, nextSort } from './cloudSort.js'

test('정렬 칩에는 등록자가 없다 (거르기 칩과 겹쳐요)', () => {
  assert.deepEqual(CHIP_SORTS.map((s) => s.key), ['name', 'size', 'date'])
})

test('칩에서 고르면 늘 첫 방향, 표 머리글은 다시 누르면 뒤집힌다', () => {
  assert.deepEqual(firstSort('name'), { key: 'name', dir: 'asc' })
  assert.deepEqual(firstSort('date'), { key: 'date', dir: 'desc' })
  assert.deepEqual(nextSort({ key: 'date', dir: 'desc' }, 'date'), { key: 'date', dir: 'asc' })
  assert.deepEqual(nextSort({ key: 'date', dir: 'desc' }, 'uploader'), { key: 'uploader', dir: 'asc' })
})
