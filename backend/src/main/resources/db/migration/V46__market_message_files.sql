-- 마켓 대화방에서 사진·영상 보내기: 메시지 하나에 파일 하나까지 붙여요.
-- 공용 DB 처럼 이 칸을 손으로 먼저 넣어 둔 DB 에서도 실패하지 않게 "if not exists" 로 만들어요 (sql/fix/V46_공용DB에_넣기.sql).
-- 파일 내용은 저장소(StorageService)에 두고, 여기에는 저장 위치와 이름·종류만 적어요.
-- 보기 주소는 서버가 서명한 주소(/api/market/message-files/{메시지 id}?token=…)라 대화방 참여자만 열 수 있어요.
alter table market_messages
    add column if not exists file_key  text,
    add column if not exists file_name varchar(255),
    add column if not exists file_mime varchar(100),
    add column if not exists file_size bigint,
    add column if not exists file_kind varchar(10) check (file_kind in ('IMAGE', 'VIDEO'));

comment on column market_messages.file_key  is '붙인 사진·영상의 저장 위치 (없으면 글만 있는 메시지)';
comment on column market_messages.file_name is '붙인 파일의 원래 이름';
comment on column market_messages.file_mime is '붙인 파일 종류 (파일 앞부분으로 확인한 값)';
comment on column market_messages.file_size is '붙인 파일 크기 (바이트)';
comment on column market_messages.file_kind is 'IMAGE(사진) / VIDEO(영상)';
