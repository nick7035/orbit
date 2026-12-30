import test from 'node:test'
import assert from 'node:assert/strict'
import { fillColumns, interlock } from './interlock.js'

/** 겹치는 곳이 없고, 위젯 아래에 빈틈이 없는지 칸마다 확인해요 */
function check(items) {
  const at = interlock(items)
  const end = Math.max(...[...at.values()].map((p) => p.row + p.rows))
  const cells = Array.from({ length: end }, () => Array(12).fill(null))
  for (const it of items) {
    const p = at.get(it.id)
    assert.ok(p.rows >= it.rows, `${it.id} 내용이 잘리면 안 돼요`)
    for (let r = p.row; r < p.row + p.rows; r++) {
      for (let c = p.col; c < p.col + it.w; c++) {
        assert.equal(cells[r][c], null, `${it.id} 와 ${cells[r][c]} 가 겹쳐요`)
        cells[r][c] = it.id
      }
    }
  }
  return { at, cells, holes: cells.flat().filter((v) => v === null).length }
}

test('한 줄에 놓인 위젯은 가장 긴 위젯에 아래 끝을 맞춰요', () => {
  const { at, holes } = check([{ id: 'a', w: 4, rows: 10 }, { id: 'b', w: 4, rows: 25 }, { id: 'c', w: 4, rows: 17 }])
  assert.deepEqual([...at.values()].map((p) => p.rows), [25, 25, 25])
  assert.equal(holes, 0)
})

test('기본 구성은 높이가 달라도 빈틈 없이 맞물려요', () => {
  const { holes } = check([
    { id: 'summary', w: 12, rows: 18 }, { id: 'due', w: 8, rows: 40 }, { id: 'clock', w: 4, rows: 15 },
    { id: 'mine', w: 8, rows: 22 }, { id: 'notice', w: 4, rows: 19 },
    { id: 'upcoming', w: 4, rows: 30 }, { id: 'files', w: 4, rows: 27 }, { id: 'weather', w: 4, rows: 41 },
  ])
  assert.equal(holes, 0)
})

test('높이가 비슷하면 같은 줄의 위아래 선이 똑같아요', () => {
  const { at, holes } = check([
    { id: 'due', w: 8, rows: 27 }, { id: 'clock', w: 4, rows: 17 },
    { id: 'mine', w: 8, rows: 27 }, { id: 'notice', w: 4, rows: 16 },
  ])
  assert.deepEqual([at.get('clock').row, at.get('clock').rows], [at.get('due').row, at.get('due').rows])
  assert.deepEqual([at.get('notice').row, at.get('notice').rows], [at.get('mine').row, at.get('mine').rows])
  assert.equal(holes, 0)
})

test('한 위젯만 아주 길면 짧은 위젯을 옆에 쌓아요', () => {
  const { at, holes } = check([{ id: 'long', w: 8, rows: 90 }, { id: 'a', w: 4, rows: 28 }, { id: 'b', w: 4, rows: 30 }, { id: 'c', w: 4, rows: 25 }])
  assert.deepEqual(['a', 'b', 'c'].map((id) => at.get(id).col), [8, 8, 8])
  assert.equal(holes, 0)
})

test('무작위 배치에서도 겹치거나 내용이 잘리지 않아요', () => {
  let seed = 7
  const rnd = (n) => (seed = (seed * 1103515245 + 12345) % 2147483648) % n
  for (let i = 0; i < 200; i++) check(Array.from({ length: 1 + rnd(14) }, (_, k) => ({ id: `w${k}`, w: 3 + rnd(10), rows: 10 + rnd(60) })))
})

test('크기를 끄는 중인 위젯은 늘리지 않아요', () => {
  const at = interlock([{ id: 'a', w: 6, rows: 10, keep: true }, { id: 'b', w: 6, rows: 30 }])
  assert.equal(at.get('a').rows, 10)
})

test('위젯이 없으면 빈 결과', () => {
  assert.equal(interlock([]).size, 0)
  assert.equal(fillColumns([[], []], 16).size, 0)
})

test('기둥 배치는 마지막 위젯이 모자란 만큼 늘어나요', () => {
  const fill = fillColumns([[{ id: 'a', height: 100 }, { id: 'b', height: 50 }], [{ id: 'c', height: 120 }]], 16)
  assert.equal(fill.get('b'), 0)
  assert.equal(fill.get('c'), 46)
  assert.equal(fill.has('a'), false)
})
