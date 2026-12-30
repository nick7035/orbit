# V18 ⑤ 알림: 방해 금지 요일, 방해 금지 중 도착 표시

원본: `backend/src/main/resources/db/migration/V18__notification_dnd_days.sql`

바뀐 테이블: `users`(dnd_days 추가, 방해 금지 시작·끝은 둘 다 있거나 둘 다 없게), `notifications`(silent 추가)

```sql
-- ⑤ 알림: 방해 금지 요일, 방해 금지 중에 조용히 저장된 알림 표시
-- 방해 금지 시간은 V2 의 users.dnd_start / dnd_end / dnd_allow_mention 을 그대로 써요.
-- 둘 다 null 이면 방해 금지를 안 써요. 23:00 ~ 07:00 처럼 밤을 넘겨도 돼요 (요일은 시작하는 날 기준).

-- 방해 금지 요일: 월=1, 화=2, 수=4, 목=8, 금=16, 토=32, 일=64 를 더한 값 (127 = 매일)
alter table users
    add column dnd_days smallint not null default 127 check (dnd_days between 0 and 127);
alter table users
    add constraint users_dnd_range_check
        check ((dnd_start is null) = (dnd_end is null) and (dnd_start is null or dnd_start <> dnd_end));

-- 방해 금지 중에 만들어진 알림: 알림 목록에는 남기고, 화면에 바로 띄우지는 않아요
alter table notifications
    add column silent boolean not null default false;

comment on column users.dnd_days is '방해 금지 요일 (월=1 화=2 수=4 목=8 금=16 토=32 일=64 의 합, 127 = 매일)';
comment on column notifications.silent is '방해 금지 중에 만들어진 알림 (목록에만 남기고 화면에 바로 띄우지 않음)';
```
