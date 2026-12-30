import assert from 'node:assert/strict'
import { test } from 'node:test'
import { rememberTravelTeams, teamMessage } from './teamWording.js'

test('여행 팀의 오류 문구만 리더로 바꿔요', () => {
  rememberTravelTeams([{ id: 1, template: 'TRAVEL' }, { id: 12, template: 'DEV' }])
  const text = '팀장만 할 수 있어요'
  assert.equal(teamMessage(text, '/api/teams/1/menus', '/me'), '리더만 할 수 있어요')
  assert.equal(teamMessage(text, '/api/teams/12/menus', '/teams/1/chat'), text)
  // 요청 주소에 팀이 없으면 보고 있는 화면의 팀
  assert.equal(teamMessage(text, '/api/rooms/5', '/teams/1/chat'), '리더만 할 수 있어요')
  assert.equal(teamMessage(text, '/api/rooms/5', '/m/t/1/chat'), '리더만 할 수 있어요')
  assert.equal(teamMessage(text, '/api/rooms/5', '/teams/12/chat'), text)
  assert.equal(teamMessage(text, '/api/users/me', '/me'), text)
  rememberTravelTeams(null)
  assert.equal(teamMessage(text, '/api/teams/1/menus', '/teams/1/chat'), text)
})
