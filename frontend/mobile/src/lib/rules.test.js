import test from 'node:test'
import assert from 'node:assert/strict'
import { isMobilePath, isOutsideApp } from '../../../src/paths.js'
import {
  actionError, addMention, advanceReads, afterReconnect, broadcast, chooseTeam, dueLabel, dueState, dueText, feedbackOf, finalLabel, follows, freshAlerts, homeSummary,
  lastLine, latest, mergeMessages, messageProgress, movePicks, otherAccount, preview, pushPath, roomEvent, safeLink, showsTime, splitMentions, submissionOf, taskActions, tasksFor, textLinks,
  unreadCount, whenLabel,
} from './rules.js'

test('휴대폰 경계와 페이지 이동', () => {
  for (const p of ['/m', '/m/t/1/chat', '/m?x', '/m#x']) {
    assert.ok(isMobilePath(p))
    assert.ok(isOutsideApp(p))
  }
  for (const p of ['/me', '/market', '/messages', '/mobile', '/M']) assert.equal(isMobilePath(p), false)
})

test('보관한 팀은 자동으로 고르지 않아요', () => {
  const teams = [{ id: 1, archivedAt: '어제' }, { id: 2 }, { id: 3 }]
  assert.equal(chooseTeam(teams, '3').id, 3)
  assert.equal(chooseTeam(teams, 1).id, 2)
  assert.equal(chooseTeam(teams.slice(0, 1), 1), null)
  assert.equal(chooseTeam([], 1), null)
})

test('할 일 마감은 가까울수록 눈에 띄어요', () => {
  const today = '2026-12-24' // 목요일
  assert.deepEqual(dueState(null, today), { text: '', tone: '' })
  assert.deepEqual(dueState('2026-12-22', today), { text: '2일 지남', tone: 'bad' })
  assert.deepEqual(dueState('2026-12-24', today), { text: '오늘', tone: 'bad' })
  assert.deepEqual(dueState('2026-12-25', today), { text: '내일', tone: 'warn' })
  assert.deepEqual(dueState('2026-12-26', today), { text: '모레', tone: 'warn' })
  assert.deepEqual(dueState('2026-12-27', today), { text: '일요일', tone: '' })
  assert.deepEqual(dueState('2026-12-30', today), { text: '수요일', tone: '' })
  assert.deepEqual(dueState('2026-12-31', today), { text: '12월 31일', tone: '' })
  assert.deepEqual(dueState('2027-01-02', today), { text: '2027년 1월 2일', tone: '' })
})

test('낸 일과 끝난 일의 마감은 재촉하지 않아요', () => {
  const at = (stage, dueDate) => dueText({ stage, dueDate }, '2026-12-24')
  assert.deepEqual(at('TODO', null), { text: '', tone: '' })
  assert.deepEqual(at('IN_PROGRESS', '2026-12-22'), { text: '2일 지남', tone: 'bad' })
  assert.deepEqual(at('IN_PROGRESS', '2026-12-24'), { text: '오늘까지', tone: 'bad' })
  assert.deepEqual(at('REVIEW', '2026-12-22'), { text: '12월 22일까지', tone: '' })
  assert.deepEqual(at('DONE', '2026-12-22'), { text: '12월 22일까지', tone: '' })
})

for (const [name, task, me, expected] of [
  ['내 일', ['IN_PROGRESS', 1], {}, ['submit']],
  ['시작 전인 내 일', ['TODO', 1], {}, ['submit']],
  ['남의 일', ['IN_PROGRESS', 2], { canManage: true }, []],
  ['담당자 없는 일', ['TODO', null], {}, []],
  ['내가 낸 일', ['REVIEW', 1], {}, ['cancel-submit']],
  ['팀장이 낸 일', ['REVIEW', 1], { canManage: true }, ['cancel-submit']],
  ['혼자인 팀장이 낸 일', ['REVIEW', 1], { canManage: true, canSelfReview: true }, ['cancel-submit', 'review']],
  ['팀장이 보는 남의 제출', ['REVIEW', 2], { canManage: true }, ['review']],
  ['팀원이 보는 남의 제출', ['REVIEW', 2], {}, []],
  ['끝난 일', ['DONE', 1], { canManage: true, canSelfReview: true }, []],
  ['개인 공간', ['TODO', null], { personal: true, canManage: true }, ['complete']],
  ['개인 공간의 끝난 일', ['DONE', null], { personal: true, canManage: true }, []],
]) {
  test('할 일 단추: ' + name, () => {
    const [stage, assigneeId] = task
    assert.deepEqual(taskActions({ stage, assigneeId }, { userId: 1, ...me }), expected)
  })
}

test('돌려받은 이유는 다시 내기 전까지만, 제출한 내용은 마지막 것만 보여요', () => {
  const events = ['CREATED', 'SUBMITTED', 'REJECTED', 'SUBMITTED'].map((kind, id) => ({ kind, id }))
  const [doing, review, done] = ['IN_PROGRESS', 'REVIEW', 'DONE'].map(stage => ({ stage }))
  assert.equal(feedbackOf(doing, events.slice(0, 3)).id, 2)
  assert.equal(feedbackOf(review, events), null)
  assert.equal(feedbackOf(doing, [...events, { kind: 'CANCELED' }]), null)
  assert.equal(feedbackOf(doing, [...events, { kind: 'REOPENED', id: 9 }]).id, 9)
  assert.equal(feedbackOf(doing, undefined), null)
  assert.equal(submissionOf(review, events).id, 3)
  assert.equal(submissionOf(done, events).id, 3)
  assert.equal(submissionOf(doing, events), null)
  assert.equal(submissionOf(done, []), null)
})

test('새 알림은 보던 목록 위에 얹고, 사이가 비면 새로 시작해요', () => {
  const page = (ids, hasMore = true) => ({ items: ids.map(id => ({ id })), hasMore, nextBefore: ids.at(-1) ?? null })
  const ids = p => p.items.map(n => n.id)
  assert.deepEqual(ids(freshAlerts(null, page([9, 8]))), [9, 8])
  const merged = freshAlerts(page([8, 7, 6, 5]), page([9, 8]))
  assert.deepEqual([ids(merged), merged.nextBefore], [[9, 8, 7, 6, 5], 5])
  assert.deepEqual(ids(freshAlerts(page([5, 4, 3]), page([9, 8]))), [9, 8])
  assert.deepEqual(ids(freshAlerts(page([8, 7]), page([9], false))), [9])
  assert.deepEqual(ids(freshAlerts(page([8, 7]), page([], false))), [])
})

test('목록의 때는 오늘이면 시각, 아니면 날짜예요', () => {
  const now = '2026-12-24T01:00:00+09:00'
  assert.equal(whenLabel(null, now), '')
  assert.match(whenLabel('2026-12-24T00:10:00+09:00', now), /12:10/)
  assert.equal(whenLabel('2026-12-23T23:50:00+09:00', now), '어제')
  assert.equal(whenLabel('2026-12-21T10:00:00+09:00', now), '12월 21일')
  assert.equal(whenLabel('2025-12-24T10:00:00+09:00', now), '2025년 12월 24일')
})

test('이어 쓴 글은 5분 안의 같은 사람 글이에요', () => {
  const at = time => `2026-12-24T${time}+09:00`
  const m = (id, time, more) => ({ type: 'TEXT', sender: { id }, createdAt: at(time), ...more })
  assert.equal(follows(undefined, m(1, '10:00:00')), false)
  assert.equal(follows(m(1, '10:00:00'), m(1, '10:04:59')), true)
  assert.equal(follows(m(1, '10:00:00'), m(1, '10:05:00')), false)
  assert.equal(follows(m(1, '10:00:00'), m(2, '10:01:00')), false)
  assert.equal(follows(m(1, '10:00:00', { deleted: true }), m(1, '10:01:00')), false)
  assert.equal(follows(m(1, '10:00:00', { type: 'VOTE' }), m(1, '10:01:00')), false)
  // 알림은 보낸 사람이 없어요
  assert.equal(follows(m(null, '10:00:00', { type: 'SYSTEM', sender: null }), m(null, '10:01:00', { type: 'SYSTEM', sender: null })), false)
  assert.equal(follows({ createdAt: at('10:00:00') }, { createdAt: at('10:01:00') }), false)
  // 자정을 넘기면 날짜 줄이 끼어요
  assert.equal(follows(m(1, '23:59:00'), { ...m(1, '00:01:00'), createdAt: '2026-12-25T00:01:00+09:00' }), false)
  // 1:1 은 senderId 예요
  assert.equal(follows({ senderId: 3, createdAt: at('10:00:00') }, { senderId: 3, createdAt: at('10:01:00') }), true)

  assert.equal(showsTime(m(1, '10:00:00'), undefined), true)
  assert.equal(showsTime(m(1, '10:00:00'), m(1, '10:00:40')), false)
  assert.equal(showsTime(m(1, '10:00:00'), m(1, '10:01:00')), true)
  assert.equal(showsTime(m(1, '10:00:00'), m(2, '10:00:40')), true)
})

test('실제로 부른 사람만 @이름 으로 떼어 내요', () => {
  assert.deepEqual(splitMentions('@지우 봐요', []), [{ text: '@지우 봐요' }])
  assert.deepEqual(splitMentions('@지우 봐요 @민서', ['지우']), [{ text: '@지우', called: true }, { text: ' 봐요 @민서', called: false }])
  assert.deepEqual(splitMentions('안녕 @김지우', ['김', '김지우']), [{ text: '안녕 ', called: false }, { text: '@김지우', called: true }])
  assert.deepEqual(splitMentions('@A.B(1) 네', ['A.B(1)']), [{ text: '@A.B(1)', called: true }, { text: ' 네', called: false }])
  assert.deepEqual(splitMentions('@AxB', ['A.B']), [{ text: '@AxB', called: false }])
})

test('방 목록의 한 줄에는 쓴 사람이 붙어요', () => {
  assert.equal(lastLine(null, 1), '')
  assert.equal(lastLine({ sender: { id: 2, name: '민서' }, content: '네' }, 1), '민서: 네')
  assert.equal(lastLine({ sender: { id: 1, name: '하늘' }, content: '네' }, 1), '나: 네')
  assert.equal(lastLine({ sender: null, content: '주간 리포트' }, 1), '주간 리포트')
  assert.equal(lastLine({ sender: { id: 2, name: '민서' }, deleted: true }, 1), '지운 메시지')
})

test('홈 제목은 가장 급한 일을 말해요', () => {
  const today = '2026-12-24'
  const late = { stage: 'TODO', dueDate: '2026-12-20' }
  const now = { stage: 'IN_PROGRESS', dueDate: today }
  const later = { stage: 'TODO', dueDate: '2026-12-30' }
  const sent = { stage: 'REVIEW', dueDate: '2026-12-20' }
  assert.deepEqual(homeSummary([late, now, later, sent], today), { title: '오늘 끝낼 일 2개', late: 1 })
  assert.deepEqual(homeSummary([late, later], today), { title: '마감이 지난 일 1개', late: 0 })
  assert.deepEqual(homeSummary([later, { stage: 'TODO', dueDate: null }], today), { title: '남은 할 일 2개', late: 0 })
  assert.deepEqual(homeSummary([sent], today), { title: '맡은 일을 다 냈어요', late: 0 })
  assert.deepEqual(homeSummary([sent], today, true), { title: '마감이 지난 일 1개', late: 0 }) // 개인 공간은 검토가 없어요
  assert.deepEqual(homeSummary([], today), { title: '남은 할 일이 없어요', late: 0 })
})

test('최종 마감까지 남은 날', () => {
  const today = '2026-12-24'
  assert.equal(finalLabel(null, today), '')
  assert.equal(finalLabel('2027-01-02', today), '최종 마감까지 9일 남았어요')
  assert.equal(finalLabel(today, today), '오늘이 최종 마감이에요')
  assert.equal(finalLabel('2026-12-21', today), '최종 마감이 3일 지났어요')
  assert.equal(finalLabel('2027-01-02', today, true), '돌아오는 날까지 9일 남았어요')
  assert.equal(finalLabel(today, today, true), '오늘 돌아와요')
  assert.equal(finalLabel('2026-12-21', today, true), '')
})

const columns = [{ tasks: [
  { id: 1, assigneeId: 1, stage: 'REVIEW' },
  { id: 2, assigneeId: 2, stage: 'REVIEW' },
  { id: 3, assigneeId: 1, stage: 'DONE' },
  { id: 4, stage: 'TODO' },
  { id: 5, assigneeId: 1, stage: 'TODO', dueDate: '2026-05-02' },
  { id: 6, assigneeId: 1, stage: 'IN_PROGRESS', dueDate: '2026-05-01' },
] }]
for (const [name, flags, mine, review] of [
  ['팀원', {}, [6, 5, 1], []],
  ['관리자', { canManage: true }, [6, 5, 1], [2]],
  ['혼자인 팀장', { canManage: true, canSelfReview: true }, [6, 5, 1], [1, 2]],
  ['개인 공간', { personal: true, canManage: true }, [6, 5, 1, 2, 4], []],
]) test(name, () => {
  const tasks = tasksFor({ columns, me: { userId: 1, ...flags } })
  assert.deepEqual(tasks.mine.map(t => t.id), mine)
  assert.deepEqual(tasks.review.map(t => t.id), review)
})

test('같은 409라도 정원 안내는 그대로', () => {
  assert.deepEqual(actionError({ status: 409, code: 'TEAM_FULL', message: '정원' }), { stale: false, message: '정원' })
  for (const code of ['JOIN_REQUEST_ALREADY_REVIEWED', 'TASK_WRONG_STAGE']) {
    assert.deepEqual(actionError({ code }), { stale: true, message: '이미 처리됐어요' })
  }
})

test('제출 링크', () => {
  for (const url of ['/app', 'https://example.com', 'http://example.com']) assert.ok(safeLink(url))
  for (const url of ['//outside', '/\\outside', '/\t/outside', 'javascript:alert(1)', 'data:text/html,a']) assert.ok(!safeLink(url))
})

const page = Array.from({ length: 30 }, (_, i) => ({ id: i + 4 }))
test('저장한 개인 공간은 유지하고 처음에는 보관하지 않은 팀을 우선해요', () => {
  const personal = { id: 1, personal: true }
  const team = { id: 2 }
  const teams = [personal, { id: 3, archivedAt: '어제' }, team]
  assert.equal(chooseTeam(teams, null), team)
  assert.equal(chooseTeam(teams, 3), team)
  assert.equal(chooseTeam(teams, '1'), personal)
  assert.equal(chooseTeam(teams.slice(0, 2), null), personal)
})
test('올해 마감일은 연도를 빼요', () => {
  assert.equal(dueLabel('2026-12-26', '2026-12-23'), '12월 26일')
  assert.equal(dueLabel('2027-01-02', '2026-12-23'), '2027년 1월 2일')
  assert.equal(dueLabel(null, '2026-12-23'), '')
})
test('문장 부호는 주소에서 빼고 본문에는 남겨요', () => {
  assert.deepEqual(textLinks('여기 (https://example.org/m?t=3#방),\nhttp://example.com/a?!'), [
    '여기 (', { href: 'https://example.org/m?t=3#방' }, '),\n', { href: 'http://example.com/a' }, '?!',
  ])
  assert.deepEqual(textLinks('HTTPS://example.com…'), [{ href: 'HTTPS://example.com' }, '…'])
})
test('잘못된 주소와 다른 프로토콜은 글로만 남아요', () => {
  const text = 'javascript:alert(1) //other https:///host https://[bad http://'
  assert.deepEqual(textLinks(text), [text])
})
test('처음 연결도 다시 받고, 다시 연결할 때마다 한 번만 받아요', () => {
  let count = 0
  const status = afterReconnect(() => count++)
  for (const value of ['idle', 'connecting', 'connected', 'connected']) status(value)
  assert.equal(count, 1)
  for (const value of ['idle', 'connecting', 'connected', 'connected', 'reconnecting', 'connected']) status(value)
  assert.equal(count, 3)
})
test('등록할 때 이미 연결돼 있었으면 다시 받지 않아요', () => {
  let count = 0
  const status = afterReconnect(() => count++)
  status('connected')
  status('connected')
  assert.equal(count, 0)
  status('reconnecting')
  status('connected')
  assert.equal(count, 1)
})
test('다시 받는 동안과 실패한 뒤에는 읽음을 보낼 수 없어요', () => {
  const progress = messageProgress()
  assert.equal(progress.ready, false)
  progress.status('connected')
  progress.received([{ id: 1 }])
  assert.equal(progress.ready, true)
  progress.start()
  assert.equal(progress.ready, false)
  // 실패하면 received 가 안 와서 새 방송이 와도 그대로예요.
  progress.created(9, true)
  assert.equal(progress.ready, false)
  progress.start()
  progress.received([{ id: 9 }])
  assert.equal(progress.ready, true)
})
test('첫 재조회 실패 후 46번 방송이 먼저 와도 11~16번을 더 받을 수 있어요', () => {
  const progress = messageProgress()
  const before = [{ id: 10 }]
  progress.status('connected')
  progress.received(before)
  progress.status('idle')
  progress.status('connected')
  progress.start()
  // 실패한 요청에는 received가 오지 않아요.
  progress.created(46, true)
  const current = broadcast(before, { event: 'MESSAGE_CREATED', message: { id: 46 } })
  const fresh = Array.from({ length: 30 }, (_, i) => ({ id: i + 17 }))
  progress.start()
  assert.equal(progress.through, 10)
  assert.deepEqual(latest(current, fresh, 30, progress.through), { gap: true, messages: fresh })
  progress.received(fresh)
  assert.equal(progress.through, 46)
})
test('연결되고 보이는 중에만 방송으로 연속 위치를 올려요', () => {
  const progress = messageProgress()
  progress.status('connected')
  progress.received([{ id: 3 }])
  progress.created(5, true)
  progress.created(4, true)
  progress.created(6, false)
  assert.equal(progress.through, 5)
  progress.status('connecting')
  progress.created(7, true)
  progress.status('connected')
  progress.created(8, true)
  assert.equal(progress.through, 5)
})
test('1:1 사진의 새 서명이 와도 이미 표시한 주소를 유지해요', () => {
  const old = { id: 8, file: { url: '기존' } }
  const fresh = { id: 8, file: { url: '다시 서명', name: '사진' } }
  const expected = [{ id: 8, file: { url: '기존', name: '사진' } }]
  assert.deepEqual(mergeMessages([old], [fresh]), expected)
  assert.deepEqual(latest([old], [fresh], 50).messages, expected)
})
test('보고 있는 방과 내 글은 세지 않고 같은 방송은 한 번만 세요', () => {
  const r = { lastMessageId: 2, unreadCount: 0 }
  const event = { event: 'MESSAGE_CREATED', message: { id: 3, sender: { id: 1 } } }
  const next = roomEvent(r, event, 2, false)
  assert.equal(next.unreadCount, 1)
  assert.equal(roomEvent(next, event, 2, false).unreadCount, 1)
  assert.equal(roomEvent(r, event, 1, false).unreadCount, 0)
  assert.equal(roomEvent(r, event, 2, true).unreadCount, 0)
})
test('마지막 글만 미리보기에 반영해요', () => {
  const r = { lastMessageId: 2, last: { vote: { title: '점심' } } }
  const event = { event: 'MESSAGE_DELETED', message: { id: 1, deleted: true } }
  assert.equal(preview(roomEvent(r, event).last), '점심')
  assert.equal(preview(roomEvent(r, { ...event, message: { id: 2, deleted: true } }).last), '지운 메시지')
  assert.equal(preview({ file: { name: '일정.pdf' } }), '일정.pdf')
})
test('최신 묶음과 겹치면 중복 없이 합쳐요', () => {
  const result = latest([{ id: 1 }, { id: 4, content: '예전' }], page)
  assert.deepEqual(result.messages, [{ id: 1 }, ...page])
  assert.equal(result.gap, false)
})
test('30개가 전부 새 글이면 그 사이를 다시 받을 수 있게 비워요', () => {
  assert.deepEqual(latest([{ id: 1 }], page), { gap: true, messages: page })
  assert.equal(latest([{ id: 1 }], page.slice(1)).messages.length, 30)
})
test('방송이 겹치고 수정과 삭제가 와도 원래 자리만 변경', () => {
  const message = { id: 6, deleted: true }
  assert.equal(broadcast(page, { event: 'MESSAGE_CREATED', message }), page)
  assert.equal(broadcast(page, { event: 'MESSAGE_DELETED', message })[2], message)
  assert.deepEqual(broadcast(page, { event: 'MESSAGE_UPDATED', message: { id: 1 } }), page)
  assert.equal(preview(message), '지운 메시지')
})
test('투표 집계 방송이 내 선택을 덮지 않아요', () => {
  const m = { id: 1, vote: { id: 5, myOptionIds: [4] } }
  const vote = { id: 5, voterCount: 3, myOptionIds: [] }
  for (const e of [{ event: 'VOTE_UPDATED', vote }, { event: 'MESSAGE_UPDATED', message: { id: 1, vote } }]) {
    assert.deepEqual(broadcast([m], e)[0].vote, { ...vote, myOptionIds: [4] })
  }
})
test('늦게 받은 읽음과 처음 읽는 사람', () => {
  const reads = advanceReads({ 3: 10 }, [{ userId: 3, messageId: 7 }, { userId: 4, messageId: 8 }])
  assert.deepEqual(reads, { 3: 10, 4: 8 })
  const members = [1, 2, 3, 4, 5].map(id => ({ id }))
  const m = { id: 10, sender: { id: 2 } }
  assert.equal(unreadCount(m, 1, members, reads), 2)
  assert.equal(unreadCount(m, 1, null, reads), null)
  assert.equal(unreadCount(m, 1, members, null), null)
})

test('원글을 고치거나 지우면 답장의 인용도 바뀌어요', () => {
  const reply = { id: 1, type: 'TEXT', content: '원글', deleted: false }
  const other = { id: 3, reply: { id: 9, content: '다른 글' } }
  const list = [{ id: 1, content: '원글' }, { id: 2, content: '답장', reply }, other]
  const edited = broadcast(list, { event: 'MESSAGE_UPDATED', message: { id: 1, content: '고친 글' } })
  assert.equal(edited[1].reply.content, '고친 글')
  assert.equal(edited[1].content, '답장')
  assert.equal(edited[2], other)
  const removed = broadcast(list, { event: 'MESSAGE_DELETED', message: { id: 1, deleted: true } })
  assert.equal(preview(removed[1].reply), '지운 메시지')
  assert.equal(removed[1].reply.content, null)
  assert.equal(removed[2], other)
  // 원글을 아직 불러오지 않았어도 인용은 바꿔요.
  assert.equal(broadcast(list.slice(1), { event: 'MESSAGE_DELETED', message: { id: 1, deleted: true } })[0].reply.deleted, true)
})

const pick = (id, name, start) => ({ id, name, start })
test('민수를 지워도 민수님만 남아요', () => {
  const picked = [pick(1, '민수', 0), pick(2, '민수님', 4)]
  assert.deepEqual(movePicks(picked, '@민수 @민수님 ', '@민수님 ', 0), [pick(2, '민수님', 0)])
})
test('이름이 같은 두 사람 중 지운 쪽만 빠져요', () => {
  const picked = [pick(1, '지원', 0), pick(2, '지원', 4)]
  assert.deepEqual(movePicks(picked, '@지원 @지원 ', '@지원 ', 0), [pick(2, '지원', 0)])
  assert.deepEqual(movePicks(picked, '@지원 @지원 ', '@지원 ', 4), [pick(1, '지원', 0)])
})
test('앞에 글을 끼우면 자리를 옮기고, 이름을 고치거나 글을 바꾸면 빼요', () => {
  const picked = [pick(1, '민수', 3)]
  assert.deepEqual(movePicks(picked, '안녕 @민수', '정말 안녕 @민수', 3), [pick(1, '민수', 6)])
  assert.deepEqual(movePicks(picked, '안녕 @민수', '안녕 @민수 반가워', 11), picked)
  assert.deepEqual(movePicks(picked, '안녕 @민수', '안녕 @민x수', 6), [])
  assert.deepEqual(movePicks(picked, '안녕 @민수', '새 글', 3), [])
})

test('알림 이동 주소와 다른 계정의 알림', () => {
  assert.equal(pushPath({ path: '/m/open?t=2&dm=4', user: 7 }), '/m/open?t=2&dm=4&u=7')
  assert.equal(pushPath({ path: '/m/open?t=2&dm=4' }), '/m/open?t=2&dm=4')
  assert.equal(pushPath({ path: '/m/open?n=5', user: 7 }), '/m/open?n=5')
  assert.equal(pushPath({ path: '/market' }), null)
  const params = new URLSearchParams('t=2&dm=4&u=7')
  assert.equal(otherAccount(params, 7), false)
  assert.equal(otherAccount(params, 8), true)
  assert.equal(otherAccount(new URLSearchParams('t=2&dm=4'), 8), false)
})

test('커서 앞이 @ 로 쓰던 글자가 아니면 아무도 넣지 않아요', () => {
  const user = { id: 1, name: '민수' }
  assert.equal(addMention('@민 안녕', [], user, 5), null)
  assert.equal(addMention('@민 안녕', [], user, 0), null)
  assert.equal(addMention('a@b', [], user, 3), null)
  assert.deepEqual(addMention('@민 안녕', [], user, 2), { text: '@민수  안녕', picked: [pick(1, '민수', 0)], caret: 4 })
})
