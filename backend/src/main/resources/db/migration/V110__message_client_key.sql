-- 저장은 됐는데 답만 끊긴 메시지를 "다시 보내기" 했을 때 두 번 저장되지 않게, 화면이 만든 번호를 같이 적어요
alter table orbit.chat_messages add column client_key varchar(64);
alter table orbit.dm_messages add column client_key varchar(64);
create unique index uq_chat_messages_client_key on orbit.chat_messages (room_id, sender_id, client_key) where client_key is not null;
create unique index uq_dm_messages_client_key on orbit.dm_messages (thread_id, sender_id, client_key) where client_key is not null;
comment on column orbit.chat_messages.client_key is '화면이 메시지마다 만드는 번호. 같은 번호로 다시 보내면 새로 저장하지 않아요. 예전 화면은 비워요';
comment on column orbit.dm_messages.client_key is '화면이 메시지마다 만드는 번호. 같은 번호로 다시 보내면 새로 저장하지 않아요. 예전 화면은 비워요';
