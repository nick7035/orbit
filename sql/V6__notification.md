# V6 ⑤ 알림·모바일

원본: `backend/src/main/resources/db/migration/V6__notification.sql`

테이블 4개: `notifications`, `notification_settings`, `push_tokens`, `deadline_alerts_sent`

```sql
-- ⑤ 알림·모바일

create table notifications (
    id         bigint generated always as identity primary key,
    user_id    bigint       not null references users (id) on delete cascade,
    team_id    bigint       references teams (id) on delete cascade,
    type       varchar(20)  not null
               check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING')),
    title      varchar(200) not null,
    body       text,
    link_url   varchar(500),                               -- 바로가기
    read_at    timestamptz,
    created_at timestamptz  not null default now()
);
create index idx_notifications_user   on notifications (user_id, created_at desc);
create index idx_notifications_unread on notifications (user_id) where read_at is null;

-- 알림 종류별 받을 채널. 행이 없으면 기본값(모두 받기)으로 봐요.
create table notification_settings (
    user_id bigint      not null references users (id) on delete cascade,
    type    varchar(20) not null
            check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING')),
    site    boolean     not null default true,
    email   boolean     not null default false,
    push    boolean     not null default true,
    primary key (user_id, type)
);

create table push_tokens (
    id           bigint generated always as identity primary key,
    user_id      bigint       not null references users (id) on delete cascade,
    token        varchar(500) not null unique,
    platform     varchar(10)  not null check (platform in ('ANDROID', 'IOS')),
    created_at   timestamptz  not null default now(),
    last_used_at timestamptz
);
create index idx_push_tokens_user on push_tokens (user_id);

-- 마감 알림을 두 번 보내지 않게 기록
create table deadline_alerts_sent (
    task_id bigint      not null references tasks (id) on delete cascade,
    user_id bigint      not null references users (id) on delete cascade,
    kind    varchar(10) not null check (kind in ('D1', 'DDAY')),
    sent_at timestamptz not null default now(),
    primary key (task_id, user_id, kind)
);
```
