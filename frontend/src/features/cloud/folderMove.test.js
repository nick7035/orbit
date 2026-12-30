import { test } from 'node:test'
import assert from 'node:assert/strict'
import { canDrop, dragZone, isDesignFolder, isInside } from './folderMove.js'

const folders = [
  { id: 1, parentId: null, name: '기획' },
  { id: 2, parentId: 1, name: '회의' },
  { id: 3, parentId: 2, name: '기록' },
  { id: 4, parentId: null, name: 'Launchpad 설계도' },
  { id: 5, parentId: 4, name: '앱' },
  { id: 6, parentId: 5, name: '깊은 곳' },
  { id: 7, parentId: null, name: '보관' },
]
const byId = new Map(folders.map((f) => [f.id, f]))
const folder = (id) => byId.get(id)

test('설계도 폴더는 맨 위 설계도 폴더와 그 바로 아래예요', () => {
  assert.deepEqual(folders.filter((f) => isDesignFolder(f, byId)).map((f) => f.id), [4, 5])
})

test('자기 자신과 자기 아래를 알아봐요', () => {
  assert.ok(isInside(3, 1, byId))
  assert.ok(isInside(1, 1, byId))
  assert.ok(!isInside(1, 3, byId))
  assert.ok(!isInside(null, 1, byId))
})

test('폴더는 자기 안 · 지금 있는 곳 · 설계도 폴더 안에 못 놓아요', () => {
  const move = (ids, target) => canDrop(target, [], ids.map(folder), byId)
  assert.ok(move([2], 7))
  assert.ok(move([2], null))
  assert.ok(!move([1], 1))
  assert.ok(!move([1], 3))
  assert.ok(!move([2], 1))
  assert.ok(!move([1], null))
  assert.ok(!move([7], 4))
  assert.ok(move([7], 6))
})

test('파일은 설계도 폴더에도 놓고, 지금 있는 곳에는 못 놓아요', () => {
  const file = { id: 9, folderId: 1 }
  assert.ok(canDrop(4, [file], [], byId))
  assert.ok(!canDrop(1, [file], [], byId))
  // 함께 고른 것 중 하나라도 옮길 것이 있으면 놓을 수 있어요
  assert.ok(canDrop(1, [file], [folder(7)], byId))
  assert.ok(!canDrop(4, [file], [folder(7)], byId))
})

/** closest · matches 만 흉내 낸 요소. tags 는 안쪽부터 */
const el = (...chain) => {
  const node = (i) => ({
    matches: (selector) => selector.split(', ').some((one) => chain[i].includes(one)),
    closest: (selector) => {
      for (let j = i; j < chain.length; j++) if (node(j).matches(selector)) return node(j)
      return null
    },
  })
  return node(0)
}
const NAME = '.file-name > :not(.file-where)'

test('목록의 줄은 이름을 끌면 옮기기, 나머지는 고르기예요', () => {
  const row = ['tr', '[data-pick]']
  assert.equal(dragZone(el(['span', NAME], ['button', '.file-name'], row)), 'move')
  assert.equal(dragZone(el(['td'], row)), 'select')
  assert.equal(dragZone(el(['button', '.file-name'], row)), 'select')
  assert.equal(dragZone(el(['td'], ['tr', '[data-pick]', '[data-picked]'])), 'move')
  assert.equal(dragZone(el(['ul'])), 'select')
})

test('아이콘 칸 · 폴더 칸은 옮기기, 그 안의 버튼 · 체크는 둘 다 아니에요', () => {
  const tile = ['li', '[data-pick]', '.cl-a-gitem']
  assert.equal(dragZone(el(['span'], ['button', '.cl-a-gopen'], tile)), 'move')
  assert.equal(dragZone(el(['input'], tile)), 'none')
  const box = ['li', '[data-pick]', '.cl-a-folder']
  assert.equal(dragZone(el(['button', '.cl-a-folder-open'], box)), 'move')
  assert.equal(dragZone(el(['button', '.icon-btn'], box)), 'none')
})
