-- ③ 팀 클라우드: 문서 미리보기 (PPT·워드·엑셀 → PDF 변환 결과)
-- 파일 버전 하나마다 변환 결과 하나. 버전이 지워지면 함께 지워져요.
-- (V18~V21 은 알림·실시간 코딩·AI 요약이 먼저 써서 V22 예요)

create table file_previews (
    version_id  bigint       primary key references file_versions (id) on delete cascade,
    status      varchar(10)  not null check (status in ('PENDING', 'READY', 'FAILED')),
    storage_key varchar(500),                               -- 변환된 PDF 의 저장 위치 (READY 일 때)
    error       varchar(300),                               -- 실패 이유 (FAILED 일 때, 화면에 보여 줘요)
    created_at  timestamptz  not null default now(),
    updated_at  timestamptz  not null default now()
);

comment on table file_previews is '문서 미리보기: PPT·워드·엑셀을 PDF 로 바꾼 결과 (파일 버전마다 하나)';
comment on column file_previews.version_id is '파일 버전 (file_versions.id)';
comment on column file_previews.status is '변환 상태: PENDING(바꾸는 중), READY(완료), FAILED(실패)';
comment on column file_previews.storage_key is '변환된 PDF 저장 위치 (READY 일 때만)';
comment on column file_previews.error is '실패 이유 (FAILED 일 때만)';
comment on column file_previews.created_at is '변환 요청 시각';
comment on column file_previews.updated_at is '마지막으로 상태가 바뀐 시각';
