-- 폴더째 휴지통. 설계: docs/클라우드-폴더-삭제-드래그-설계.md 1장
alter table orbit.folders add column deleted_at timestamptz;
comment on column orbit.folders.deleted_at is '휴지통으로 옮긴 때 (null 이면 쓰는 중). 함께 지워진 하위 폴더 · 파일은 이 값이 모두 같아요';
create index idx_folders_trashed on orbit.folders (team_id) where deleted_at is not null;
