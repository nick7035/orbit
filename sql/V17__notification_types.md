# V17 ⑤ 알림: 알림 종류 추가

원본: `backend/src/main/resources/db/migration/V17__notification_types.sql`

바뀐 테이블: `notifications`, `notification_settings` (type 에 TEAM, VOTE 추가)

```sql
-- ⑤ 알림: 알림 종류 2개 추가
-- TEAM: 가입 신청·수락·거절, 역할 변경, 내보내기처럼 팀원 변동
-- VOTE: 투표 마감 임박·결과

alter table notifications drop constraint notifications_type_check;
alter table notifications
    add constraint notifications_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE'));

alter table notification_settings drop constraint notification_settings_type_check;
alter table notification_settings
    add constraint notification_settings_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE'));

comment on column notifications.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE';
comment on column notification_settings.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE';
```
