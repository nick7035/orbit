# V22 ③ 팀 클라우드: 문서 미리보기

원본: `backend/src/main/resources/db/migration/V22__file_previews.sql`

새 테이블: `file_previews` (PPT·워드·엑셀을 PDF 로 바꾼 결과, 파일 버전마다 하나)

- 파일을 올리면 서버가 LibreOffice 로 PDF 를 만들어 저장해요. 미리보기는 그 PDF 를 보여 줘요.
- 상태: `PENDING`(바꾸는 중) → `READY`(완료) 또는 `FAILED`(실패, `error` 에 이유)
- 파일 버전이 지워지면(`on delete cascade`) 함께 지워져요.
- V18~V21 은 알림·실시간 코딩·AI 요약이 먼저 써서 V22 예요.

```sql
create table file_previews (
    version_id  bigint       primary key references file_versions (id) on delete cascade,
    status      varchar(10)  not null check (status in ('PENDING', 'READY', 'FAILED')),
    storage_key varchar(500),                               -- 변환된 PDF 의 저장 위치 (READY 일 때)
    error       varchar(300),                               -- 실패 이유 (FAILED 일 때, 화면에 보여 줘요)
    created_at  timestamptz  not null default now(),
    updated_at  timestamptz  not null default now()
);
```
