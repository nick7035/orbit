import { beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'

// node 의 가짜 타이머는 이미 울린 타이머를 clearTimeout 하면 다른 타이머까지 지워서 직접 만들어요
let now = 1_000_000
let timers = new Map()
let timerId = 0
Date.now = () => now
globalThis.setTimeout = (fn, wait = 0) => {
  timers.set(++timerId, { fn, at: now + wait })
  return timerId
}
globalThis.clearTimeout = (id) => timers.delete(id)
function advance(ms) {
  now += ms
  for (const [id, { fn, at }] of [...timers].sort((a, b) => a[1].at - b[1].at)) {
    if (at <= now && timers.delete(id)) fn()
  }
}

const store = new Map()
let full = false
// Object.keys(localStorage) 가 키를 돌려주는 가짜 저장소
globalThis.localStorage = new Proxy({
  getItem: (key) => store.get(key) ?? null,
  setItem: (key, value) => {
    if (full && key.startsWith('orbit.docDraft')) throw new Error('자리 없음')
    store.set(key, value)
  },
  removeItem: (key) => store.delete(key),
}, {
  ownKeys: () => [...store.keys()],
  getOwnPropertyDescriptor: () => ({ enumerable: true, configurable: true }),
})

// 다른 탭에서 로그인 정보가 바뀌었을 때 (storage 이벤트)
const heard = {}
globalThis.window = { addEventListener: (type, fn) => { (heard[type] ??= []).push(fn) } }
globalThis.document = { addEventListener() {} }
function otherTab(reason) {
  store.set('orbit.authEnded', reason)
  store.delete('orbit.auth')
  heard.storage.forEach((fn) => fn({ key: 'orbit.auth' }))
}

const { logout, saveLogin } = await import('../../auth.js')
const { docMoved, flushDoc, flushDocs, hasUnsavedDocs, openDocSaver, saveDraftAsNew, settleDoc } = await import('./docSaver.js')
const { hasDrafts, leftoverDrafts, newDraftKey, readDraft, writeDraft } = await import('../../lib/docDrafts.js')

const FILE = 7
let files, posts, puts, fail, nextId
const hashOf = (text) => `#${text}`

/** 서버 흉내. fail 에 넣은 것을 차례로 써요: 상태 번호, 'lost'(저장하고 답만 못 받음), 함수(먼저 할 일) */
globalThis.fetch = async (url, { method = 'GET', body }) => {
  const reply = (status, data, code) => new Response(JSON.stringify(status < 400
    ? { success: true, data } : { success: false, error: { code, message: '실패' } }), { status })
  const json = body && JSON.parse(body)
  if (method === 'POST') posts.push(json)
  if (method === 'PUT') puts.push({ url, ...json })
  const step = fail[method]?.shift()
  if (typeof step === 'function') await step()
  if (step === 'offline') throw new TypeError('fetch failed')
  if (Array.isArray(step)) return reply(step[0], null, step[1])
  if (method === 'POST') {
    const id = nextId++
    files.set(id, { text: '', name: `${json.name}.md`, folderId: json.folderId })
    return reply(201, { fileId: id, text: '', hash: hashOf(''), name: `${json.name}.md` })
  }
  const id = Number(url.match(/files\/(\d+)/)[1])
  const file = files.get(id)
  if (!file) return reply(404, null, 'NOT_FOUND')
  if (method === 'PUT') {
    if (file.text !== json.text) {
      if (hashOf(file.text) !== json.baseHash) return reply(409, null, 'DOC_CHANGED')
      file.text = json.text
    }
    if (step === 'lost') throw new TypeError('fetch failed')
    return reply(200, { hash: hashOf(file.text), savedAt: '저장한 때' })
  }
  return reply(200, { fileId: id, ...file, hash: hashOf(file.text), savedAt: '읽은 때' })
}

const login = (id) => saveLogin({ accessToken: `t${id}`, expiresAt: '2999-01-01T00:00:00Z', user: { id, name: '회원', email: 'a@example.com' } })
const settle = async () => { for (let i = 0; i < 60; i++) await Promise.resolve(); await new Promise((r) => setImmediate(r)); await new Promise((r) => setImmediate(r)) }
const tick = async (ms) => {
  for (let left = ms; left > 0; left -= 500) {
    advance(Math.min(500, left))
    await settle()
  }
}
const open = () => openDocSaver({ fileId: FILE, name: '메모.md', folderId: 3, text: '처음', hash: hashOf('처음') }, { teamId: 1 })
const type = (saver, text) => saver.change(() => text)
const status = (saver) => saver.getState().status
const sent = () => puts.map((p) => p.text)

let current
beforeEach(async () => {
  current?.stop()
  timers = new Map()
  full = false
  store.clear()
  files = new Map([[FILE, { text: '처음', name: '메모.md', folderId: 3 }]])
  posts = []
  puts = []
  fail = { GET: [], PUT: [], POST: [] }
  nextId = 100
  login(1)
  current = open()
})

test('멈춘 지 2초 뒤에 저장하고, 저장되면 이 PC 의 글을 지워요', async () => {
  type(current, '하나')
  assert.equal(status(current), 'dirty')
  await tick(1500)
  assert.deepEqual(sent(), [])
  assert.ok(hasDrafts(1))
  assert.ok(hasUnsavedDocs())
  await tick(500)
  assert.deepEqual(sent(), ['하나'])
  assert.equal(status(current), 'saved')
  assert.equal(current.getState().savedAt, '저장한 때')
  assert.equal(hasDrafts(1), false)
  assert.equal(hasUnsavedDocs(), false)
})

test('쉬지 않고 쓰면 10초마다 저장해요', async () => {
  for (let i = 1; i <= 20; i++) {
    type(current, `글${i}`)
    await tick(1000)
  }
  assert.equal(puts.length, 2)
  assert.equal(puts[1].baseHash, hashOf(puts[0].text))
})

test('한 번에 하나만 보내고, 보내는 동안 쓴 것은 가장 새 글 하나로 보내요', async () => {
  let answer
  fail.PUT.push(() => new Promise((resolve) => { answer = resolve }))
  type(current, '1')
  current.flush()
  await settle()
  type(current, '2')
  await tick(1000)
  type(current, '3')
  current.flush()
  await tick(3000)
  assert.deepEqual(sent(), ['1'])
  answer()
  await settle()
  await tick(500)
  assert.deepEqual(sent(), ['1', '3'])
  assert.equal(files.get(FILE).text, '3')
  assert.equal(status(current), 'saved')
})

test('보내는 동안 더 쓴 글은 이 PC 에 남아요', async () => {
  let answer
  fail.PUT.push(() => new Promise((resolve) => { answer = resolve }))
  type(current, '1')
  current.flush()
  await settle()
  type(current, '2')
  await tick(1000)
  answer()
  await settle()
  const key = [...store.keys()].find((k) => k.startsWith('orbit.docDraft'))
  assert.equal(readDraft(key).text, '2')
})

test('원래 글로 돌아오면 보내지 않아요', async () => {
  type(current, '하나')
  type(current, '처음')
  await tick(2000)
  assert.deepEqual(sent(), [])
  assert.equal(status(current), 'saved')
})

test('끊기거나 서버 오류면 2 · 5 · 15 · 30초 뒤 가장 새 글로 다시 보내요', async () => {
  fail.PUT.push('offline', [503, 'DOC_BUSY'], [500, 'X'], 'offline')
  type(current, '1')
  await tick(2000)
  assert.equal(status(current), 'retrying')
  type(current, '2')
  await tick(2000)
  assert.equal(puts.length, 2)
  await tick(4500)
  assert.equal(puts.length, 2)
  await tick(500)
  assert.equal(puts.length, 3)
  await tick(15_000)
  assert.equal(puts.length, 4)
  await tick(30_000)
  assert.deepEqual(sent(), ['1', '2', '2', '2', '2'])
  assert.equal(status(current), 'saved')
})

test('저장은 됐는데 답만 못 받았으면, 더 쓴 뒤 다시 보내도 "다른 창에서 고침" 이 아니에요', async () => {
  fail.PUT.push('lost')
  type(current, '1')
  await tick(2000)
  assert.equal(files.get(FILE).text, '1')
  type(current, '1과 2')
  await tick(2000)
  assert.equal(status(current), 'saved')
  assert.equal(files.get(FILE).text, '1과 2')
})

test('답을 못 받은 사이 정말 다른 곳에서 고쳤으면 멈춰요', async () => {
  fail.PUT.push('offline')
  type(current, '내 글')
  await tick(2000)
  files.get(FILE).text = '저쪽 글'
  await tick(2000)
  assert.equal(status(current), 'conflict')
  assert.equal(files.get(FILE).text, '저쪽 글')
})

test('지워졌거나 권한이 없으면 다시 보내지 않고, 고쳐도 이 PC 에만 둬요', async () => {
  for (const [code, name] of [[404, 'NOT_FOUND'], [403, 'DOCS_PERSONAL_ONLY'], [409, 'DOC_TRASHED']]) {
    current.stop()
    current = open()
    puts = []
    fail.PUT.push([code, name])
    type(current, `글 ${code}`)
    await tick(2000)
    assert.equal(status(current), 'blocked')
    assert.equal(current.getState().error.code, name)
    type(current, `더 쓴 글 ${code}`)
    await tick(60_000)
    assert.equal(puts.length, 1)
    assert.ok([...store.values()].some((v) => v.includes(`더 쓴 글 ${code}`)))
  }
})

test('너무 크거나 안전하게 쓸 수 없는 글은 고치면 다시 보내요', async () => {
  fail.PUT.push([413, 'DOC_TOO_LARGE'])
  type(current, '아주 긴 글')
  await tick(2000)
  assert.equal(status(current), 'blocked')
  current.change(() => { throw Object.assign(new Error('x'), { code: 'DOC_UNSAFE' }) })
  await tick(2000)
  assert.equal(current.getState().error.code, 'DOC_UNSAFE')
  type(current, '짧은 글')
  await tick(2000)
  assert.equal(status(current), 'saved')
  assert.deepEqual(sent(), ['아주 긴 글', '짧은 글'])
})

async function conflicted() {
  files.get(FILE).text = '저쪽 글'
  type(current, '내 글')
  await tick(2000)
  assert.equal(status(current), 'conflict')
  type(current, '내 글 더')
  await tick(20_000)
  assert.equal(puts.length, 1)
}

test('다른 창에서 고쳤으면 멈추고, 내 글로 저장하면 새 버전으로 보내요', async () => {
  await conflicted()
  await current.resolveMine()
  assert.equal(status(current), 'saved')
  assert.equal(puts[1].newVersion, true)
  assert.equal(files.get(FILE).text, '내 글 더')
  assert.equal(hasDrafts(1), false)
})

test('저쪽 글 보기는 내 글을 새 문서에 본문까지 저장한 다음에 바꿔요', async () => {
  await conflicted()
  const { mine, theirs } = await current.takeTheirs()
  assert.equal(files.get(mine.fileId).text, '내 글 더')
  assert.equal(files.get(mine.fileId).name, '메모 (내 글).md')
  assert.equal(theirs.text, '저쪽 글')
  assert.equal(files.get(FILE).text, '저쪽 글')
  assert.equal(status(current), 'saved')
  type(current, '저쪽 글에 이어서')
  await tick(2000)
  assert.equal(files.get(FILE).text, '저쪽 글에 이어서')
})

test('409 를 푸는 중에 실패하면 내 글이 그대로 있고, 다시 눌러도 새 문서가 하나예요', async () => {
  await conflicted()
  fail.PUT.push('lost')
  await assert.rejects(current.takeTheirs())
  assert.equal(status(current), 'conflict')
  assert.ok(hasDrafts(1))
  type(current, '내 글 더 더')
  const { mine } = await current.takeTheirs()
  assert.equal(files.size, 2)
  assert.equal(files.get(mine.fileId).text, '내 글 더 더')
})

test('푸는 동안에는 고칠 수 없어요', async () => {
  await conflicted()
  let answer
  fail.GET.push(() => new Promise((resolve) => { answer = resolve }))
  const done = current.resolveMine()
  assert.equal(status(current), 'resolving')
  assert.equal(type(current, '끼어든 글'), false)
  await settle()
  answer()
  await done
  assert.equal(files.get(FILE).text, '내 글 더')
})

test('영구 삭제된 문서는 새 문서로 저장해요. 폴더도 없으면 맨 위에요', async () => {
  files.delete(FILE)
  type(current, '남은 글')
  await tick(2000)
  assert.equal(current.getState().error.status, 404)
  fail.POST.push([404, 'NOT_FOUND'])
  const made = await current.saveAsNew()
  assert.deepEqual(posts, [{ folderId: 3, name: '메모' }, { name: '메모' }])
  assert.equal(files.get(made.fileId).text, '남은 글')
  assert.equal(status(current), 'stopped')
  assert.equal(hasDrafts(1), false)
})

test('떠난 뒤에도 끝까지 보내고, 다시 열 때 기다려요', async () => {
  fail.PUT.push('offline')
  type(current, '떠나기 전')
  current.leave()
  await settle()
  assert.equal(status(current), 'retrying')
  await tick(2000)
  assert.equal(files.get(FILE).text, '떠나기 전')
  assert.equal(status(current), 'stopped')

  current = open()
  current.rebase({ text: '떠나기 전', hash: hashOf('떠나기 전') })
  type(current, '또 떠나기')
  await settleDoc(FILE)
  assert.equal(files.get(FILE).text, '또 떠나기')
  assert.equal(status(current), 'stopped')
})

test('저장하지 못하고 떠난 글은 남은 글로 나와요. 쓰고 있는 글은 안 나와요', async () => {
  fail.PUT.push([404, 'NOT_FOUND'])
  type(current, '못 보낸 글')
  await tick(1000)
  assert.equal((await leftoverDrafts(1, FILE)).length, 0)
  await current.leave()
  const [draft] = await leftoverDrafts(1, FILE)
  assert.equal(draft.text, '못 보낸 글')
  assert.equal(draft.baseHash, hashOf('처음'))
  assert.equal((await leftoverDrafts(1)).length, 1)
  assert.equal((await leftoverDrafts(2)).length, 0)
  assert.equal((await leftoverDrafts(1, 70)).length, 0)
})

test('두 창이 같은 문서를 열어도 서로의 글을 지우지 않아요', async () => {
  const other = `orbit.docDraft.v1.1.${FILE}.other`
  writeDraft(other, { fileId: FILE, rev: 1, text: '다른 창 글', at: 1 })
  type(current, '이 창 글')
  await tick(2000)
  assert.equal(status(current), 'saved')
  assert.equal(readDraft(other).text, '다른 창 글')
})

test('로그인이 만료되면 막 쓴 글까지 남기고, 직접 로그아웃하면 그 회원의 것만 지워요', async () => {
  writeDraft('orbit.docDraft.v1.2.9.x', { fileId: 9, rev: 1, text: '다른 회원 글', at: 1 })
  type(current, '만료 직전')
  logout({ expired: true })
  assert.equal(status(current), 'stopped')
  assert.equal((await leftoverDrafts(1, FILE))[0].text, '만료 직전')
  await tick(60_000)
  assert.deepEqual(sent(), [])

  login(1)
  current = open()
  type(current, '로그아웃 직전')
  logout({ type: 'click' }) // onClick={logout} 은 이벤트를 넘겨요
  assert.equal(hasDrafts(1), false)
  assert.equal(hasDrafts(2), true)
  await tick(60_000)
  assert.deepEqual(sent(), [])
})

test('출입증 시간이 지나 저절로 로그아웃돼도 글이 남아요', async () => {
  saveLogin({ accessToken: 't', expiresAt: new Date(Date.now() + 5000).toISOString(), user: { id: 1, name: '회원' } })
  type(current, '1')
  await tick(2000)
  type(current, '2')
  await tick(3500)
  fail.PUT.push('offline')
  type(current, '시간 지난 뒤')
  await tick(3000)
  assert.equal(status(current), 'stopped')
  assert.ok((await leftoverDrafts(1, FILE)).some((d) => d.text === '시간 지난 뒤'))
})

test('다른 계정으로 바뀌면 멈추고 그 계정으로 보내지 않아요', async () => {
  type(current, '1번 회원의 글')
  login(2)
  assert.equal(status(current), 'stopped')
  await tick(10_000)
  assert.deepEqual(sent(), [])
})

test('이 PC 에 둘 자리가 없으면 알려요. 서버 저장은 그대로 돼요', async () => {
  full = true
  type(current, '1')
  await tick(1000)
  assert.equal(current.getState().draftFailed, true)
  await tick(1000)
  assert.equal(status(current), 'saved')
  assert.equal(current.getState().draftFailed, false)
})

test('돌아왔을 때 고친 것이 없으면 새 글을 주고, 그사이 고쳤으면 바꾸지 않아요', async () => {
  assert.equal(await current.checkRemote(), null)
  files.get(FILE).text = '저쪽 글'
  const newer = await current.checkRemote()
  assert.equal(newer.text, '저쪽 글')
  type(current, '그사이')
  assert.equal(current.rebase(newer), false)
  assert.equal(await current.checkRemote(), null)
  type(current, '처음')
  await tick(2000)
  assert.equal(current.rebase(newer), true)
  type(current, '이어서')
  await tick(2000)
  assert.equal(files.get(FILE).text, '이어서')
})

test('옛 버전으로 되돌리면 새 버전으로 저장하고, 이어서 쓸 수 있어요', async () => {
  files.get(FILE).text = '그사이 저쪽 글' // 그 글도 버전 기록에 남아서 물어보지 않아요
  await current.restore('옛 글')
  assert.deepEqual(puts, [{ url: puts[0].url, text: '옛 글', baseHash: hashOf('그사이 저쪽 글'), newVersion: true }])
  assert.equal(status(current), 'saved')
  type(current, '옛 글에 더')
  await tick(2000)
  assert.equal(files.get(FILE).text, '옛 글에 더')
})

test('되돌리지 못하면 그대로 두고, 저장 안 된 글이 있으면 되돌리지 않아요', async () => {
  fail.PUT.push('lost') // 되돌려졌는데 답만 못 받음
  await assert.rejects(current.restore('옛 글'))
  assert.equal(status(current), 'saved')
  type(current, '이어 쓴 글')
  await assert.rejects(current.restore('옛 글'))
  await tick(2000)
  assert.equal(status(current), 'saved')
  assert.equal(files.get(FILE).text, '이어 쓴 글')
})

test('휴지통에서 되돌린 다음 이어서 저장해요', async () => {
  fail.PUT.push([409, 'DOC_TRASHED'])
  type(current, '쓰던 글')
  await tick(2000)
  assert.equal(status(current), 'blocked')
  await current.resume()
  assert.equal(status(current), 'saved')
  assert.equal(files.get(FILE).text, '쓰던 글')
})

test('제목을 바꾸면 남은 글도 새 이름이에요', async () => {
  current.rename('새 이름.md')
  type(current, '글')
  assert.equal(current.keepDraft(), true)
  assert.equal((await leftoverDrafts(1, FILE)).length, 0) // 쓰고 있는 글은 안 나와요
  assert.ok([...store.values()].some((v) => v.includes('새 이름.md')))
})

test('남은 글을 새 문서로 저장하고 지워요. 본문만 실패했으면 다시 눌러도 새 문서가 하나예요', async () => {
  writeDraft(newDraftKey(1, 9), { fileId: 9, teamId: 1, folderId: 3, name: '없어진 글.md', rev: 1, baseHash: '#', text: '남은 글', at: now })
  const [draft] = await leftoverDrafts(1, 9)
  fail.PUT.push([500, 'X'])
  await assert.rejects(saveDraftAsNew(draft))
  assert.ok(readDraft(draft.key))
  const made = await saveDraftAsNew(draft)
  assert.equal(files.get(made.fileId).text, '남은 글')
  assert.equal(files.get(made.fileId).name, '없어진 글.md')
  assert.equal(files.size, 2)
  assert.equal(readDraft(draft.key), null)
})

test('로그아웃 전에 쓰고 있는 문서를 바로 저장해요', async () => {
  type(current, '막 쓴 글')
  await flushDocs()
  assert.equal(files.get(FILE).text, '막 쓴 글')
  assert.equal(hasDrafts(1), false)
})

test('다른 탭에서 로그인이 만료돼도 막 쓴 글이 남고, 다른 탭에서 직접 로그아웃하면 안 남겨요', async () => {
  type(current, '만료 직전')
  otherTab('expired')
  assert.equal(status(current), 'stopped')
  assert.equal((await leftoverDrafts(1, FILE))[0].text, '만료 직전')

  store.clear()
  login(1)
  current = open()
  type(current, '로그아웃 직전')
  otherTab('logout')
  assert.equal(status(current), 'stopped')
  assert.equal(hasDrafts(1), false)
})

test('딱 맞게 쓸 수 없는 글도 떠날 때 글자를 남겨요', async () => {
  current.change(() => { throw Object.assign(new Error('x'), { code: 'DOC_UNSAFE', text: '모양만 조금 다른 글' }) })
  await tick(2000)
  assert.equal(status(current), 'blocked')
  current.leave()
  await settle()
  assert.deepEqual(sent(), []) // 서버에는 보내지 않아요
  assert.equal((await leftoverDrafts(1, FILE))[0].text, '모양만 조금 다른 글')
})

test('만들어 둔 (내 글) 문서를 다른 창에서 고쳤으면 덮지 않고 또 만들어요', async () => {
  await conflicted()
  fail.PUT.push('offline')
  await assert.rejects(current.takeTheirs())
  const [first] = [...files.keys()].filter((id) => id !== FILE)
  files.get(first).text = '다른 창에서 쓴 글'
  const { mine } = await current.takeTheirs()
  assert.equal(files.get(first).text, '다른 창에서 쓴 글')
  assert.notEqual(mine.fileId, first)
  assert.equal(files.get(mine.fileId).text, '내 글 더')
})

test('긴 제목의 문서도 내 글을 새 문서로 남겨요', async () => {
  current.rename(`${'가'.repeat(250)}.md`)
  await conflicted()
  const { mine } = await current.takeTheirs()
  assert.equal(files.get(mine.fileId).name.length, 250 + '.md'.length)
})

test('충돌을 푸는 중에 떠났다 돌아오면 끝날 때까지 기다려요', async () => {
  await conflicted()
  let answer
  fail.PUT.push(() => new Promise((resolve) => { answer = resolve }))
  const done = current.resolveMine()
  await settle()
  let opened = false
  const back = settleDoc(FILE).then(() => { opened = true })
  await settle()
  assert.equal(opened, false)
  answer()
  await Promise.all([done, back])
  assert.equal(files.get(FILE).text, '내 글 더')
  assert.equal(hasDrafts(1), false)
})

test('다른 곳에서 폴더나 이름만 바꾸면 글은 그대로 두고 알려 줘요', async () => {
  assert.equal(await current.checkRemote(), null)
  Object.assign(files.get(FILE), { name: '새 이름.md', folderId: 9 })
  assert.equal(current.rebase(await current.checkRemote()), 'moved')
  assert.equal(await current.checkRemote(), null)
  type(current, '쓴 글')
  logout({ expired: true })
  const [left] = await leftoverDrafts(1, FILE)
  assert.deepEqual([left.name, left.folderId], ['새 이름.md', 9])
})

test('맨 위에서 쓴 글은 맨 위에 다시 만들어요', async () => {
  await saveDraftAsNew({ key: newDraftKey(1, 8), teamId: 1, folderId: null, name: '글.md', text: '글' })
  assert.deepEqual(posts, [{ toRoot: true, name: '글' }])
})

test('목록에서 저장해도 다시 보내고 옮긴 폴더에 남은 글을 둬요', async () => {
  fail.PUT.push('offline')
  type(current, '못 보낸 글')
  assert.equal(await flushDoc(FILE), true)
  assert.equal(status(current), 'retrying')
  docMoved(FILE, { name: '옮김.md', folderId: 10 })
  current.stop()
  const [left] = await leftoverDrafts(1, FILE)
  assert.deepEqual([left.name, left.folderId, left.text], ['옮김.md', 10, '못 보낸 글'])
  assert.equal(await flushDoc(FILE), false)
})

test('떠난 문서도 저장을 다시 시도해요', async () => {
  fail.PUT.push('offline', 'offline')
  type(current, '떠난 글')
  await current.leave()
  assert.equal(await flushDoc(FILE), true)
  await tick(5500)
  assert.equal(files.get(FILE).text, '떠난 글')
  assert.equal(status(current), 'stopped')
})
