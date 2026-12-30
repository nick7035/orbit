import test from 'node:test'
import assert from 'node:assert/strict'
import { isCodeLink, shownLinks } from './workLinks.js'

test('GitHub 저장소는 코드 링크로 보고, 완성된 사이트는 그대로 둬요', () => {
  for (const url of ['https://github.com/a/b', 'github.com/a/b', 'https://www.GitHub.com/a', 'https://gist.github.com/x']) assert.equal(isCodeLink(url), true, url)
  for (const url of ['https://a.github.io/cafe', 'https://notgithub.com', 'https://figma.com/x', '', null, 'http://']) assert.equal(isCodeLink(url), false, String(url))
  assert.deepEqual(shownLinks([{ url: 'https://github.com/a/b' }, { url: 'https://cafe.kr' }]), [{ url: 'https://cafe.kr' }])
  assert.deepEqual(shownLinks(undefined), [])
})
