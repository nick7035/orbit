# V31 할 일 제출 첨부 파일·브랜치

원본: `backend/src/main/resources/db/migration/V31__task_submission_files.sql` · 설계: `docs/할일검토.md`

바뀐 테이블: `task_events` (`branch` 추가), 새 테이블 `task_event_files` (제출에 붙인 팀 클라우드 파일)

```sql
-- 할 일 제출 내용 보강 (설계: docs/할일검토.md)
-- 제출할 때 한 일 설명(필수)에 더해 GitHub 브랜치와 첨부 파일(팀 클라우드 파일)을 남겨요.
-- 첨부 파일 자체는 팀 클라우드 "할 일 제출" 폴더에 올라가고, 여기에는 어떤 제출에 붙었는지만 남겨요.

alter table task_events add column branch varchar(200);

create table task_event_files (
    event_id bigint not null references task_events (id) on delete cascade,
    file_id  bigint not null references files (id) on delete cascade,
    primary key (event_id, file_id)
);
create index idx_task_event_files_file on task_event_files (file_id);

comment on column task_events.branch is '제출할 때 적은 GitHub 브랜치 (예: feature/login). 없으면 null';
comment on table task_event_files is '할 일 제출에 붙인 파일 (팀 클라우드 files). 파일을 영구 삭제하면 같이 지워져요';
comment on column task_event_files.event_id is '제출 기록 (task_events.id)';
comment on column task_event_files.file_id is '첨부 파일 (files.id)';
```
