-- 팀 대화 답장: 어떤 메시지에 답한 글인지 (카카오톡 "답장"처럼 원래 메시지를 위에 작게 보여 줘요). 여러 번 실행해도 안전해요
alter table chat_messages add column if not exists reply_to_id bigint references chat_messages (id) on delete set null;

comment on column chat_messages.reply_to_id is '답장한 원래 메시지 (chat_messages.id). 답장이 아니면 null';
