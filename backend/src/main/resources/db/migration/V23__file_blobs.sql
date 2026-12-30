-- ③ 팀 클라우드: 파일 내용을 공용 DB 에 저장
-- 전에는 파일 내용이 서버를 켠 PC 의 폴더(data/uploads)에만 있어서, 다른 팀원 PC 에서는 사진·파일이 깨졌어요.
-- 이제 내용을 1MB 조각으로 나눠 DB 에 넣어서, 어느 팀원 서버에서 열어도 같은 파일이 보여요.
-- storage_key 는 file_versions.storage_key, file_previews.storage_key 와 같은 값이에요.

create table file_blobs (
    storage_key varchar(500) primary key,
    size_bytes  bigint,                                     -- 다 쓴 뒤에 적어요. 비어 있으면 아직 쓰는 중(또는 쓰다 멈춤)
    created_at  timestamptz  not null default now()
);

create table file_blob_chunks (
    storage_key varchar(500) not null references file_blobs (storage_key) on delete cascade,
    chunk_no    int          not null,                      -- 0 부터. 마지막 조각만 1MB 보다 작아요
    data        bytea        not null,
    primary key (storage_key, chunk_no)
);

-- 사진·동영상·압축 파일은 이미 압축돼 있어서 다시 압축하지 않아요 (저장·읽기가 빨라요)
alter table file_blob_chunks alter column data set storage external;

comment on table file_blobs is '파일 내용 (공용 DB 저장). 내용은 file_blob_chunks 에 조각으로 있어요';
comment on column file_blobs.storage_key is '저장 위치 (file_versions.storage_key 등과 같은 값)';
comment on column file_blobs.size_bytes is '파일 크기 (바이트). 비어 있으면 아직 다 쓰지 않은 것';
comment on column file_blobs.created_at is '저장한 시각';
comment on table file_blob_chunks is '파일 내용 조각 (1MB 씩)';
comment on column file_blob_chunks.storage_key is '어느 파일의 조각인지 (file_blobs.storage_key)';
comment on column file_blob_chunks.chunk_no is '조각 순서 (0 부터)';
comment on column file_blob_chunks.data is '조각 내용';
