# V5 ④ 팀 클라우드

원본: `backend/src/main/resources/db/migration/V5__cloud.sql`

테이블 5개: `folders`, `files`, `file_versions`, `file_comments`, `task_files`

```sql
-- ④ 팀 클라우드
-- 실제 파일은 S3 에 두고, DB 에는 저장 위치(storage_key)만 적어요.

create table folders (
    id         bigint generated always as identity primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    parent_id  bigint       references folders (id) on delete cascade, -- null 이면 최상위
    name       varchar(100) not null,
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now()
);
create index idx_folders_team on folders (team_id, parent_id);

create table files (
    id                 bigint generated always as identity primary key,
    team_id            bigint       not null references teams (id) on delete cascade,
    folder_id          bigint       references folders (id) on delete set null,
    name               varchar(255) not null,
    current_version_id bigint,                              -- 아래에서 file_versions 를 만든 뒤 FK 연결
    ai_summary         text,                                -- AI 세 줄 요약
    ai_tags            jsonb,
    uploaded_by        bigint       references users (id) on delete set null,
    created_at         timestamptz  not null default now(),
    deleted_at         timestamptz                          -- 휴지통 (30일 뒤 삭제)
);
create index idx_files_team    on files (team_id, folder_id) where deleted_at is null;
create index idx_files_trashed on files (deleted_at) where deleted_at is not null;

create table file_versions (
    id          bigint generated always as identity primary key,
    file_id     bigint       not null references files (id) on delete cascade,
    version_no  int          not null,
    storage_key varchar(500) not null,                     -- S3 키
    size_bytes  bigint       not null,                     -- 팀 사용 용량 계산
    mime_type   varchar(100),
    uploaded_by bigint       references users (id) on delete set null,
    created_at  timestamptz  not null default now(),
    unique (file_id, version_no)
);

alter table files
    add constraint fk_files_current_version
    foreign key (current_version_id) references file_versions (id) on delete set null;

create table file_comments (
    id         bigint generated always as identity primary key,
    file_id    bigint      not null references files (id) on delete cascade,
    user_id    bigint      references users (id) on delete set null,
    content    text        not null,
    created_at timestamptz not null default now(),
    deleted_at timestamptz
);
create index idx_file_comments_file on file_comments (file_id);

-- 할 일 카드 ↔ 파일
create table task_files (
    task_id bigint not null references tasks (id) on delete cascade,
    file_id bigint not null references files (id) on delete cascade,
    primary key (task_id, file_id)
);
create index idx_task_files_file on task_files (file_id);
```
