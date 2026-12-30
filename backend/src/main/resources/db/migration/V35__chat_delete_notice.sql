-- 팀 대화 지운 사람 + 팀 공지
-- 1) 남의 메시지를 지우면 누가 지웠는지 남겨요 (팀장은 관리자·팀원 글, 관리자는 팀원 글을 지울 수 있어요)
--    예전에 지운 메시지·내가 지운 내 메시지는 비어 있어요
alter table chat_messages add column deleted_by bigint references users (id) on delete set null;

comment on column chat_messages.deleted_by is '남의 메시지를 지운 사람 (users.id). 내가 지운 내 글·예전 글은 null';

-- 2) 팀 공지: 팀장·관리자가 쓰고, 팀 대화·할 일 보드 위에 띠로 보여요
create table team_notices (
    id                bigint generated always as identity primary key,
    team_id           bigint       not null references teams (id) on delete cascade,
    author_id         bigint       references users (id) on delete set null,
    title             varchar(100) not null,
    body              text         not null default '' check (char_length(body) <= 5000),
    must_read         boolean      not null default false,
    pinned            boolean      not null default true,
    source_message_id bigint       references chat_messages (id) on delete set null,
    created_at        timestamptz  not null default now(),
    updated_at        timestamptz  not null default now()
);

create index idx_team_notices_team on team_notices (team_id, pinned desc, created_at desc);

comment on table team_notices is '팀 공지. 팀장·관리자가 써요. 고정(pinned)된 최신 공지가 팀 대화·할 일 보드 위에 떠요';
comment on column team_notices.author_id is '쓴 사람 (users.id). 탈퇴하면 null';
comment on column team_notices.title is '제목 (100자까지)';
comment on column team_notices.body is '내용 (5000자까지)';
comment on column team_notices.must_read is '필독: 팀원이 "확인했어요"를 누르고, 팀장·관리자가 누가 확인했는지 봐요';
comment on column team_notices.pinned is '고정: 팀 대화·할 일 보드 위 띠에 보여요';
comment on column team_notices.source_message_id is '채팅 메시지에서 "공지로 올리기"로 만들었으면 그 메시지 (chat_messages.id)';

-- 3) 공지 확인 기록 (필독 공지의 "확인했어요")
create table team_notice_reads (
    notice_id bigint      not null references team_notices (id) on delete cascade,
    user_id   bigint      not null references users (id) on delete cascade,
    read_at   timestamptz not null default now(),
    primary key (notice_id, user_id)
);

comment on table team_notice_reads is '공지 확인 기록: 누가 언제 "확인했어요"를 눌렀는지';
