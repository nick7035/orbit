-- ⑥ 실시간 코딩 + GitHub 연동 (TeamHub 에서 옮겨 온 기능)
--
-- 1) 팀원마다 자기 GitHub 계정 연결 (user_oauth_accounts 의 GITHUB 행. 토큰은 암호화해서 저장)
-- 2) 팀 하나에 저장소 여러 개
-- 3) 코드 파일은 저장소·브랜치마다 따로 (GitHub 없이 쓰는 팀 코드 공간은 repo_id = null)
-- 4) 동시 편집(Yjs) 변경을 DB 에 순번대로 쌓아요.
--    팀원마다 자기 PC 에서 서버를 켜도(공용 DB) 순번은 DB 가 매기니까 꼬이지 않아요.

-- ── 1) GitHub 계정 ────────────────────────────────────────────
alter table user_oauth_accounts
    add column login      varchar(100),   -- GitHub 아이디 (예: octocat)
    add column avatar_url varchar(500),
    add column scopes     varchar(200),   -- 받은 권한 (repo, read:user)
    add column updated_at timestamptz not null default now();

-- 한 사람은 GitHub 계정을 하나만 연결해요
create unique index uq_user_oauth_accounts_user_provider on user_oauth_accounts (user_id, provider);

-- ── 2) 팀당 저장소 여러 개 ────────────────────────────────────
alter table github_repos drop constraint github_repos_team_id_key;
alter table github_repos add constraint uq_github_repos_team_repo unique (team_id, owner, name);
alter table github_repos add column sort_order int not null default 0;
create index idx_github_repos_team on github_repos (team_id, sort_order, id);

-- 저장소·브랜치마다 마지막으로 불러오거나 커밋한 GitHub 커밋
create table code_branches (
    repo_id   bigint       not null references github_repos (id) on delete cascade,
    branch    varchar(100) not null,
    head_sha  varchar(40),
    synced_at timestamptz,
    primary key (repo_id, branch)
);

-- ── 3) 코드 파일 ──────────────────────────────────────────────
alter table code_documents drop constraint code_documents_team_id_path_key;
alter table code_documents
    add column repo_id    bigint       references github_repos (id) on delete cascade, -- null: GitHub 없이 쓰는 팀 코드 공간
    add column branch     varchar(100) not null default 'main',
    add column content    text         not null default '',   -- 마지막으로 저장된 내용
    add column content_sha varchar(40),                       -- content 의 지문(git blob sha). base_sha 와 다르면 고친 파일
    add column base_sha   varchar(40),                        -- GitHub 에 있는 내용의 지문(blob sha). null 이면 새 파일
    add column deleted    boolean      not null default false, -- 지운 파일. 커밋하면 GitHub 에서도 지워요
    add column conflict   boolean      not null default false, -- 불러오기 충돌 표시(<<<<<<<)가 들어 있어요
    add column created_at timestamptz  not null default now(),
    -- 동시 편집 세션: 시작 내용(live_base) + 그 뒤 변경(code_live_updates)
    add column live_rev   varchar(40)  not null default '',   -- 세션 번호. 서버가 파일을 통째로 바꾸면 새로 시작해요
    add column live_base  text         not null default '',
    add column live_seq   bigint       not null default 0,    -- 마지막으로 매긴 변경 순번
    add column saved_seq  bigint       not null default 0;    -- 이 순번까지 content 에 저장됐어요
alter table code_documents
    add constraint uq_code_documents_path unique nulls not distinct (team_id, repo_id, branch, path);
create index idx_code_documents_repo on code_documents (repo_id, branch);

-- 동시 편집 변경 (Yjs update). 세션이 새로 시작되면 지워요
create table code_live_updates (
    document_id bigint      not null references code_documents (id) on delete cascade,
    seq         bigint      not null,
    data        bytea       not null,
    user_id     bigint      references users (id) on delete set null,
    created_at  timestamptz not null default now(),
    primary key (document_id, seq)
);

-- 커밋 전에 이 파일을 고친 사람들 (커밋할 때 공동 작성자로 넣고 지워요)
create table code_doc_authors (
    document_id  bigint      not null references code_documents (id) on delete cascade,
    user_id      bigint      not null references users (id) on delete cascade,
    edits        int         not null default 0,
    last_edit_at timestamptz not null default now(),
    primary key (document_id, user_id)
);

-- 커밋 기록에 올린 사람(Orbit 사용자)을 남겨요
alter table github_commits add column committed_by bigint references users (id) on delete set null;
