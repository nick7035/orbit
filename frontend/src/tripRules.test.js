import test from 'node:test'
import assert from 'node:assert/strict'
import { opensOn, tripDatesError } from './pages/trip/tripCodes.js'
import { schedulePatch, undoPatch } from './pages/trip/planner/plannerLib.js'

const stop = {
  id: 5, day: '2026-12-20', startTime: '10:00:00', durationMinutes: 60, title: '점심', placeName: '순두부', placeId: 9,
  kind: 'NORMAL', kindLabel: '식사', memo: null, done: false,
}

test('일정은 바꾼 칸 이름만 알려서, 팀원이 바꾼 다른 칸을 덮지 않아요', () => {
  assert.deepEqual(schedulePatch(stop, { memo: '예약함' }).changed, ['memo'])
  assert.equal(schedulePatch(stop, { memo: '예약함' }).value.title, '점심')
  // 장소·종류는 여러 칸이 한 묶음
  assert.deepEqual(schedulePatch(stop, { placeName: '두부집', placeId: null }).changed, ['place'])
  assert.deepEqual(schedulePatch(stop, { kindLabel: '숙소 체크인', kind: 'CHECK_IN' }).changed, ['kind'])
  assert.deepEqual(schedulePatch(stop, { day: '2026-12-21', startTime: null }).changed, ['day', 'startTime'])
})

test('저장에 실패하면 먼저 바꾼 칸만 되돌리고, 그 사이 새로 온 값은 그대로 둬요', () => {
  const patch = { done: true }
  assert.equal(undoPatch([{ ...stop, done: true, memo: '새 메모' }], stop, patch)[0].done, false)
  assert.equal(undoPatch([{ ...stop, done: true, memo: '새 메모' }], stop, patch)[0].memo, '새 메모')
  const fresh = { ...stop, day: '2026-12-22' }
  assert.equal(undoPatch([fresh], stop, { day: '2026-12-21' })[0].day, '2026-12-22')
})

test('여행 날짜는 떠나는 날이 있어야 하고 60일까지예요', () => {
  assert.equal(tripDatesError('', ''), '')
  assert.equal(tripDatesError('2026-12-20', ''), '')
  assert.match(tripDatesError('', '2026-12-20'), /출발하는 날/)
  assert.match(tripDatesError('2026-12-20', '2026-12-19'), /뒤로/)
  assert.equal(tripDatesError('2026-12-20', '2027-02-17'), '')
  assert.match(tripDatesError('2026-12-20', '2027-02-18'), /60일/)
})

test('예보가 나오는 날은 10일 전이고, 이미 지났으면 알려 주지 않아요', () => {
  assert.equal(opensOn('2027-01-20', '2026-12-27'), '2027-01-10')
  assert.equal(opensOn('2027-01-06', '2026-12-27'), null)
})
