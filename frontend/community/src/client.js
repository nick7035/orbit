/**
 * 화면과 서버 사이의 약속. 화면은 여기 있는 함수만 불러요.
 * 요청·응답 모양을 바꿀 때는 셋(서버·보는 화면·쓰는 화면)이 같이 정해요.
 * USE_FIXTURES 가 true 면 fixtures.js 의 예시 자료를, false 면 적어 둔 서버 주소를 불러요.
 *
 * Card (목록 한 칸)
 *   { id, title, category|null, coverUrl|null, author:{nickname, avatar|null}, tools:[], models:[],
 *     promptItemCount, mcpCount, skillCount, roleCount, likeCount, saveCount, commentCount, followerCount, createdAt, liked, saved, hidden }
 *   hidden 은 내 설계도 목록에서만 true 일 수 있어요.
 *   followerCount 는 발사한 사람 수(작성자 포함, 상세의 followerCount 와 같아요).
 *   roleCount 는 역할 줄 수예요 (2 이상이면 멀티 에이전트).
 *   promptItemCount 는 올린 프롬프트 개수예요. 상세·form 의 promptCount("모두 몇 번 시켰는지", 사람이 적는 선택 칸)와 달라요.
 *   로그인 안 했으면 liked·saved 는 false
 *
 * Recipe (상세)
 *   { id, title, category|null, siteUrl, repoUrl, author:{nickname, avatar|null}, tools, models, stacks,
 *     effort, plan, costNote, durationNote, promptCount, experience, workflow,
 *     deployNote, envNames, stuckNote, stuckBad, stuckFixed,
 *     prompts:[{ body, resultNote }],
 *     roles:[{ role, tool|null, model|null, effort|null, note|null }],   (도구나 모델 중 하나는 있어요. 2줄 이상이면 멀티 에이전트)
 *     setups:[{ kind, name, note, content, url, source }],
 *     images:[{ token, url }], checkCount, followerCount,
 *     likeCount, saveCount, commentCount, liked, saved, mine, hidden, createdAt, updatedAt }
 *   빈 선택 칸은 null, 빈 목록은 []
 *   category: GAME | WEBSITE | APP | ETC | null. 새로 올릴 때는 꼭 있어야 하고(없으면 400), null 은 옛 글이에요
 *
 * form (올리기·고치기) = Recipe 의 사람이 쓰는 칸 + prompts + setups + roles + imageTokens:[] + confirmedWarnings:[]
 *   설계도와 결과물을 고칠 때는 읽어 온 updatedAt 문자열을 baseUpdatedAt 으로 보내요
 *   category: 새 글은 꼭 있어야 해요. 고치기는 칸이 없거나 비면 있던 값을 그대로 둬요 (바꿀 수만 있어요).
 *   roles: 칸이 없으면(null) 새 글은 빈 목록, 고치기는 있던 역할을 그대로 둬요. [] 는 모두 지우기.
 *   서버가 역할 줄의 도구 · 모델을 tools · models 에 더해서 저장해요 (화면은 고른 것만 보내요)
 *   confirmedWarnings: 올리기 화면에서 "진짜 키가 아니에요"로 확인한 애매한 곳 "칸:줄" (예: 'setups[0].content:3').
 *   저장하지 않고, 서버가 애매한 값이 모두 여기 있는지 견줘요. 하나라도 없으면 400 COMMUNITY_SECRET_UNSURE
 *
 * Comment
 *   { id, author:{nickname, avatar|null}|null, body|null, createdAt, mine, deleted, hidden, replies:[같은 모양, replies 없음] }
 *   hidden: 운영자가 숨긴 글. 쓴 사람과 운영자 말고는 author·body 가 null 이에요. 지운 글은 hidden 이 false 예요
 *
 * Me
 *   { nickname|null, avatar|null, admin }   admin: 운영자(서버 설정의 이메일)면 true. 운영자의 nickname 은 늘 운영자(둘째부터 운영자2 …)예요
 *
 * 신고 (로그인 필요, 닉네임은 없어도 돼요)
 *   ReportForm { reason: 'SPAM'(스팸·광고) | 'SECRET'(비밀 키·개인정보 노출) | 'ABUSE'(부적절한 내용) | 'OTHER'(기타),
 *                note: 한 줄 설명(선택, 200자) }
 *   신고한 사람은 어디에도 안 내보내요. 숨긴 글·지운 질문·내 글은 신고할 수 없어요(404·400)
 *
 * ReportTarget (운영자 신고 목록의 한 대상. 같은 대상의 신고는 한 칸으로 묶여요)
 *   { type: 'RECIPE'|'COMMENT'|'RESULT', recipeId, commentId|null, resultId|null, recipeTitle, commentBody|null,
 *     resultNote|null, resultUrl|null, resultImages:[{ token, url }], resultTags:[도구 · 모델 이름], author:{nickname, avatar|null},
 *     hidden, deleted, reportCount, reasons:{ SPAM?: n, SECRET?: n, ABUSE?: n, OTHER?: n },
 *     notes:[{ reason, note, createdAt }] (설명이 있는 최근 5개), lastReportedAt }
 *   종류는 type 으로만 가려요 (commentId 가 null 이어도 결과물 신고일 수 있어요). 지운 결과물은 resultNote·resultUrl 이 null
 *   ReportPage { items:[ReportTarget], hasNext }
 *
 * Result ("이 설계도로 만들었어요". 설계도를 발사한 사람이 만든 결과물)
 *   { id, author:{nickname, avatar|null}, siteUrl, note, images:[{ token, url }], tools:[], models:[], effort|null, createdAt, mine, hidden, updatedAt(내 결과물만) }
 *   회원 번호 · 이메일 · 팀 이름은 안 와요. hidden 은 쓴 사람과 운영자에게만 true 로 보여요 (남에게는 숨긴 것이 아예 안 와요)
 *   ResultPage { items:[Result](최신 순 12개), hasNext, total, mine: Result|null(숨겨졌어도 와요), canAdd }
 *   canAdd: 로그인 + 이 설계도를 발사함 + 쓴 사람이 아님 + 아직 안 올림 + 설계도가 숨겨지지 않음
 *   images: 보일 순서대로 5장까지. 숨긴 결과물은 빈 목록이에요 (사진이 열리지 않아요)
 *   ResultForm { siteUrl: http(s):// 주소(필수, 500자), note: 한 줄 소개(필수, 100자), imageTokens:[] (선택, 5장까지. 안 보내면 있던 사진 그대로),
 *                tools:[] · models:[] (필수, 10개까지), effort: 'LOW'|'MEDIUM'|'HIGH'|'MAX' (필수) }
 *   이 칸들이 생기기 전에 올린 Result 는 tools·models 가 빈 목록, effort 가 null 이에요
 *   숨긴 결과물은 못 고치고 지우기만 돼요. 숨긴 것을 지운 뒤에는 그 설계도에 다시 올릴 수 없어요 (400)
 *
 * Setup 의 확인 (MCP · SKILL · PLUGIN · RULE_FILE · SUBAGENT 에 내용이나 링크가 있는 칸만. 나머지는 review 가 null)
 *   review: 'PENDING'(운영자 확인 중) | 'APPROVED' | 'REJECTED'(공개 안 됨) | null(확인 대상 아님)
 *   작성자·운영자가 아니면 PENDING·REJECTED 칸의 content·url·source 는 null 이에요 (kind·name·note 는 그대로)
 *   reviewReason: 거절 이유 한 줄. 작성자·운영자에게만
 *
 * 알림 (머리말의 종. 로그인 필요, 내 것만. 아래 네 함수는 첫 인자로 useLoginUser() 의 user 를 받고,
 * 로그인이 끊겨도 로그아웃시키지 않고 status 401 인 에러만 던져요)
 *   Notification { id, kind: 'QUESTION'|'REPLY'|'SETUP_APPROVED'|'SETUP_REJECTED'|'AWARD'|'RESULT'|'NEW_RECIPE'(팔로우한 사람의 새 설계도), recipeId, recipeTitle,
 *     actor:{nickname, avatar|null}|null, text|null(질문 · 답글 앞 80자), label|null(설정 이름), reason|null(거절 이유),
 *     contestId|null, contestTitle|null, award|null, read, createdAt }
 *   NotificationPage { items:[Notification](20개씩 id 큰 순), hasNext }
 *
 * 설정 확인 (reviewSetup)
 *   보내는 것 { status, reason, expected: 화면이 본 상태 'PENDING'|'APPROVED'|'REJECTED' }. 지금 상태가 expected 와 다르면 409
 *   응답 { notifiedTeams(파일을 받아 알림이 간 팀 수), failedTeams, unreadableFiles,
 *     searchFailed(받은 팀을 찾는 것 자체가 실패) }. 새로 거절한 것이 아니면 모두 0 · false
 *
 * SetupReviewItem (운영자 설정 확인 목록의 한 줄)
 *   { recipeId, recipeTitle, author:{nickname, avatar|null}, position, kind, name, note, content, url, source,
 *     reviewKey, status: 'PENDING'|'APPROVED'|'REJECTED', reason|null, reviewedAt|null,
 *     risks:[{ field:'name'|'note'|'content'|'url'|'source', line, label }] }
 *   risks: 운영자가 살펴볼 위험한 줄 (판단을 돕는 용도, 걸린 글자는 담지 않아요). line 0 은 "자동 검사 못 함".
 *   운영자 목록에만 있고 공개 상세 · 작성자 · 발사 응답에는 없어요
 *   SetupReviewPage { items:[SetupReviewItem], hasNext }   (화면 key 는 recipeId:position)
 */
import { api, del, get, post, put, upload } from '../../src/api.js'
import { needLogin, noticeRequest, publicGet } from './api.js'

// 예시 자료(fixtures.js)는 USE_FIXTURES 일 때만 그때 받아요. 평소에는 화면 파일에 안 들어가서 첫 화면이 가벼워요
const fake = new Proxy({}, {
  get: (_, name) => async (...args) => (await import('./fixtures.js'))[name](...args),
})

export const USE_FIXTURES = false

const BASE = '/api/community'

/** 누구나 읽는 요청 */
const open = (real, example) => (...args) => (USE_FIXTURES ? example : real)(...args)

/** 로그인해야 하는 요청 */
const authed = (real, example) => async (...args) => {
  needLogin()
  return (USE_FIXTURES ? example : real)(...args)
}

// GET /api/community/recipes?q&tool&category&sort&multi&page → { items:[Card], hasNext }   (category: GAME | WEBSITE | APP | ETC, 모르는 값은 400. page 는 0부터, sort: new | popular | weekly, multi=true 면 역할이 2줄 이상인 것만)
export const listRecipes = open(({ q, tool, category, sort, multi, page } = {}) => {
  // multi 는 켰을 때만 보내요 (역할이 2줄 이상인 설계도만)
  const params = Object.entries({ q, tool, category, sort, multi: multi ? 'true' : undefined, page }).filter(([, v]) => v !== undefined && v !== null && v !== '')
  return publicGet(`${BASE}/recipes?${new URLSearchParams(params)}`)
}, fake.listRecipes)

// GET /api/community/recipes/{id} → Recipe
export const getRecipe = open((id) => publicGet(`${BASE}/recipes/${encodeURIComponent(id)}`), fake.getRecipe)

// POST /api/community/recipes → { id }
export const createRecipe = authed((form) => post(`${BASE}/recipes`, form), fake.createRecipe)

// PUT /api/community/recipes/{id} → { id }
export const updateRecipe = authed((id, form) => put(`${BASE}/recipes/${id}`, form), fake.updateRecipe)

// DELETE /api/community/recipes/{id} → null
export const deleteRecipe = authed((id) => del(`${BASE}/recipes/${id}`), fake.deleteRecipe)

// PUT·DELETE /api/community/recipes/{id}/like → { on, count }
export const setLike = authed((id, on) => (on ? put : del)(`${BASE}/recipes/${id}/like`), fake.setLike)

// PUT·DELETE /api/community/recipes/{id}/save → { on, count }
export const setSaved = authed((id, on) => (on ? put : del)(`${BASE}/recipes/${id}/save`), fake.setSaved)

// GET /api/community/recipes/{id}/comments → [Comment]
export const listComments = open((id) => publicGet(`${BASE}/recipes/${encodeURIComponent(id)}/comments`), fake.listComments)

// POST /api/community/recipes/{id}/comments  { body, parentId } → 만들어진 Comment
export const addComment = authed((id, input) => post(`${BASE}/recipes/${id}/comments`, input), fake.addComment)

// DELETE /api/community/comments/{id} → null
export const deleteComment = authed((commentId) => del(`${BASE}/comments/${commentId}`), fake.deleteComment)

// POST /api/community/images (multipart, file) → { token }
export const uploadImage = authed((file) => upload(`${BASE}/images`, file).promise, fake.uploadImage)

// POST /api/community/secret-check  form → [{ field, line, kind, level:'BLOCK'|'WARN' }]
// kind 는 화면에 그대로 보여 줄 이름("GitHub 토큰"), line 은 1부터예요
export const checkSecrets = authed((form) => post(`${BASE}/secret-check`, form), fake.checkSecrets)
export const aiCheck = authed((body, signal) =>
  api(`${BASE}/ai-check`, { method: 'POST', body: JSON.stringify(body), signal }), fake.aiCheck)
export const setupOpinion = authed(({ recipeId, reviewKey, position }) =>
  post(`${BASE}/admin/recipes/${recipeId}/setups/${encodeURIComponent(reviewKey)}/ai-opinion?position=${position}`), fake.setupOpinion)

// GET /profiles → { nickname, avatar|null, recipeCount, likeCount, launchCount, resultCount, followerCount(팔로워 수), tools, models,
//   awards:[{ contestId, contestTitle, award, recipeId, recipeTitle }], mine, following(내가 팔로우했는지) }
export const getProfile = open((nickname) =>
  publicGet(`${BASE}/profiles?${new URLSearchParams({ nickname })}`), fake.getProfile)

// GET /profiles/recipes → { items:[Card], hasNext }
export const profileRecipes = open((nickname, sort, page) =>
  publicGet(`${BASE}/profiles/recipes?${new URLSearchParams({ nickname, sort, page })}`), fake.profileRecipes)

// GET /profiles/results → { items:[{ id, siteUrl, note, imageUrl|null, tools, models, createdAt, recipeId, recipeTitle }], hasNext }
export const profileResults = open((nickname, page) =>
  publicGet(`${BASE}/profiles/results?${new URLSearchParams({ nickname, page })}`), fake.profileResults)

// PUT·DELETE /profiles/follow?nickname&followId → { on, count(그 사람의 팔로워 수), followId|null }   사람 팔로우. 설계도 발사(followRecipe)와는 달라요
// 취소할 때는 followId(팔로우 번호)로 찾아요. 닉네임은 그 사이 다른 사람이 가져갔을 수 있어요
export const setMemberFollow = authed((nickname, on, followId) =>
  (on ? put : del)(`${BASE}/profiles/follow?${new URLSearchParams(on || followId == null ? { nickname } : { nickname, followId })}`), fake.setMemberFollow)

// GET /me/following?before={id} → { items:[{ id(팔로우 번호), author:{nickname, avatar|null}, recipeCount }](24개씩 id 큰 순), hasNext }   나만 봐요
export const listFollowing = authed((before) =>
  get(`${BASE}/me/following${before ? `?before=${before}` : ''}`), fake.listFollowing)

// PUT /me/avatar { avatar|null } → Me
export const setAvatar = authed((avatar) => put(`${BASE}/me/avatar`, { avatar }), fake.setAvatar)

// GET /api/community/me → { nickname|null, avatar|null, admin }
export const getMe = authed(() => publicGet(`${BASE}/me`), fake.getMe)

// PUT /api/community/me  { nickname } → Me
export const setNickname = authed((nickname) => put(`${BASE}/me`, { nickname }), fake.setNickname)

// GET /api/community/me/recipes?page → { items:[Card], hasNext }
export const listMine = authed((page = 0) => get(`${BASE}/me/recipes?page=${page}`), fake.listMine)

// GET /api/community/me/saved?page → { items:[Card], hasNext }
export const listSaved = authed((page = 0) => get(`${BASE}/me/saved?page=${page}`), fake.listSaved)

// GET /api/community/import/teams → [{ teamId, name, archived, milestones:[{ id, title, startDate, endDate }],
//   repos:[{ id, fullName }] }]
export const listImportTeams = authed(() => get(`${BASE}/import/teams`), fake.listImportTeams)

// GET /api/community/import?teamId&milestoneId&repoId → { github:'OK'|'NO_REPO'|'NOT_CONNECTED'|'NO_ACCESS'|'FAILED',
//   repo:{ fullName, url, isPrivate:true|false|null }|null, partial, stacks:[],
//   setups:[{ path, kind, name, content|null, url|null, secrets, warnings, tooLarge }], moreSetups,
//   cards:[{ number, title, completedAt, steps:[문자열] }], period:{ from, to, days }|null }
export const importFromTeam = authed(({ teamId, milestoneId, repoId }) => {
  const params = Object.entries({ teamId, milestoneId, repoId }).filter(([, v]) => v !== undefined && v !== null && v !== '')
  return get(`${BASE}/import?${new URLSearchParams(params)}`)
}, fake.importFromTeam)

// POST /api/community/recipes/{id}/report  ReportForm → null
export const reportRecipe = authed((id, { reason, note }) => post(`${BASE}/recipes/${id}/report`, { reason, note }), fake.reportRecipe)

// POST /api/community/comments/{commentId}/report  ReportForm → null
export const reportComment = authed((commentId, { reason, note }) => post(`${BASE}/comments/${commentId}/report`, { reason, note }), fake.reportComment)

// ── 이 설계도로 만들었어요 (결과물) ──

// GET /api/community/recipes/{id}/results?page → ResultPage   (page 는 0부터, 12개씩)
export const listResults = open((id, page = 0) =>
  publicGet(`${BASE}/recipes/${encodeURIComponent(id)}/results?page=${page}`), fake.listResults)

// PUT /api/community/recipes/{id}/results/mine  ResultForm → Result   (없으면 만들고 있으면 고쳐요. 닉네임 필요)
export const saveMyResult = authed((id, { siteUrl, note, imageTokens, tools, models, effort, baseUpdatedAt }) =>
  put(`${BASE}/recipes/${id}/results/mine`, { siteUrl, note, imageTokens, tools, models, effort, baseUpdatedAt }), fake.saveMyResult)

// POST /api/community/results/images (multipart, file) → { token }   (결과물 사진 전용. 설계도 사진과 섞어 쓸 수 없어요)
export const uploadResultImage = authed((file) => upload(`${BASE}/results/images`, file).promise, fake.uploadResultImage)

// DELETE /api/community/recipes/{id}/results/mine?resultId → null   (그 사이 새로 올린 것이면 지우지 않고 404)
export const deleteMyResult = authed((id, resultId) => del(`${BASE}/recipes/${id}/results/mine?resultId=${resultId}`), fake.deleteMyResult)

// POST /api/community/results/{resultId}/report  ReportForm → null
export const reportResult = authed((resultId, { reason, note }) => post(`${BASE}/results/${resultId}/report`, { reason, note }), fake.reportResult)

// ── 운영자 (설정의 운영자 이메일만. 아니면 403) ──

// GET /api/community/admin/reports?status&page → ReportPage   (status: open(기본) | closed, page 는 0부터)
export const listReports = authed(({ status, page } = {}) => {
  const params = Object.entries({ status, page }).filter(([, v]) => v !== undefined && v !== null && v !== '')
  return get(`${BASE}/admin/reports?${new URLSearchParams(params)}`)
}, fake.listReports)

// PUT·DELETE /api/community/admin/recipes/{id}/hidden → null   (숨기면 그 레시피의 신고도 닫혀요)
export const setRecipeHidden = authed((id, on) => (on ? put : del)(`${BASE}/admin/recipes/${id}/hidden`), fake.setRecipeHidden)

// PUT·DELETE /api/community/admin/comments/{id}/hidden → null   (숨기면 그 질문의 신고도 닫혀요)
export const setCommentHidden = authed((id, on) => (on ? put : del)(`${BASE}/admin/comments/${id}/hidden`), fake.setCommentHidden)

// POST /api/community/admin/recipes/{id}/dismiss → null   (숨기지 않고 신고만 닫아요)
export const dismissRecipeReports = authed((id) => post(`${BASE}/admin/recipes/${id}/dismiss`), fake.dismissRecipeReports)

// POST /api/community/admin/comments/{id}/dismiss → null   (지운 질문의 신고도 닫을 수 있어요)
export const dismissCommentReports = authed((id) => post(`${BASE}/admin/comments/${id}/dismiss`), fake.dismissCommentReports)

// PUT·DELETE /api/community/admin/results/{id}/hidden → null   (숨기면 그 결과물의 신고도 닫혀요. 쓴 사람이 지운 것은 404)
export const setResultHidden = authed((id, on) => (on ? put : del)(`${BASE}/admin/results/${id}/hidden`), fake.setResultHidden)

// POST /api/community/admin/results/{id}/dismiss → null   (숨기지 않고 신고만 닫아요. 지운 결과물도 돼요)
export const dismissResultReports = authed((id) => post(`${BASE}/admin/results/${id}/dismiss`), fake.dismissResultReports)

// GET /api/community/admin/setups?status&page → SetupReviewPage   (status: pending(기본) | approved | rejected, 한 쪽 24개)
export const listSetupReviews = authed(({ status, page } = {}) => {
  const params = Object.entries({ status, page }).filter(([, v]) => v !== undefined && v !== null && v !== '')
  return get(`${BASE}/admin/setups?${new URLSearchParams(params)}`)
}, fake.listSetupReviews)

// PUT /api/community/admin/recipes/{id}/setups/{reviewKey}/review  { status: 'APPROVED'|'REJECTED', reason } → null
//   거절은 reason(한 줄, 200자까지) 필수. 승인하면 reason 은 무시해요. 같은 내용 칸이 여럿이면 한 번에 반영돼요
export const reviewSetup = authed((recipeId, reviewKey, { status, reason, expected }) =>
  put(`${BASE}/admin/recipes/${recipeId}/setups/${encodeURIComponent(reviewKey)}/review`, { status, reason, expected }), fake.reviewSetup)

// ── 콘테스트 (V76). 설계: docs/커뮤니티-콘테스트-설계.md ──
//
// ContestSummary { id, title, startsAt, endsAt, status, entryCount }
//   status: 'UPCOMING'(예정) | 'OPEN'(진행 중) | 'JUDGING'(심사 중: 마감 뒤 · 발표 전) | 'ANNOUNCED'(발표됨)
//   entryCount 는 숨기지 않은 참가작 수
// ContestDetail = ContestSummary + { description, announcedAt|null, winners:[{ award, recipe: Card }], myEntry: 내가 낸 레시피 id|null }
//   winners 는 발표 뒤에만 (보여 줄 순서대로)
// Card 에 덧붙는 칸: contest: { id, title, award|null }|null (가장 최근에 나간 회차), awards: [{ contestId, contestTitle, award }]
// Recipe 에 덧붙는 칸: contests: [{ id, title, status, award|null, editedAfterClose }] (최근 순)
//   award 는 발표 뒤에만. editedAfterClose: 그 회차 마감 뒤에 고쳤는지
// 규칙: 한 회차에 한 사람당 1개, 상 받은 레시피는 다시 못 냄, 발표 안 된 회차에 나가 있으면 다른 회차에 못 냄
//   막히면 409 COMMUNITY_CONTEST_ENTERED(이유는 message) · COMMUNITY_CONTEST_CLOSED(진행 중이 아님)

// GET /api/community/contests → [ContestSummary]   (최근에 시작한 순)
export const listContests = open(() => publicGet(`${BASE}/contests`), fake.listContests)

// GET /api/community/contests/{id} → ContestDetail
export const getContest = open((id) => publicGet(`${BASE}/contests/${encodeURIComponent(id)}`), fake.getContest)

// GET /api/community/contests/{id}/entries?page → { items:[Card], hasNext }   (투표 중에는 사람마다 다른 순서, 그 밖에는 최신 순)
export const listContestEntries = open((id, page = 0) =>
  publicGet(`${BASE}/contests/${encodeURIComponent(id)}/entries?page=${page}`), fake.listContestEntries)

// PUT /api/community/recipes/{id}/contest  { contestId } → null   (내 레시피, 진행 중인 콘테스트만)
export const enterContest = authed((recipeId, contestId) => put(`${BASE}/recipes/${recipeId}/contest`, { contestId }), fake.enterContest)

// DELETE /api/community/recipes/{id}/contest?contestId → null   (마감 전까지만)
export const withdrawContest = authed((recipeId, contestId) =>
  del(`${BASE}/recipes/${recipeId}/contest?contestId=${contestId}`), fake.withdrawContest)

// ── 콘테스트 운영자 ──
// AdminContest = ContestSummary + { description, announcedAt, awardCount, deletable }
// AdminEntry { recipeId, recipeTitle, author:{nickname, avatar|null}, hidden, award|null, awardOrder|null, enteredAt, editedAfterClose }
// ContestForm { title(80자), description(2000자), startsAt, endsAt, voteEndsAt }   시각은 ISO

// GET /api/community/admin/contests → [AdminContest]
export const adminListContests = authed(() => get(`${BASE}/admin/contests`), fake.adminListContests)

// POST /api/community/admin/contests  ContestForm → { id }
export const createContest = authed((form) => post(`${BASE}/admin/contests`, form), fake.createContest)

// PUT /api/community/admin/contests/{id}  ContestForm → null   (마감 뒤에는 제목 · 설명만, 시작한 뒤에는 시작 시각을 못 바꿔요)
export const updateContest = authed((id, form) => put(`${BASE}/admin/contests/${id}`, form), fake.updateContest)

// DELETE /api/community/admin/contests/{id} → null   (참가작이 없을 때만)
export const deleteContest = authed((id) => del(`${BASE}/admin/contests/${id}`), fake.deleteContest)

// POST /api/community/admin/contests/{id}/close → null   (일찍 마감: 마감 시각을 지금으로)
export const closeContest = authed((id) => post(`${BASE}/admin/contests/${id}/close`), fake.closeContest)

// GET /api/community/admin/contests/{id}/entries → [AdminEntry]   (숨긴 것도)
export const adminListContestEntries = authed((id) => get(`${BASE}/admin/contests/${id}/entries`), fake.adminListContestEntries)

// PUT·DELETE /api/community/admin/contests/{id}/entries/{recipeId}/award  { award(20자), order(1~100) } → null
//   마감 뒤 · 발표 전에만. award 를 null 로 주면 상을 빼요
export const setContestAward = authed((id, recipeId, award) => (award
  ? put(`${BASE}/admin/contests/${id}/entries/${recipeId}/award`, award)
  : del(`${BASE}/admin/contests/${id}/entries/${recipeId}/award`)), fake.setContestAward)

// POST·DELETE /api/community/admin/contests/{id}/announce → null   (발표 · 발표 취소. 발표는 수상작이 있어야 해요)
export const setContestAnnounced = authed((id, on) => (on ? post : del)(`${BASE}/admin/contests/${id}/announce`), fake.setContestAnnounced)

// ── 콘테스트 투표 (V79). 설계: docs/커뮤니티-직접-투표-설계.md ──
//
// status 에 'VOTING'(투표 중: 마감 뒤 · 투표 끝 전)이 더해져요. 운영자가 고른 옛 회차에는 없어요
// ContestSummary 에 voteEndsAt|null, ContestDetail 에 myVote(투표한 작품 id)|null · myVoteTitle|null
// 수상작에 wins(표 수, 투표가 없던 회차는 null), 운영자 목록에 voteCount, 참가작에 wins
// PUT /api/community/contests/{id}/vote  { recipeId } → null   (투표 중일 때만, 다시 하면 덮어써요)
export const voteContest = authed((id, recipeId) => put(`${BASE}/contests/${id}/vote`, { recipeId }), fake.voteContest)


// POST /api/community/admin/contests/{id}/close-vote → null   (투표를 지금 끝내요. 투표 중일 때만)
export const closeContestVote = authed((id) => post(`${BASE}/admin/contests/${id}/close-vote`), fake.closeContestVote)

// ── ③ 발사 (따라 만들기) ── 화면 글자는 "발사", 주소 · 이름은 follow

// GET /api/community/recipes/{id}/follow → { card:{title,items:[글],setupItem}, period:{from,to,days},
//   personal:{teamId,name}|null, teams:[{teamId,name}], remainingToday, existing:[{teamId,lastId,cards:{milestoneId,taskId|null,date,mine}|null,files}],
//   folderName, files:[{name,caution}], skippedSetups:[{name,reason}], skippedPrompts }
//   (teams 는 내가 팀장 · 관리자인 팀만. files 는 클라우드에 들어갈 파일, caution 은 AI 가 그대로 따르는 종류.
//    skippedSetups 의 reason: REVIEW 확인 전 · 거절 / SECRET 비밀 키 / HIDDEN 숨긴 글자)
export const getFollowPreview = authed((id) => get(`${BASE}/recipes/${id}/follow`), fake.getFollowPreview)

// GET /api/folders/{id}/zip-link → { downloadUrl, fileName: 정리한 폴더 이름 + .zip, fileCount, sizeBytes }
export const getFolderZipLink = authed((id) => get(`/api/folders/${id}/zip-link`), fake.getFolderZipLink)

// POST /api/community/recipes/{id}/follow  { teamId|null, cards, files, after? }
//   → { teamId, teamName, milestoneId|null, taskId|null, taskCount, personalCreated, folderId|null, fileCount }
//   teamId 가 null 이면 내 개인 공간 (없으면 새로 생겨요). cards · files 는 켠 것만 만들고 (둘 다 끄면 400),
//   안 만든 쪽은 milestoneId · taskId · folderId 가 null. 하루 5번까지 (넘으면 429)
export const followRecipe = authed((id, teamId, { cards = true, files = true, after } = {}) =>
  post(`${BASE}/recipes/${id}/follow`, { teamId: teamId ?? null, cards, files, after }), fake.followRecipe)

// GET /api/users/me/teams 에서 내 개인 공간 { teamId, name } | null.
//   로그인 안 했거나 출입증이 끊겼으면 조용히 null (로그인 화면으로 보내지 않아요)
export const getMyPersonalSpace = open(async () => {
  try {
    const teams = await publicGet('/api/users/me/teams')
    const mine = Array.isArray(teams) ? teams.find((t) => t.personal) : null
    return mine ? { teamId: mine.teamId, name: mine.name } : null
  } catch {
    return null
  }
}, fake.getMyPersonalSpace)

// ── 알림 ──

/** 알림 요청. authed 를 쓰지 않아요 (로그인 화면으로 보내지 않게) */
const notice = (real, example) => (user, ...args) => (USE_FIXTURES ? example(...args) : real(user, ...args))

// GET /api/community/me/notifications?before={id} → NotificationPage
export const listNotifications = notice((user, before) =>
  noticeRequest(user, `${BASE}/me/notifications${before ? `?before=${before}` : ''}`), fake.listNotifications)

// GET /api/community/me/notifications/unread → { count }
export const getUnreadNotifications = notice((user) =>
  noticeRequest(user, `${BASE}/me/notifications/unread`), fake.getUnreadNotifications)

// PUT /api/community/me/notifications/{id}/read → null
export const readNotification = notice((user, id) =>
  noticeRequest(user, `${BASE}/me/notifications/${id}/read`, 'PUT'), fake.readNotification)

// PUT /api/community/me/notifications/read?upTo={id} → null   (그 번호까지만 읽음)
export const readNotificationsUpTo = notice((user, upTo) =>
  noticeRequest(user, `${BASE}/me/notifications/read?upTo=${upTo}`, 'PUT'), fake.readNotificationsUpTo)
