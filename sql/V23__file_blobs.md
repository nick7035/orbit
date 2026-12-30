# V23 ③ 팀 클라우드: 파일 내용을 공용 DB 에 저장

원본: `backend/src/main/resources/db/migration/V23__file_blobs.sql`

새 테이블: `file_blobs` (파일 하나), `file_blob_chunks` (그 파일의 내용 조각, 1MB 씩)

- 전에는 파일 내용이 서버를 켠 PC 의 `data/uploads` 폴더에만 있어서, 다른 팀원 PC 에서 열면 사진·파일이 깨졌어요.
- 이제 내용을 DB 에 넣어서 어느 팀원 서버에서 열어도 같은 파일이 보여요.
- 큰 파일(동영상 등)도 1MB 조각으로 나눠 쓰고 읽어서 서버 메모리를 많이 쓰지 않아요. 동영상 앞뒤 이동도 필요한 조각만 읽어요.
- `size_bytes` 는 조각을 다 쓴 뒤에 적어요. 비어 있으면 쓰다 멈춘 것이라 없는 파일로 봐요.
- 표가 아직 없는 DB 에서는 예전처럼 PC 폴더에 저장해요.
- 표가 생긴 뒤 서버를 켜면, 그 PC 폴더에만 있던 예전 파일을 공용 DB 로 자동으로 올려요 (`STORAGE_SHARE_LOCAL=false` 로 끌 수 있어요).

```sql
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

alter table file_blob_chunks alter column data set storage external;
```
