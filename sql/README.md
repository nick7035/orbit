# Orbit DB SQL

Flyway 마이그레이션 V2~V64 의 SQL 을 영역별로 옮겨 둔 문서예요. 테이블 116개.

> **실제로 실행되는 원본은 `backend/src/main/resources/db/migration/` 의 `.sql` 파일이에요.**
> 여기 md 파일을 고쳐도 DB 는 바뀌지 않아요. 테이블을 바꿀 때는 원본 폴더에 `V74__설명.sql` 처럼 새 파일을 추가하고(구역 이름을 꼭 적어요. [CONTRIBUTING](../docs/CONTRIBUTING.md) 6장), 필요하면 이 문서도 다시 만들어요.

그림으로 보려면 [ERD](../docs/erd/orbit-erd.html) 를 보세요.

## psql·DBeaver 로 볼 때

V72 부터 표는 `public` 이 아니라 `orbit`·`market`·`community` 구역에 있어요.

- DB 의 기본 찾는 순서를 V72 가 정해 둬서, 새로 연결하면 `select * from users` 처럼 구역 없이 써도 돼요 (이미 열어 둔 연결은 다시 연결해요)
- DBeaver 에서는 `Schemas` 아래의 `orbit`·`market` 을 펼쳐야 표가 보여요. `public` 은 비어 있는 게 맞아요
- DB 를 백업해서 다른 DB 로 복사하면 이 기본 순서는 같이 가지 않아요. `market.contracts` 처럼 구역을 적거나 다시 정해요:
  `alter database orbit set search_path = orbit, market, community, public;`
- 아래 표의 V2~V64 문서에 적힌 SQL 은 구역을 나누기 전 모습이에요
- V72 를 없던 일로 해야 하면 [`fix/V72_되돌리기.sql`](fix/V72_되돌리기.sql) 을 써요 (V73 이 들어가기 전까지만. 파일 맨 위 설명을 먼저 읽어요)

| 버전 | 영역 | 테이블 |
| --- | --- | --- |
| [V2](V2__member_team.md) | ① 회원·팀 | `users`, `user_oauth_accounts`, `teams`, `team_members`, `team_invites`(V25 부터 안 씀) |
| [V3](V3__task.md) | ② 할 일 보드 | `sprints`, `task_columns`, `tasks` |
| [V4](V4__chat_vote.md) | ③ 채팅·투표 | `chat_rooms`, `chat_messages`, `message_mentions`, `chat_read_status`, `votes`, `vote_options`, `vote_responses` |
| [V5](V5__cloud.md) | ④ 팀 클라우드 | `folders`, `files`, `file_versions`, `file_comments`, `task_files` |
| [V6](V6__notification.md) | ⑤ 알림·모바일 | `notifications`, `notification_settings`, `push_tokens`, `deadline_alerts_sent` |
| [V7](V7__github_code.md) | ⑥ GitHub·실시간 코딩 | `github_repos`, `github_commits`, `commit_coauthors`, `commit_tasks`, `code_documents`, `code_edit_stats` |
| [V8](V8__meeting.md) | ⑦ 회의실 | `meetings`, `meeting_participants`, `meeting_recordings`, `meeting_minutes` |
| [V9](V9__ai_activity.md) | ⑧ AI·기여도 | `ai_summaries`, `ai_task_suggestions`, `document_chunks`, `ai_qa_logs`, `weekly_reports`, `activity_logs` |
| [V10](V10__calendar.md) | ⑨ 캘린더 | `calendar_events`, `calendar_event_attendees` |
| [V11](V11__market.md) | ⑩ 외주·마켓 (2단계) | `market_profiles`, `portfolios`, `services`, `service_packages`, `client_requests`, `request_applications`, `contracts`, `milestones`, `payments`, `settlements`, `revenue_shares`, `reviews` |
| [V12](V12__comments.md) | 테이블·컬럼 주석 | 모든 테이블 (DBeaver 에서 컬럼 설명으로 보여요) |
| V13 (`V13__project_templates.sql`) | 프로젝트 템플릿 | `templates`, `template_columns` |
| [V14](V14__team_invite_join_request.md) | ① 회원·팀 (추가) | `team_join_requests` 추가, `users.nickname`, `teams.image_url`, `team_members.can_manage_invites`(V16 에서 관리자 역할로 바뀜), `team_invites.max_uses·use_count` |
| V15 (`V15__template_board_columns.sql`) | 템플릿 보드 칸 | 템플릿별 보드 칸 다시 정하기 |
| [V16](V16__team_roles_member_logs.md) | ① 회원·팀 (추가) | `team_member_logs` 추가, `team_members.role` 에 MANAGER(관리자) 추가 |
| [V17](V17__notification_types.md) | ⑤ 알림 (추가) | `notifications`·`notification_settings` 의 type 에 TEAM(팀원 변동), VOTE(투표) 추가 |
| [V18](V18__notification_dnd_days.md) | ⑤ 알림 (추가) | `users.dnd_days`(방해 금지 요일), `notifications.silent`(방해 금지 중 도착) |
| V19 (`V19__live_code_github.sql`) | ⑥ 실시간 코딩 (추가) | `code_branches`, `code_live_updates`, `code_doc_authors` 추가, GitHub 계정·저장소·코드 파일 칸 추가 |
| V20 (`V20__code_branch_protection.sql`) | ⑥ 실시간 코딩 (추가) | `github_repos.protected_branches`(보호 브랜치) |
| [V21](V21__file_ai_summary.md) | ⑧ AI (추가) | `files` 에 AI 요약 상태 칸(`ai_status`, `ai_version_id` 등) 추가. 팀별 켜기·끄기는 `teams.features.aiFileSummary` |
| [V22](V22__file_previews.md) | ③ 팀 클라우드 (추가) | `file_previews` 추가: PPT·워드·엑셀을 PDF 로 바꾼 미리보기 결과 |
| [V23](V23__file_blobs.md) | ③ 팀 클라우드 (추가) | `file_blobs`, `file_blob_chunks` 추가: 파일 내용을 공용 DB 에 저장 (팀원 PC 에서도 같은 파일이 보이게) |
| [V24](V24__team_menus.md) | ① 회원·팀 (추가) | `templates.default_menus` 추가: 사이드바 메뉴 커스텀. 팀별 설정은 `teams.features.menus`, 개인 숨김은 `team_members.hidden_menus` |
| [V25](V25__team_slug.md) | ① 회원·팀 (추가) | `teams.slug` 추가: 팀 가입 주소 `/join/{slug}` |
| [V26](V26__random_team_slug.md) | ① 회원·팀 (추가) | `teams.slug` 기본값을 랜덤 10자로, 기존 `team-번호` 주소 변경 |
| [V27](V27__market_outsourcing.md) | ⑩ 외주·마켓 (보강) | 디스코딩 문서 기준. 새 테이블 `service_options`, `service_portfolios`, `request_attachments`, `request_invites`, `request_comparisons`, `market_threads`, `market_messages`, `quotes`, `studio_inbox`, `milestone_submissions`, `contract_documents`, `contract_shares`, `disputes` + 뷰 `market_profile_stats`, V11 마켓 테이블 보강 |
| [V28](V28__social_login_kakao.md) | ① 회원·팀 (추가) | `user_oauth_accounts.provider` 에 `KAKAO` 추가 (원래 V27 로 들어왔다가 마켓 V27 과 번호가 겹쳐 V28 로 옮김) |
| V29 (`V29__chat_room_creator.sql`) | ③ 채팅 (추가) | `chat_rooms.created_by`(채팅방 만든 사람). 원래 V28 이었는데 카카오 로그인 V28 과 번호가 겹쳐 V29 로 옮김 |
| [V30](V30__task_review.md) | ② 할 일 보드 (추가) | 칸마다 단계(`stage`) 4칸 고정, `tasks` 제출·승인 시각·반려 횟수, `task_events` (카드 기록) |
| [V31](V31__task_submission_files.md) | ② 할 일 보드 (추가) | `task_events.branch`, `task_event_files` (제출 첨부 파일) |
| [V32](V32__task_details.md) | ② 할 일 보드 (추가) | `tasks` 우선순위·시작일·단계 들어온 시각, `task_labels`, `task_checklist_items`, `task_comments`·`task_comment_mentions`·`task_comment_reactions` |
| [V33](V33__market_direct_transfer.md) | ⑩ 외주·마켓 (바꿈) | 돈 흐름을 **계약금 + 직접 송금 기록**으로: `contracts.deposit_pct`·`transfer_guide`, `payments`·`settlements` 에 `SENT`(보냈어요) 상태와 `sent_at`, `settlements.contract_id`·`kind`(계약금/단계 잔금), 분쟁 사유 `NO_PAYMENT` |
| [V34](V34__market_reminders.md) | ⑩ 외주·마켓 (추가) | `payments.reminded_at`·`settlements.reminded_at` (계약금·잔금 알림을 한 번만), 기다리는 돈 검사용 인덱스 |
| [V35](V35__chat_delete_notice.md) | ③ 채팅 · ① 팀 (추가) | `chat_messages.deleted_by` (남의 글을 지운 사람), `team_notices` (팀 공지: 필독·고정), `team_notice_reads` (공지 확인 기록) |
| [V36](V36__task_timeline.md) | ② 할 일 보드 (추가) | `task_milestones`(마일스톤), `tasks.milestone_id`, `task_dependencies`(선행 작업) — 타임라인(간트 차트) |
| [V37](V37__deadline_overdue_alerts.md) | ⑤ 알림 (바꿈) | `deadline_alerts_sent.kind` 에 `OD{N}`(마감이 N일 지남) — 하루에 한 번 "마감일이 N일 지났어요" |
| [V38](V38__email_verification.md) | ① 회원 (추가) | `users.email_verified_at` (이메일 인증 시각), `email_verifications` (메일로 보낸 6자리 코드) |
| [V39](V39__market_profile_works.md) | ⑩ 외주·마켓 (추가) | `profile_works`, `profile_work_links`, `profile_work_files` (Orbit 밖에서 한 작업물 직접 등록) |
| [V40](V40__market_images_and_cleanup.md) | ⑩ 외주·마켓 (추가) | `market_images` (마켓 사진), `market_profiles.avatar_url`, `client_requests.cover_url`, `market_thread_hidden`·`market_contract_hidden` (내 목록에서만 숨기기) |
| [V41](V41__token_version.md) | ① 회원 (추가) | `users.token_version` (비밀번호를 바꾸면 다른 기기 로그인 끊기) |
| [V42](V42__meeting_recording.md) | ⑦ 회의실 (추가) | `meeting_recording_sessions`(녹음 켜짐·꺼짐), `meeting_recordings` 에 말한 사람·변환 상태·글 |
| [V43](V43__team_weather_region.md) | ① 팀 (추가) | `teams.weather_region` (팀 날씨 지역: 시·도, 비어 있으면 서울) |
| V44 (`V44__dashboard_layout.sql`) | ① 팀 (추가) | `team_members` 에 팀 현황 위젯 배치 (팀원마다 저장) |
| V45 (`V45__meeting_minutes.sql`) | ⑦ 회의실 (추가) | `meeting_minutes` 에 AI 회의록 상태·요청자·오류·시간 제한 칸 |
| [V46](V46__market_message_files.md) | ⑩ 외주·마켓 (추가) | `market_messages.file_key` 등 (대화방에서 사진·영상 보내기) |
| V47 (`V47__cloud_favorites.sql`) | ④ 팀 클라우드 (추가) | `cloud_favorites` (사람마다 즐겨찾기) |
| V48 (`V48__contribution_file_reviews.sql`) | develop | 기여도 파일 리뷰 (develop 에서 들어와요) |
| V49·V50 | (비어 있음) | 쓰지 않은 번호 |
| V51 (`V51__user_avatars.sql`) | develop | 프로필 사진 (develop 에서 들어와요) |
| [V52](V52__market_contract_workspace.md) | ⑩ 외주·마켓 (추가) | `contracts.workspace_team_id` (계약금 확인 때 만드는 외주 팀 공간) |
| [V53](V53__market_request_ai_summary.md) | ⑩ 외주·마켓 (추가) | `client_requests.ai_summary` (의뢰 AI 요약 저장) |
| [V54](V54__market_request_ai_analysis.md) | ⑩ 외주·마켓 (추가) | `request_ai_analyses` (지원 전 AI 의뢰 분석: 의뢰 × 내 프로필) |
| [V55](V55__market_escrow.md) | ⑩ 외주·마켓 (추가) | `contracts.pay_mode` (안전결제 ESCROW / 직접 송금 DIRECT), 계약금 비율 0~100 |
| [V56](V56__market_cancel_requests.md) | ⑩ 외주·마켓 (추가) | `contract_cancel_requests` (결제 뒤 취소 요청) |
| [V57](V57__market_withdrawals.md) | ⑩ 외주·마켓 (추가) | `withdrawal_accounts` (출금 계좌), `withdrawals` (출금 신청 내역) |
| V58 (`V58__travel_template.sql`) | 여행 템플릿 | `trip_info`, `trip_places`, `trip_schedule_items`, `trip_expenses`, `trip_packing_items`, 템플릿 `TRAVEL` |
| V59 (`V59__chat_room_members.sql`) | ③ 채팅 (추가) | `chat_rooms.is_private`(지정 멤버 방), `chat_room_members`(참여자) |
| V60 (`V60__travel_v2.sql`) | 여행 템플릿 (추가) | `trip_packing_checks`, `trip_photos`, `trip_chat_messages`, 일정 자동 완료·종류 직접 입력 칸 |
| [V61](V61__meeting_participant_seen.md) | ⑦ 회의실 (추가) | `meeting_participants.last_seen_at` (회의 화면의 신호를 마지막으로 받은 시각) |
| [V62](V62__market_order_accept.md) | ⑩ 외주·마켓 (추가) | `contracts.accepted_at` (서비스 주문은 작업자가 수락해야 시작) |
| [V63](V63__team_archive.md) | ② 팀 (추가) | `teams.archived_at` (외주가 끝난 팀 공간 보관) |
| [V64](V64__direct_messages.md) | 1:1 대화 | `dm_threads`(두 사람의 대화방), `dm_members`(읽음·숨기기), `dm_messages` |
| V72 (`V72__split_schemas.sql`) | 구역 나누기 | 새 표 없음. 모든 표를 `orbit`·`market`·`community` 구역으로 옮김 (마켓 표 35개 + 뷰 `market_profile_stats` 는 `market`, `community` 표는 V73 부터) |
| V73 (`V73__community_recipes.sql`) | 커뮤니티 1차 | `community` 구역: `community_profiles`, `recipes`, `recipe_prompts`, `recipe_setups`, `recipe_images`, `recipe_likes`, `recipe_saves`, `recipe_comments` |

## 공통 규칙

- PK 는 `bigint generated always as identity`, 시간은 모두 `timestamptz`
- 상태 값은 enum 대신 `varchar` + `check`
- 팀을 지우면 팀 데이터도 함께 지워져요 (`on delete cascade`). 휴지통·메시지 삭제는 `deleted_at` 으로 표시만 해요
- 확장: `pg_trgm` (메시지 검색), `vector` (pgvector, AI 자료 검색). DB 이미지는 `pgvector/pgvector:pg18-trixie`
