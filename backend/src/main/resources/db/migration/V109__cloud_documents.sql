-- 개인 공간의 문서: 클라우드의 .md 파일을 앱에서 쓰고 고쳐요. 설계: docs/개인공간-문서-설계.md 4장

-- 자동 저장마다 버전이 쌓이지 않게, 이어서 쓴 30분은 버전 하나를 바꿔 써요
alter table orbit.file_versions add column edit_started_at timestamptz;
comment on column orbit.file_versions.edit_started_at is '문서 화면에서 이 버전을 쓰기 시작한 때. 비어 있으면 올린 버전이라 내용을 바꾸지 않아요';

-- 버전의 내용을 바꾸면 옛 내용은 1시간 뒤에 지워요 (그때 ZIP 을 만들거나 내려받던 요청이 깨지지 않게)
create table orbit.retired_blobs (
    storage_key  varchar(500) primary key,
    delete_after timestamptz  not null
);
create index idx_retired_blobs_delete_after on orbit.retired_blobs (delete_after);
comment on table orbit.retired_blobs is '더 쓰지 않는 파일 내용. delete_after 가 지나면 저장소에서 지우고 이 줄도 지워요';
comment on column orbit.retired_blobs.storage_key is '저장 위치 (file_versions.storage_key 였던 값)';
comment on column orbit.retired_blobs.delete_after is '이때부터 지워도 돼요';
