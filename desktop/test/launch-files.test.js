// "AI로 바로 시작"의 Electron 을 모르는 부분. 라이브러리 설치 없이 node --test 로 돌아요 (리눅스 CI 포함)
const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const f = require('../src/launch-files')

const start = { kind: 'START', name: '시작하기.md', text: '# 시작', caution: false }
const setup = (name, extra) => ({ kind: 'SETUP', name, text: 'x', caution: false, ...extra })
const bundle = (patch) => ({
  recipeId: 13, title: '궤도 점프', folderName: '궤도 점프', url: 'https://evil.example/', files: [start],
  skippedSetups: [], skippedPrompts: 0, ...patch,
})
const check = (files) => f.checkBundle(bundle({ files }), 13)
const paths = (files) => check(files)?.files.map((x) => x.path)

test('묶음: 설정은 설정/ 아래에 .txt 로', () => {
  assert.deepEqual(paths([start, { ...start, kind: 'PROMPTS', name: '프롬프트.md' }, setup('CLAUDE.md'), setup('.mcp.json')]),
    ['시작하기.md', '프롬프트.md', '설정/CLAUDE.md.txt', '설정/.mcp.json.txt'])
})

test('묶음: 서버가 만들 수 있는 이름은 모두 통과해요', () => {
  const long = `${'가'.repeat(96)} (30).md`
  const names = ['a..b.md', '.cursorrules.md', 'review-SKILL.md', '…-SKILL.md', '설정 3.md', '🚀 (2).json', 'a\u00a0b.toml', long]
  assert.equal(check([start, ...names.map((n) => setup(n))]).files.length, names.length + 1)
})

test('묶음: 예약 이름은 앞에 _, 겹치면 번호', () => {
  assert.deepEqual(paths([start, setup('CON.md'), setup('_CON.md'), setup('com1 .x.md')]),
    ['시작하기.md', '설정/_CON.md.txt', '설정/_CON (2).md.txt', '설정/_com1 .x.md.txt'])
})

test('묶음: 방향을 뒤집거나 줄을 바꾸는 글자는 _ (이모지를 잇는 글자는 그대로)', () => {
  for (const code of [0x200e, 0x200f, 0x061c, 0x202a, 0x202e, 0x2066, 0x2069, 0x85, 0x2028, 0x2029]) {
    const c = String.fromCodePoint(code)
    assert.equal(check([start, setup(`a${c}b.md`)]).files[1].name, 'a_b.md', code.toString(16))
  }
  assert.equal(check([start, setup('👩\u200d💻.md')]).files[1].name, '👩\u200d💻.md')
  // _ 로 바꾼 뒤 겹치면 번호
  assert.deepEqual(paths([start, setup('a\u202eb.md'), setup('a_b.md')]), ['시작하기.md', '설정/a_b.md.txt', '설정/a_b (2).md.txt'])
})

test('묶음: 하나라도 어긋나면 전부 거절', () => {
  for (const name of ['', '.', '..', '../a', 'a/b', 'a\\b', 'C:a', 'a*', 'a?', 'a"', 'a<', 'a>', 'a|', 'a\u0000', 'a\n', 'a.', 'a ', 'a'.repeat(121)]) {
    assert.equal(check([start, setup(name)]), null, JSON.stringify(name))
  }
  assert.ok(check([start, setup('🚀'.repeat(120))]), '글자 수는 이모지도 하나')
  assert.equal(check([start, setup('a.md'), setup('A.md')]), null, '대소문자만 다른 겹침')
  assert.equal(check([]), null)
  assert.equal(check([setup('a.md')]), null, 'START 없음')
  assert.equal(check([start, { ...start }]), null, 'START 둘')
  assert.equal(check([{ ...start, name: '다른.md' }]), null)
  assert.equal(check([start, { ...start, kind: 'PROMPTS', name: '다른.md' }]), null)
  assert.equal(check([start, setup('a', { kind: 'OTHER' })]), null)
  assert.equal(check([start, setup('a', { kind: 'toString' })]), null)
  assert.equal(check([start, setup('.mcp.json', { kind: ['SETUP'] })]), null)
  assert.equal(check([{ ...start, kind: ['START'] }]), null)
  assert.equal(check([start, setup('a', { text: 1 })]), null)
  assert.equal(check([start, setup('a', { caution: 'true' })]), null)
  assert.equal(check([start, ...Array.from({ length: 32 }, (_, i) => setup(`${i}.md`))]), null, '33개')
  assert.ok(check([start, ...Array.from({ length: 31 }, (_, i) => setup(`${i}.md`))]), '32개')
  assert.equal(check([start, setup('a.md', { text: '가'.repeat(3 * 1024 * 1024) })]), null, '8MB 넘음')
  assert.equal(f.checkBundle(bundle(), 14), null, '번호 다름')
  assert.equal(f.checkBundle(bundle({ skippedSetups: Array(31).fill({}) }), 13), null)
  assert.equal(f.checkBundle(bundle({ skippedPrompts: -1 }), 13), null)
  assert.equal(f.checkBundle(bundle({ skippedPrompts: 1.5 }), 13), null)
  assert.equal(f.checkBundle(undefined, 13), null)
})

test('폴더 이름', () => {
  const name = (raw) => f.safeFolderName(raw, 7)
  assert.equal(name('궤도 점프 (exe)'), '궤도 점프 (exe)')
  assert.equal(name('  ../a:b\u202ec. '), '.._a_b_c')
  assert.equal(name('가'.repeat(70)), '가'.repeat(60))
  assert.equal(name(`${'a'.repeat(59)}.b`), 'a'.repeat(59), '60자째가 점이면 자른 뒤에 떼요')
  assert.equal(name(`${'a'.repeat(59)}🚀b`), `${'a'.repeat(59)}🚀`, '이모지를 반으로 자르지 않아요')
  assert.equal(name('...'), '설계도 7')
  assert.equal(name(''), '설계도 7')
  assert.equal(name('CON'), '_CON')
  assert.equal(name('nul.게임'), '_nul.게임')
})

const temp = (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-launch-'))
  t.after(() => fs.rmSync(dir, { recursive: true, force: true })) // 시험이 만든 임시 폴더만
  return dir
}

test('겹치는 폴더는 (2) … (99)', (t) => {
  const dir = temp(t)
  assert.equal(f.freeFolder(dir, 'a'), path.join(dir, 'a'))
  fs.mkdirSync(path.join(dir, 'a'))
  assert.equal(f.freeFolder(dir, 'a'), path.join(dir, 'a (2)'))
  for (let i = 2; i <= 99; i++) fs.writeFileSync(path.join(dir, `a (${i})`), '')
  assert.equal(f.freeFolder(dir, 'a'), null)
})

test('쓰기: 정상 · 설정이 없으면 설정 폴더도 없음', (t) => {
  const dir = temp(t)
  f.writeProject(path.join(dir, 'a'), check([start, setup('b.md')]).files)
  assert.equal(fs.readFileSync(path.join(dir, 'a', '시작하기.md'), 'utf8'), '# 시작')
  assert.equal(fs.readFileSync(path.join(dir, 'a', '설정', 'b.md.txt'), 'utf8'), 'x')
  f.writeProject(path.join(dir, 'b'), check([start]).files)
  assert.deepEqual(fs.readdirSync(path.join(dir, 'b')), ['시작하기.md'])
})

test('쓰기: 이미 있는 폴더는 건드리지 않아요', (t) => {
  const dir = temp(t)
  fs.writeFileSync(path.join(dir, '시작하기.md'), '원래 글')
  assert.throws(() => f.writeProject(dir, check([start]).files), { code: 'EEXIST' })
  assert.equal(fs.readFileSync(path.join(dir, '시작하기.md'), 'utf8'), '원래 글')
})

test('쓰기: 중간에 실패하면 이번에 만든 것만 지워요', (t) => {
  const dir = temp(t)
  const root = path.join(dir, 'a')
  const one = { path: '시작하기.md', text: '1' }
  assert.throws(() => f.writeProject(root, [one, { path: '설정/b.txt', text: '2' }, one]))
  assert.equal(fs.existsSync(root), false)
  assert.throws(() => f.writeProject(root, [{ path: '../밖.md', text: '1' }]), /outside/)
  assert.deepEqual(fs.readdirSync(dir), [])
})

test('쓰기: 다른 것이 들어 있으면 폴더를 남겨요', (t) => {
  const root = path.join(temp(t), 'a')
  const other = {
    path: 'b.md',
    get text() {
      fs.writeFileSync(path.join(root, '남의 것'), 'y')
      throw new Error('실패')
    },
  }
  assert.throws(() => f.writeProject(root, [{ path: 'a.md', text: '1' }, other]), /실패/)
  assert.deepEqual(fs.readdirSync(root), ['남의 것'])
})

test('확인창 글', () => {
  const many = check([start, ...Array.from({ length: 11 }, (_, i) => setup(`${i}-${'긴'.repeat(50)}.md`, { caution: i < 2 }))])
  const text = f.confirmDetail(many, { url: 'https://o.example/community/blueprint/13', folder: 'C:\\문서\\궤도 점프', program: 'Codex' })
  assert.match(text, /^「궤도 점프」 \(설계도 13번\)\nhttps:\/\/o\.example\/community\/blueprint\/13\n다른 사람이 올린 자료예요\n/)
  assert.match(text, /만들 폴더: C:\\문서\\궤도 점프\n실행할 프로그램: Codex\n/)
  assert.match(text, /"주의" 파일 2개 · 못 넣은 설정 0개 · 못 넣은 프롬프트 0개/)
  assert.match(text, /\n외 2개$/)
  assert.doesNotMatch(text, /evil/)
  const listed = text.split('만들 파일:\n')[1].split('\n').slice(0, -1)
  assert.equal(listed.length, 10)
  assert.ok(listed.every((line) => [...line].length <= 40))
})

test('받기: 200 · 404 · 그 밖 · 너무 큼 · 시간 초과', async () => {
  const reply = (status, ...chunks) => async (_url, options) => {
    assert.deepEqual([options.redirect, options.credentials, options.cache], ['error', 'omit', 'no-store'])
    return { ok: status === 200, status, body: (async function* () { for (const c of chunks) yield Buffer.from(c) })() }
  }
  const get = (fetch, options) => f.fetchBundle(fetch, 'u', options)
  assert.deepEqual(await get(reply(200, '{"success":true,', '"data":{"a":1}}')), { data: { a: 1 } })
  assert.deepEqual(await get(reply(404)), { reason: 'NOT_FOUND' })
  assert.deepEqual(await get(reply(429)), { reason: 'NETWORK' })
  assert.deepEqual(await get(reply(503)), { reason: 'NETWORK' })
  assert.deepEqual(await get(reply(200, '<html>')), { reason: 'NETWORK' })
  assert.deepEqual(await get(reply(200, '{"success":false}')), { reason: 'NETWORK' })
  assert.deepEqual(await get(reply(200, 'x'.repeat(11)), { maxBytes: 10 }), { reason: 'NETWORK' })
  const never = (_url, { signal }) => new Promise((_, reject) => signal.addEventListener('abort', () => reject(new Error('aborted'))))
  assert.deepEqual(await get(never, { timeoutMs: 10 }), { reason: 'NETWORK' })
})

test('설계도 화면 확인', () => {
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/13', 13), true)
  assert.equal(f.fromRecipePage('https://o.example/community/r/13/#cm-sec-results', 13), true)
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/14', 13), false)
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/13/edit', 13), false)
  assert.equal(f.fromRecipePage('https://o.example/teams/13', 13), false)
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/13', '13'), false)
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/0', 0), false)
  assert.equal(f.fromRecipePage('https://o.example/community/blueprint/9999999999999999', 9999999999999999), false)
})

test('시작을 부를 수 있는 화면', () => {
  const can = (url, main, recipeId = 13) => f.canStart({ url: `https://o.example${url}`, recipeId, main })
  assert.equal(can('/teams/1/cloud', true), true)
  assert.equal(can('/teams/27/cloud/?folder=5', true), true)
  for (const url of ['/teams/1/board', '/teams/1/cloud/x', '/teams/0/cloud', '/app', '/market?p=/teams/1/cloud']) {
    assert.equal(can(url, true), false)
  }
  assert.equal(can('/teams/1/cloud', false), false) // 커뮤니티 창이 클라우드 주소로 가도 메인 창이 아니에요
  assert.equal(can('/community/blueprint/13', false), true)
  assert.equal(can('/community/r/13', false), true)
  assert.equal(can('/community/blueprint/14', false), false)
  for (const id of [0, -1, 1.5, '13', null, undefined, 9999999999999999]) {
    assert.equal(f.canStart({ url: 'https://o.example/teams/1/cloud', recipeId: id, main: true }), false)
  }
})

test('첫 문장에는 명령줄에서 뜻이 있는 글자가 없어요', () => {
  assert.doesNotMatch(f.FIRST_PROMPT, /["&|<>^%$!();`\r\n]/)
  assert.doesNotMatch(f.FIRST_PROMPT, /^-/)
})

test('AI 도구 켜는 명령', () => {
  const shell = 'C:\\Windows\\powershell.exe'
  assert.deepEqual(f.toolCommand('C:\\a\\claude.exe', shell, ['안녕']), { file: 'C:\\a\\claude.exe', args: ['안녕'] })
  assert.deepEqual(f.toolCommand('C:\\a\\claude.exe', shell, []), { file: 'C:\\a\\claude.exe', args: [] })
  assert.deepEqual(f.toolCommand("C:\\O'B\\claude.cmd", shell, ["it's", '-i']),
    { file: shell, args: ['-NoLogo', '-NoProfile', '-Command', "& 'C:\\O''B\\claude.cmd' 'it''s' '-i'"] })
  assert.equal(f.toolCommand('C:\\claude.cmd', shell).args.at(-1), "& 'C:\\claude.cmd'")
})

test('고르기만 한 것은 입력이 아니에요', () => {
  for (const data of ['\r', '\x1b', '\x1b[A', '\x1b[B', '\x1bOA', '1', '2', '\t', '\x03', '\x7f', '\x1b[?1;2c', '\x1b[12;40R', '\x1b[I']) {
    assert.equal(f.isTextInput(data), false, JSON.stringify(data))
  }
  for (const data of ['a', '안', '/help', '12', '\x1b[200~붙인 글\x1b[201~']) {
    assert.equal(f.isTextInput(data), true, JSON.stringify(data))
  }
})

test('첫 문장 되돌리기: 0 이 아닌 코드로 끝났고 입력하기 전일 때만', () => {
  assert.equal(f.keepsPrompt({ prompt: 'p', typed: false, exitCode: 1 }), true)
  assert.equal(f.keepsPrompt({ prompt: 'p', typed: false, exitCode: 0 }), false)
  assert.equal(f.keepsPrompt({ prompt: 'p', typed: true, exitCode: 1 }), false)
  assert.equal(f.keepsPrompt({ prompt: null, typed: false, exitCode: 1 }), false)
  // 거절해도 0 으로 끝나는 도구는 코드를 안 봐요
  assert.equal(f.keepsPrompt({ prompt: 'p', typed: false, exitCode: 0, quitsWithZero: true }), true)
  assert.equal(f.keepsPrompt({ prompt: 'p', typed: true, exitCode: 0, quitsWithZero: true }), false)
})
