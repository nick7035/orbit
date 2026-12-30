import assert from 'node:assert/strict'
import { afterEach, test } from 'node:test'
import { readHead } from './readHead.js'

const real = globalThis.fetch
afterEach(() => { globalThis.fetch = real })

/** 서버가 Range 를 지키지 않고 통째로 보내도 앞부분만 읽어야 해요 */
function serve(text, status = 206) {
  const bytes = new TextEncoder().encode(text)
  let sent = 0
  const asked = []
  globalThis.fetch = async (_url, options) => {
    asked.push(options.headers.Range)
    return new Response(new ReadableStream({
      pull(c) {
        if (sent >= bytes.length) return c.close()
        c.enqueue(bytes.slice(sent, sent += 4))
      },
    }), { status })
  }
  return { asked, sent: () => sent }
}

test('짧은 파일은 그대로', async () => {
  serve('안녕')
  assert.deepEqual(await readHead('u', undefined, 6), { text: '안녕', cut: false })
})

test('긴 파일은 앞부분만 받고, 걸린 글자는 버려요', async () => {
  const s = serve('안녕하세요'.repeat(1000))
  assert.deepEqual(await readHead('u', undefined, 7), { text: '안녕', cut: true })
  assert.deepEqual(s.asked, ['bytes=0-7'])
  assert.ok(s.sent() < 40)
})

test('빈 파일은 빈 글, 오류 응답은 오류', async () => {
  globalThis.fetch = async () => new Response(null, { status: 416 })
  assert.deepEqual(await readHead('u'), { text: '', cut: false })
  globalThis.fetch = async () => new Response('{"code":"X"}', { status: 403 })
  await assert.rejects(readHead('u'), /403/)
})
