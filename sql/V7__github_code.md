# V7 ⑥ GitHub·실시간 코딩

원본: `backend/src/main/resources/db/migration/V7__github_code.sql`

테이블 6개: `github_repos`, `github_commits`, `commit_coauthors`, `commit_tasks`, `code_documents`, `code_edit_stats`

```sql
-- ⑥ GitHub·실시간 코딩

create table github_repos (
    id             bigint generated always as identity primary key,
    team_id        bigint       not null unique references teams (id) on delete cascade, -- 팀당 저장소 1개
    owner          varchar(100) not null,
    name           varchar(100) not null,
    default_branch varchar(100) not null default 'main',
    connected_by   bigint       references users (id) on delete set null,               -- 리더
    last_synced_at timestamptz,
    created_at     timestamptz  not null default now()
);

create table github_commits (
    id             bigint generated always as identity primary key,
    repo_id        bigint       not null references github_repos (id) on delete cascade,
    sha            varchar(40)  not null,
    message        text         not null,
    author_user_id bigint       references users (id) on delete set null, -- Orbit 사용자와 매칭되면
    author_name    varchar(100),
    branch         varchar(100),
    committed_at   timestamptz  not null,
    unique (repo_id, sha)  -- 포크한 저장소끼리는 같은 sha 가 있을 수 있어서 저장소와 묶어요
);
create index idx_github_commits_repo on github_commits (repo_id, committed_at desc);

create table commit_coauthors (
    commit_id    bigint not null references github_commits (id) on delete cascade,
    user_id      bigint not null references users (id) on delete cascade,
    edited_lines int    not null default 0,
    primary key (commit_id, user_id)
);

-- 커밋 메시지의 #번호 ↔ 할 일 카드
create table commit_tasks (
    commit_id bigint      not null references github_commits (id) on delete cascade,
    task_id   bigint      not null references tasks (id) on delete cascade,
    action    varchar(10) not null default 'REF' check (action in ('REF', 'CLOSE')),
    primary key (commit_id, task_id)
);
create index idx_commit_tasks_task on commit_tasks (task_id);

create table code_documents (
    id         bigint generated always as identity primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    path       varchar(500) not null,
    yjs_state  bytea,                                      -- 동시 편집 상태
    updated_by bigint       references users (id) on delete set null,
    updated_at timestamptz  not null default now(),
    unique (team_id, path)
);

create table code_edit_stats (
    document_id  bigint not null references code_documents (id) on delete cascade,
    user_id      bigint not null references users (id) on delete cascade,
    day          date   not null,
    lines_edited int    not null default 0,
    primary key (document_id, user_id, day)
);
```
