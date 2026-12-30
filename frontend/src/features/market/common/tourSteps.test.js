import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { TOUR_PARTS, TOUR_STEPS } from './tourSteps.js'

const layout = readFileSync(new URL('./layout.jsx', import.meta.url), 'utf8')

test('튜토리얼이 비추는 곳은 모두 메뉴에 있다', () => {
  for (const target of TOUR_STEPS.flatMap((s) => s.target ?? [])) {
    assert.ok(layout.includes(`tour: '${target}'`) || layout.includes(`data-tour="${target}"`), target)
  }
})

test('위 탭 → 맡길래요 → 일할래요 순서이고, 메뉴를 비추는 단계는 그쪽 메뉴를 켠다', () => {
  const order = TOUR_STEPS.map((s) => TOUR_PARTS.findIndex((p) => p.key === s.part))
  assert.deepEqual(order, [...order].sort((a, b) => a - b))
  for (const s of TOUR_STEPS) if (s.target && s.part !== 'find') assert.equal(s.side, s.part, s.title)
})
