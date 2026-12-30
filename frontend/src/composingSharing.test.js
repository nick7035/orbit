import test from 'node:test'
import assert from 'node:assert/strict'
import { isComposingKey } from './ime.js'
import { createSharingTabs } from './features/meeting/sharingTabs.js'
import { kstInput, kstInputDate, kstShort } from './format.js'

test('Safari 가 조합을 끝내며 주는 Enter 도 조합 중으로 봐요', () => {
  assert.equal(isComposingKey({ key: 'Enter', keyCode: 229, nativeEvent: { isComposing: false } }), true)
  assert.equal(isComposingKey({ key: 'Enter', keyCode: 13, nativeEvent: { isComposing: true } }), true)
  assert.equal(isComposingKey({ key: 'Enter', keyCode: 13, nativeEvent: { isComposing: false } }), false)
})

/** 탭 여러 개가 나눠 쓰는 채널과 잠금 (브라우저의 규칙대로: shared 끼리는 같이, 나머지는 차례대로) */
function browser() {
  const channels = new Set()
  const held = new Set()
  const queue = []
  const pump = () => {
    while (queue.length) {
      const next = queue[0]
      const free = held.size === 0 || (next.shared && [...held].every((h) => h.shared))
      if (!free) return
      queue.shift()
      held.add(next)
      Promise.resolve(next.fn()).then(() => { held.delete(next); next.done(); pump() })
    }
  }
  return {
    locks: {
      request(name, options, fn) {
        const run = fn ?? options
        return new Promise((done) => { queue.push({ shared: options.mode === 'shared', fn: run, done }); pump() })
      },
    },
    tab() {
      const channel = { postMessage: (data) => channels.forEach((c) => c !== channel && queueMicrotask(() => c.onmessage?.({ data }))) }
      channels.add(channel)
      return createSharingTabs({ channel, locks: this.locks, onChange() {} })
    },
  }
}
const settle = () => new Promise((r) => setTimeout(r, 5))

test('한 탭이 화면을 공유하면 다른 탭도 알고, 끝나면 풀려요', async () => {
  const b = browser()
  const [meeting, other] = [b.tab(), b.tab()]
  meeting.set(true)
  await settle()
  assert.equal(other.get(), true)
  assert.equal(meeting.get(), false) // 내 공유는 회의 상태가 알아요

  const late = b.tab() // 공유하는 중에 새로 연 탭
  await settle()
  assert.equal(late.get(), true)

  meeting.set(false)
  await settle()
  assert.deepEqual([other.get(), late.get()], [false, false])

  meeting.set(true) // 다시 공유해도 알아요
  await settle()
  assert.deepEqual([other.get(), late.get()], [true, true])
  meeting.set(false)
})

test('투표 마감은 PC 시간대와 상관없이 한국 시간으로 정하고 보여 줘요', () => {
  const at = new Date('2026-12-27T15:30:00Z') // 한국 28일 00:30
  assert.equal(kstInput(at), '2026-12-28T00:30')
  assert.equal(kstInputDate('2026-12-28T00:30').toISOString(), at.toISOString())
  assert.equal(kstShort(at, new Date('2026-12-27T14:00:00Z')), '내일 00:30')
  assert.equal(kstShort(at, new Date('2026-12-27T15:10:00Z')), '오늘 00:30')
  assert.equal(kstShort(at, new Date('2026-12-20T00:00:00Z')), '12월 28일 (월) 00:30')
})
