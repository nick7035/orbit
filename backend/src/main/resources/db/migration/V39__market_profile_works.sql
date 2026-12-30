-- ⑩ 마켓: 직접 등록 작업물 (노션·드라이브·GitHub 링크, PDF·이미지 파일)
--
-- portfolios 는 Orbit 팀 프로젝트(team_id)에만 묶여 있어서 "✓ 인증" 으로 보여 줘요.
-- 그 밖의 작업물(외부에서 한 PPT·문서·개발 결과물)은 여기 profile_works 에 "직접 등록" 으로 따로 담아요.
-- 번호: 처음엔 V35 → V36 이었는데, develop 에 V35~V38 이 먼저 생겨서 V39 로 옮겼어요.

create table profile_works (
    id         bigint generated always as identity primary key,
    profile_id bigint       not null references market_profiles (id) on delete cascade,
    title      varchar(200) not null,
    summary    text,
    category   varchar(20)  check (category is null or category in ('DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING')),
    is_public  boolean      not null default true,
    sort_order int          not null default 0,
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now(),
    updated_at timestamptz  not null default now()
);
create index idx_profile_works_profile on profile_works (profile_id, sort_order, id);

-- 작업물 링크 (노션 페이지, 구글 드라이브 폴더, GitHub 저장소, Figma, 유튜브 …)
create table profile_work_links (
    id         bigint generated always as identity primary key,
    work_id    bigint        not null references profile_works (id) on delete cascade,
    title      varchar(100),
    url        varchar(1000) not null check (url ~* '^https?://'),
    kind       varchar(10)   not null default 'OTHER'
               check (kind in ('NOTION', 'DRIVE', 'GITHUB', 'FIGMA', 'YOUTUBE', 'OTHER')),
    sort_order int           not null default 0
);
create index idx_profile_work_links_work on profile_work_links (work_id, sort_order);

-- 작업물 파일 (이미지·PDF 는 바로 보기, 그 밖은 내려받기). 첫 이미지가 카드 표지가 돼요
create table profile_work_files (
    id          bigint generated always as identity primary key,
    work_id     bigint       not null references profile_works (id) on delete cascade,
    name        varchar(255) not null,
    storage_key varchar(500) not null,
    size_bytes  bigint       not null default 0,
    mime_type   varchar(100),
    created_at  timestamptz  not null default now()
);
create index idx_profile_work_files_work on profile_work_files (work_id, id);

comment on table profile_works is '마켓 프로필의 직접 등록 작업물 (Orbit 밖에서 한 작업, 인증 아님)';
comment on table profile_work_links is '작업물 링크: NOTION, DRIVE, GITHUB, FIGMA, YOUTUBE, OTHER';
comment on table profile_work_files is '작업물 파일 (이미지·PDF 는 바로 보기)';
