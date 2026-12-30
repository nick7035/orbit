-- 비밀번호를 바꾸면 이미 발급한 출입증(JWT)을 끊어요. 출입증의 ver 가 이 숫자와 같아야 통과해요
-- 번호: 처음엔 V39 였는데, 마켓 작업물(V39)·사진(V40)과 겹쳐서 V41 로 옮겼어요. 여러 번 실행해도 괜찮아요 (if not exists)
alter table users add column if not exists token_version int not null default 0;
