import test from 'node:test'
import assert from 'node:assert/strict'
import { cloudUpload, preparePhoto, sendDirect } from '../camera/transfer.js'
import { cancelOut, outboxOf, setDmTeam } from '../../../src/features/dm/dmStore.js'

function requests(t) {
  const sent = []
  const previous = globalThis.XMLHttpRequest
  globalThis.XMLHttpRequest = class {
    upload = {}
    open(method, url) { this.url = url }
    send(body) {
      this.file = body.get('file')
      sent.push(this)
    }
    abort() {
      this.aborted = true
      this.onabort()
    }
    finish() {
      this.status = 200
      this.responseText = JSON.stringify({ file: { id: 9 } })
      this.onload()
    }
  }
  t.after(() => { globalThis.XMLHttpRequest = previous })
  return sent
}

const tick = () => new Promise(resolve => setImmediate(resolve))

test('폴더는 보내기 직전에 겹침을 피하고 대화방만 fromChat을 써요', async t => {
  const sent = requests(t)
  const file = new File(['data'], 'test.txt')
  const options = { file, teamId: 2, signal: new AbortController().signal }
  const get = t.mock.method(globalThis, 'fetch', async () => Response.json([{ name: file.name }]))
  const folder = cloudUpload({ ...options, folder: 7 })
  await tick()
  assert.equal(get.mock.calls[0].arguments[0], '/api/teams/2/files?folderId=7')
  assert.equal(sent[0].url, '/api/teams/2/files?folderId=7')
  assert.equal(sent[0].file.name, 'test (2).txt')
  sent[0].finish()
  assert.equal((await folder).file.id, 9)
  const chat = cloudUpload({ ...options, room: { id: 4 } })
  assert.equal(sent[1].url, '/api/teams/2/files?fromChat=true')
  assert.equal(sent[1].file.name, file.name)
  assert.equal(get.mock.callCount(), 1)
  sent[1].finish()
  await chat
})

test('제출 폴더를 다른 사람이 먼저 만들면 그 폴더에 올려요', async t => {
  const sent = requests(t)
  const replies = [
    Response.json([]),
    Response.json({ success: false, error: { code: 'CONFLICT' } }, { status: 409 }),
    Response.json([{ id: 5, name: '할 일 제출', parentId: null }]),
    Response.json([]),
  ]
  t.mock.method(globalThis, 'fetch', async () => replies.shift())
  const result = cloudUpload({ file: new File(['data'], 'test.txt'), teamId: 2, task: true, signal: new AbortController().signal })
  await tick()
  assert.equal(sent[0].url, '/api/teams/2/files?folderId=5&fromTask=true')
  sent[0].finish()
  await result
})

test('1:1에서 보내는 파일 하나만 취소하고 다음 파일은 계속 보내요', async t => {
  const sent = requests(t)
  t.mock.method(globalThis, 'fetch', async () => Response.json({ ready: true }))
  setDmTeam(3)
  t.after(() => setDmTeam(null))
  const first = new AbortController()
  const sending = sendDirect(7, new File(['a'], 'a.txt'), first.signal, () => {})
  const next = sendDirect(7, new File(['b'], 'b.txt'), new AbortController().signal, () => {})
  await tick()
  cancelOut(8, outboxOf(7)[0].key)
  assert.equal(outboxOf(7).length, 2)
  first.abort()
  await assert.rejects(sending, /취소/)
  await tick()
  assert.ok(sent[0].aborted)
  assert.equal(sent[1].file.name, 'b.txt')
  assert.equal(outboxOf(7).length, 1)
  sent[1].finish()
  await next
  assert.equal(outboxOf(7).length, 0)
  const denied = sendDirect(7, new File(['c'], 'c.txt'), new AbortController().signal, () => {})
  await tick()
  sent[2].status = 403
  sent[2].responseText = JSON.stringify({ success: false, error: { code: 'NOT_TEAM_MEMBER' } })
  sent[2].onload()
  await assert.rejects(denied, { code: 'NOT_TEAM_MEMBER' })
})

test('사진을 해석하지 못하면 원본으로 대신하지 않아요', async t => {
  const previous = globalThis.createImageBitmap
  globalThis.createImageBitmap = async () => { throw new Error('해석 실패') }
  t.after(() => { globalThis.createImageBitmap = previous })
  for (const type of ['image/jpeg', 'image/webp', 'image/heic', 'image/png', 'image/gif']) {
    await assert.rejects(preparePhoto(new File(['broken'], 'test', { type })), /해석 실패/)
  }
  const gif = await preparePhoto(new File(['GIF89a...'], 'test.gif', { type: 'image/gif' }))
  assert.equal(await gif.text(), 'GIF89a...')
})
