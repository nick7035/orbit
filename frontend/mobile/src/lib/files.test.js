import test from 'node:test'
import assert from 'node:assert/strict'
import { uniqueName, photoSize, photoName, joinUrl, createdTeam, folderPath, pagesToDraw, canvasSize, filesUrl } from './files.js'

test('겹치는 이름은 확장자 앞의 빈 번호를 써요', () => {
  const files = ['a.b.jpg', 'a.b (2).jpg', 'a.b (4).jpg'].map(name => ({ name }))
  assert.equal(uniqueName(' a.b.jpg ', files), 'a.b (3).jpg')
  assert.equal(uniqueName('a.b.jpg', []), 'a.b.jpg')
  assert.equal(uniqueName('.env', [{ name: '.env' }]), '.env (2)')
  assert.equal(uniqueName('경로/이름', [{ name: '이름' }]), '이름 (2)')
  assert.throws(() => uniqueName('..', []))
})

test('긴 이름도 서버의 255자 제한을 지켜요', () => {
  const name = '가'.repeat(251) + '.jpg'
  assert.equal(uniqueName(name, [{ name }]), '가'.repeat(247) + ' (2).jpg')
})

test('긴 쪽만 기준으로 사진을 줄이고 작은 사진은 그대로 둬요', () => {
  assert.deepEqual(photoSize(6000, 3000), [2560, 1280])
  assert.deepEqual(photoSize(3000, 4000), [1920, 2560])
  assert.deepEqual(photoSize(42, 80), [42, 80])
  assert.deepEqual(photoSize(1, 20000), [1, 2560])
  assert.throws(() => photoSize(0, 1))
})

test('사진 이름은 휴대폰 시각과 결과 형식을 써요', () => {
  const date = new Date(2026, 0, 3, 5, 6, 9)
  for (const [type, ext] of [['jpeg', 'jpg'], ['png', 'png'], ['gif', 'gif']]) {
    assert.equal(photoName(date, 'image/' + type), '사진_20260103_050609.' + ext)
  }
})

test('같은 출처의 가입 QR만 열어요', () => {
  const origin = 'https://orbit.test'
  const url = origin + '/join/qr#sample'
  assert.equal(joinUrl(url, origin), url)
  assert.equal(joinUrl(origin + '/join/team', origin), origin + '/join/team')
  for (const bad of ['//orbit.test/join/a', '/\\orbit.test/join/a', '/join/a', origin + '/joinx/a',
    origin + '/join/../other', origin + ':8080/join/a', origin + '.other/join/a',
    'https://other@orbit.test/join/a', 'http://orbit.test/join/a', 'javascript:foo', 'https://[']) {
    assert.equal(joinUrl(bad, origin), null)
  }
})

test('보낸 이름과 종류가 맞는 새 팀이 하나일 때만 찾아요', () => {
  const old = { id: 1, name: '같음', template: 'SOLO', myRole: 'LEADER', personal: false }
  const added = { ...old, id: 2 }
  assert.equal(createdTeam([old], [added, old], ' 같음 ', 'SOLO'), added)
  assert.equal(createdTeam([old], [old], '같음', 'SOLO'), null)
  assert.equal(createdTeam([], [added, old], '같음', 'SOLO'), null)
})

test('다른 팀만 늘면 고르지 않고 함께 늘면 내가 만든 팀을 골라요', () => {
  const mine = { id: 1, name: '새 팀', template: 'SOLO', myRole: 'LEADER', personal: false }
  for (const change of [{ name: '다른 팀' }, { template: 'TRAVEL' }, { myRole: 'MEMBER' }, { personal: true }]) {
    const other = { ...mine, id: 2, ...change }
    assert.equal(createdTeam([], [other], mine.name, mine.template), null)
    assert.equal(createdTeam([], [other, mine], mine.name, mine.template), mine)
  }
})

test('폴더 경로는 위에서부터 쌓고 끊기거나 반복되면 멈춰요', () => {
  const folders = [{ id: 4, parentId: 7 }, { id: 7, parentId: null }]
  assert.deepEqual(folderPath(folders, 4), [folders[1], folders[0]])
  assert.deepEqual(folderPath(folders, null), [])
  assert.equal(folderPath(folders, 9), null)
  folders[1].parentId = 4
  assert.equal(folderPath(folders, 4), null)
  assert.equal(filesUrl(2, null), '/api/teams/2/files')
  assert.equal(filesUrl(2, 7), '/api/teams/2/files?folderId=7')
})

test('보이는 PDF 쪽과 앞뒤 한 쪽만 골라요', () => {
  assert.deepEqual(pagesToDraw([1], 1), [1])
  assert.deepEqual(pagesToDraw([1, 2, 7], 7), [1, 2, 3, 6, 7])
  assert.deepEqual(pagesToDraw([], 30), [])
  assert.deepEqual(pagesToDraw([6, 5], 30), [4, 5, 6, 7])
})

test('PDF 한 쪽은 2배와 1600만 화소를 넘지 않아요', () => {
  assert.deepEqual(canvasSize(300, 400, 3), [600, 800])
  assert.deepEqual(canvasSize(4000, 4000, 2), [4000, 4000])
  const [w, h] = canvasSize(600, 50000, 2)
  assert.ok(w * h <= 16000000 && w > 0 && h > 0)
})
