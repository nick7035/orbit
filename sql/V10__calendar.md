# V10 ⑨ 캘린더

원본: `backend/src/main/resources/db/migration/V10__calendar.sql`

테이블 2개: `calendar_events`, `calendar_event_attendees`

```sql
-- ⑨ 캘린더
-- 할 일 마감·회의는 각 테이블에서 바로 가져오고, 여기에는 직접 만든 일정만 저장해요.

create table calendar_events (
    id          bigint generated always as identity primary key,
    team_id     bigint       not null references teams (id) on delete cascade,
    title       varchar(200) not null,
    type        varchar(20)  not null default 'ETC'
                check (type in ('MEETING', 'DEADLINE', 'GROUP_PLAN', 'ETC')),
    starts_at   timestamptz  not null,
    ends_at     timestamptz  not null,
    all_day     boolean      not null default false,       -- 여러 날 일정(MT 등)도 포함
    location    varchar(200),
    description text,
    created_by  bigint       references users (id) on delete set null,
    created_at  timestamptz  not null default now(),
    check (ends_at >= starts_at)
);
create index idx_calendar_events_team on calendar_events (team_id, starts_at);

create table calendar_event_attendees (
    event_id bigint      not null references calendar_events (id) on delete cascade,
    user_id  bigint      not null references users (id) on delete cascade,
    rsvp     varchar(10) check (rsvp in ('YES', 'NO', 'MAYBE')), -- null 이면 아직 응답 안 함
    primary key (event_id, user_id)
);
create index idx_calendar_event_attendees_user on calendar_event_attendees (user_id);
```
