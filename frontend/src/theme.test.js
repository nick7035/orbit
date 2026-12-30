import { test } from 'node:test'
import assert from 'node:assert/strict'

test('저장값이 없으면 라이트로 시작하고 다른 창의 테마 변경도 따라가요', async t => {
  const dataset = {}
  const bar = []
  const writes = []
  const values = new Map()
  const key = 'orbit.theme'
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  t.after(() => {
    delete globalThis.window
    delete globalThis.document
    if (original) Object.defineProperty(globalThis, 'localStorage', original)
    else delete globalThis.localStorage
  })
  globalThis.document = { documentElement: { dataset } }
  globalThis.window = new EventTarget()
  window.orbitDesktop = { isDesktop: true, setTheme: theme => bar.push(theme) }
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: k => values.get(k) ?? null,
      setItem(k, value) {
        writes.push([k, value])
        values.set(k, value)
      },
    },
  })
  function storage(k, newValue) {
    if (k === null) values.clear()
    else values.set(k, newValue)
    window.dispatchEvent(Object.assign(new Event('storage'), { key: k, newValue }))
  }

  const { toggleTheme, setTheme } = await import('./theme.js')
  // 처음 바꿀 때 상단바에 전달되는 첫 값이 시작 테마예요.
  toggleTheme()
  assert.deepEqual(bar, ['light', 'dark'])
  setTheme('light')
  setTheme('dark')
  assert.equal(values.get(key), 'dark')
  setTheme('light')
  const count = writes.length

  storage(key, 'dark')
  assert.equal(dataset.theme, 'dark')
  assert.equal(bar.at(-1), 'dark')
  storage('other', 'light')
  assert.equal(dataset.theme, 'dark')
  storage(null, null)
  assert.equal(dataset.theme, undefined)
  assert.equal(bar.at(-1), 'light')
  assert.equal(writes.length, count)
})

test('라이트로 고정한 화면은 저장된 다크를 따르지 않고, 저장값과 앱의 테마도 건드리지 않아요', async t => {
  const dataset = { theme: 'dark' }
  const bar = []
  const writes = []
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  t.after(() => {
    delete globalThis.window
    delete globalThis.document
    if (original) Object.defineProperty(globalThis, 'localStorage', original)
    else delete globalThis.localStorage
  })
  globalThis.document = { documentElement: { dataset } }
  globalThis.window = new EventTarget()
  window.orbitDesktop = { isDesktop: true, setTheme: theme => bar.push(theme) }
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: { getItem: () => 'dark', setItem: (...a) => writes.push(a) },
  })

  const { lockLight, toggleTheme } = await import('./theme.js?locked')
  lockLight()
  assert.equal(dataset.theme, undefined)
  toggleTheme()
  window.dispatchEvent(Object.assign(new Event('storage'), { key: 'orbit.theme', newValue: 'dark' }))
  assert.equal(dataset.theme, undefined)
  assert.deepEqual(bar, [])
  assert.deepEqual(writes, [])
})
