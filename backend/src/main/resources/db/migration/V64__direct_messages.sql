-- 1:1 대화 (대화 팝업)
-- 대화는 팀별이 아니라 사람별로 하나예요. 내용은 당사자 둘만 봐요.
-- Flyway 를 끈 공용 DB 에서 손으로 여러 번 실행해도 안전하게 if not exists 로 만들었어요.

create table if not exists dm_threads (
    id              bigint generated always as identity primary key,
    user_low_id     bigint      not null references users (id) on delete cascade,
    user_high_id    bigint      not null references users (id) on delete cascade,
    last_message_id bigint      not null default 0,
    last_at         timestamptz,
    created_at      timestamptz not null default now(),
    constraint dm_threads_order check (user_low_id < user_high_id),
    constraint dm_threads_pair  unique (user_low_id, user_high_id)
);

create table if not exists dm_members (
    thread_id    bigint not null references dm_threads (id) on delete cascade,
    user_id      bigint not null references users (id) on delete cascade,
    last_read_id bigint not null default 0,
    hidden_id    bigint not null default 0,
    primary key (thread_id, user_id)
);
create index if not exists idx_dm_members_user on dm_members (user_id);

create table if not exists dm_messages (
    id         bigint generated always as identity primary key,
    thread_id  bigint      not null references dm_threads (id) on delete cascade,
    sender_id  bigint      not null references users (id) on delete cascade,
    body       text        not null default '',
    file_key   text,
    file_name  varchar(255),
    file_mime  varchar(100),
    file_size  bigint,
    file_kind  varchar(10) check (file_kind in ('IMAGE', 'FILE')),
    created_at timestamptz not null default now(),
    constraint dm_messages_not_empty check (body <> '' or file_key is not null),
    constraint dm_messages_file check (
        (file_key is null) = (file_kind is null) and (file_key is null) = (file_name is null)
        and (file_key is null) = (file_mime is null) and (file_key is null) = (file_size is null))
);
create index if not exists idx_dm_messages_thread on dm_messages (thread_id, id desc);

comment on table dm_threads is '1:1 대화방. 두 사람에 하나';
comment on column dm_threads.id is '대화방 번호';
comment on column dm_threads.user_low_id is '두 사람 중 작은 회원 id (users.id)';
comment on column dm_threads.user_high_id is '두 사람 중 큰 회원 id (users.id)';
comment on column dm_threads.last_message_id is '마지막 메시지 번호 (dm_messages.id). 0 이면 메시지가 없어요';
comment on column dm_threads.last_at is '마지막 메시지 시각';
comment on column dm_threads.created_at is '대화방을 만든 시각';

comment on table dm_members is '1:1 대화방의 사람별 상태 (읽음·숨기기)';
comment on column dm_members.thread_id is '대화방 (dm_threads.id)';
comment on column dm_members.user_id is '당사자 (users.id)';
comment on column dm_members.last_read_id is '여기까지 읽었어요 (dm_messages.id)';
comment on column dm_members.hidden_id is '목록에서 숨길 때의 마지막 메시지 번호. 더 새 메시지가 오면 다시 보여요';

comment on table dm_messages is '1:1 메시지';
comment on column dm_messages.id is '메시지 번호';
comment on column dm_messages.thread_id is '대화방 (dm_threads.id)';
comment on column dm_messages.sender_id is '보낸 사람 (users.id)';
comment on column dm_messages.body is '글. 파일만 보냈으면 비어 있어요';
comment on column dm_messages.file_key is '파일 저장 위치 (StorageService 의 storage_key)';
comment on column dm_messages.file_name is '파일 이름';
comment on column dm_messages.file_mime is '파일 형식';
comment on column dm_messages.file_size is '파일 크기 (바이트)';
comment on column dm_messages.file_kind is 'IMAGE(사진, 화면에서 바로 보기) / FILE(내려받기)';
comment on column dm_messages.created_at is '보낸 시각';
