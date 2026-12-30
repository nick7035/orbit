# V35 팀 대화 지운 사람 · 팀 공지

원본: `backend/src/main/resources/db/migration/V35__chat_delete_notice.sql`

## 1. 메시지를 지운 사람 (`chat_messages.deleted_by`)

팀 대화 메시지 지우기 규칙이 바뀌었어요 (`ChatDeleteRule.java`, 화면 `features/chat/chatRules.js`).

| 누가 | 지울 수 있는 글 |
| --- | --- |
| 누구나 | 내가 쓴 글 |
| 팀장 | 관리자·팀원의 글, 보낸 사람이 없는 알림(리포트 카드 등) |
| 관리자 | 팀원의 글 (팀을 나간 사람의 글 포함). 팀장·다른 관리자 글은 못 지워요 |

남의 글을 지우면 `deleted_by` 에 지운 사람을 남기고, 그 자리에 "팀장이 지운 메시지예요" / "관리자가 지운 메시지예요" 가 보여요.
공용 DB 에 V35 가 없으면 지우기는 되고, 지운 사람만 안 남아요.

## 2. 팀 공지 (`team_notices`, `team_notice_reads`)

- 팀장·관리자가 쓰고 고치고 지워요. 제목(100자), 내용(5000자), 필독, 고정
- 고정된 최신 공지가 팀 대화·할 일 보드 위 띠에 떠요. "공지" 버튼으로 목록을 열어요
- 필독 공지는 팀원이 "확인했어요"를 누르고(`team_notice_reads`), 팀장·관리자는 누가 확인했는지 봐요
- 새 공지는 팀원 모두에게 알림(종류: 팀), 바뀌면 웹소켓 `/topic/teams/{teamId}/notices`
- 채팅 메시지 메뉴의 "공지로 올리기"로 만들면 `source_message_id` 에 그 메시지가 남아요
- 공용 DB 에 V35 가 없으면 목록이 비어 있고, 쓰기는 "마이그레이션(V35)이 필요해요" 안내가 떠요

## API

| 메서드 | 주소 | 누가 |
| --- | --- | --- |
| GET | `/api/teams/{teamId}/notices` | 팀원 |
| POST | `/api/teams/{teamId}/notices` `{ title, body, mustRead, pinned, sourceMessageId }` | 팀장·관리자 |
| PATCH | `/api/teams/{teamId}/notices/{id}` | 팀장·관리자 |
| DELETE | `/api/teams/{teamId}/notices/{id}` | 팀장·관리자 |
| PUT | `/api/teams/{teamId}/notices/{id}/read` | 팀원 |
| GET | `/api/teams/{teamId}/notices/{id}/reads` | 팀장·관리자 |

## 공용 DB 에 넣기

공용 DB 는 Flyway 기록이 실제와 달라서 `FLYWAY_ENABLED=true` 로 켜면 서버가 멈춰요 (2026-12-01 기준 V35 만 빠져 있어요).
[`fix/V35_공용DB에_넣기.sql`](fix/V35_공용DB에_넣기.sql) 을 한 사람이 한 번 실행해요. 여러 번 실행해도 괜찮고, 서버는 다시 켜지 않아도 돼요.
