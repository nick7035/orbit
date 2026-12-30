-- 채팅에 올린 파일이 이미 팀 클라우드에 있는 파일과 같은지 제목 대신 내용으로 봐요 (SHA-256, 16진수 64자)
-- 예전에 올린 파일은 비워 두고, 크기가 같은 파일이 올라올 때 서버가 채워요
alter table file_versions add column content_hash varchar(64);
create index idx_file_versions_content_hash on file_versions (content_hash) where content_hash is not null;
