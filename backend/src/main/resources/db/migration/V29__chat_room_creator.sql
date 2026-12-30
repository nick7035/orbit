-- 채팅방을 만든 사람 (만든 사람과 팀장·관리자가 채팅방을 지울 수 있어요)
-- 예전에 만든 방은 비어 있어요 (팀장·관리자만 지울 수 있어요)
alter table chat_rooms add column created_by bigint references users (id) on delete set null;

comment on column chat_rooms.created_by is '채팅방을 만든 사람 (users.id). 예전 방은 null';
