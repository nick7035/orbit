-- 채팅방 참여 멤버 지정 (특정 팀원만 참여하는 비공개 채팅방)
-- is_private = false(기본): 팀원 전체가 참여해요 (기본 방 "팀 대화"·기존 방·회의 채팅)
-- is_private = true: chat_room_members 에 있는 팀원만 이 방을 보고 대화해요.
-- Flyway 를 끈 공용 DB 에서 손으로 여러 번 실행해도 안전하게 if not exists 로 만들었어요.

alter table chat_rooms add column if not exists is_private boolean not null default false;

create table if not exists chat_room_members (
    room_id  bigint      not null references chat_rooms (id) on delete cascade,
    user_id  bigint      not null references users (id) on delete cascade,
    added_at timestamptz not null default now(),
    primary key (room_id, user_id)
);
create index if not exists idx_chat_room_members_user on chat_room_members (user_id);

comment on column chat_rooms.is_private is '지정 멤버 전용 방 여부 (false: 팀원 전체, true: chat_room_members 만)';
comment on table chat_room_members is '지정 멤버 채팅방 참여자';
comment on column chat_room_members.room_id is '채팅방 (chat_rooms.id)';
comment on column chat_room_members.user_id is '참여 팀원 (users.id)';
comment on column chat_room_members.added_at is '참여 시각';
