# V8 ⑦ 회의실

원본: `backend/src/main/resources/db/migration/V8__meeting.sql`

테이블 4개: `meetings`, `meeting_participants`, `meeting_recordings`, `meeting_minutes`

```sql
-- ⑦ 회의실

create table meetings (
    id           bigint generated always as identity primary key,
    team_id      bigint       not null references teams (id) on delete cascade,
    room_id      bigint       references chat_rooms (id) on delete set null, -- 회의 중 채팅
    title        varchar(200) not null,
    scheduled_at timestamptz,                               -- 시작 10분 전 알림
    started_at   timestamptz,
    ended_at     timestamptz,
    created_by   bigint       references users (id) on delete set null
);
create index idx_meetings_team on meetings (team_id, scheduled_at);

create table meeting_participants (
    id         bigint generated always as identity primary key,
    meeting_id bigint      not null references meetings (id) on delete cascade,
    user_id    bigint      not null references users (id) on delete cascade,
    joined_at  timestamptz not null default now(),
    left_at    timestamptz
);
create index idx_meeting_participants_meeting on meeting_participants (meeting_id);

create table meeting_recordings (
    id           bigint generated always as identity primary key,
    meeting_id   bigint       not null references meetings (id) on delete cascade,
    storage_key  varchar(500) not null,
    duration_sec int,
    created_at   timestamptz  not null default now()
);
create index idx_meeting_recordings_meeting on meeting_recordings (meeting_id);

create table meeting_minutes (
    id         bigint generated always as identity primary key,
    meeting_id bigint      not null unique references meetings (id) on delete cascade,
    transcript text,                                        -- 음성 인식 결과
    summary    jsonb,                                       -- 결정 사항, 할 일
    model      varchar(100),
    created_at timestamptz not null default now()
);
```
