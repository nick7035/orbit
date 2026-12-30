# V4 ③ 채팅·투표

원본: `backend/src/main/resources/db/migration/V4__chat_vote.sql`

테이블 7개: `chat_rooms`, `chat_messages`, `message_mentions`, `chat_read_status`, `votes`, `vote_options`, `vote_responses`

```sql
-- ③ 채팅·투표

create extension if not exists pg_trgm; -- 메시지 검색 (like '%단어%' 를 빠르게)

create table chat_rooms (
    id         bigint generated always as identity primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    type       varchar(10)  not null check (type in ('TEAM', 'MEETING', 'CODE')),
    name       varchar(100) not null,
    created_at timestamptz  not null default now()
);
create index idx_chat_rooms_team on chat_rooms (team_id);

create table chat_messages (
    id         bigint generated always as identity primary key,
    room_id    bigint      not null references chat_rooms (id) on delete cascade,
    sender_id  bigint      references users (id) on delete set null, -- 시스템 메시지는 null
    type       varchar(10) not null default 'TEXT'
               check (type in ('TEXT', 'SYSTEM', 'FILE', 'VOTE', 'COMMIT', 'AI')),
    content    text,
    ref_type   varchar(20),                                          -- FILE, VOTE, COMMIT 등
    ref_id     bigint,                                               -- 연결된 대상의 id
    created_at timestamptz not null default now(),
    edited_at  timestamptz,
    deleted_at timestamptz
);
create index idx_chat_messages_room   on chat_messages (room_id, id);
create index idx_chat_messages_search on chat_messages using gin (content gin_trgm_ops);

create table message_mentions (
    message_id bigint not null references chat_messages (id) on delete cascade,
    user_id    bigint not null references users (id) on delete cascade,
    primary key (message_id, user_id)
);
create index idx_message_mentions_user on message_mentions (user_id);

create table chat_read_status (
    room_id              bigint      not null references chat_rooms (id) on delete cascade,
    user_id              bigint      not null references users (id) on delete cascade,
    last_read_message_id bigint      references chat_messages (id) on delete set null,
    updated_at           timestamptz not null default now(),
    primary key (room_id, user_id)
);

create table votes (
    id         bigint generated always as identity primary key,
    message_id bigint       not null unique references chat_messages (id) on delete cascade, -- 채팅에 뜨는 투표 카드
    title      varchar(200) not null,
    multiple   boolean      not null default false, -- 복수 선택
    anonymous  boolean      not null default false, -- 익명
    closes_at  timestamptz,
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now()
);

create table vote_options (
    id       bigint generated always as identity primary key,
    vote_id  bigint       not null references votes (id) on delete cascade,
    label    varchar(200) not null,
    position int          not null
);
create index idx_vote_options_vote on vote_options (vote_id);

create table vote_responses (
    option_id bigint      not null references vote_options (id) on delete cascade,
    user_id   bigint      not null references users (id) on delete cascade,
    vote_id   bigint      not null references votes (id) on delete cascade, -- 집계·단일 선택 확인용
    voted_at  timestamptz not null default now(),
    primary key (option_id, user_id)
);
create index idx_vote_responses_vote on vote_responses (vote_id, user_id);
```
