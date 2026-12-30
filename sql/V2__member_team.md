# V2 ① 회원·팀

원본: `backend/src/main/resources/db/migration/V2__member_team.sql`

테이블 5개: `users`, `user_oauth_accounts`, `teams`, `team_members`, `team_invites`

```sql
-- ① 회원·팀
-- ERD: docs/erd/orbit-erd.html

create table users (
    id                bigint generated always as identity primary key,
    email             varchar(255) not null unique,
    password_hash     varchar(255),                       -- 소셜 로그인만 쓰면 null
    name              varchar(100) not null,
    avatar_url        varchar(500),
    dnd_start         time,                               -- 방해 금지 시작
    dnd_end           time,                               -- 방해 금지 끝
    dnd_allow_mention boolean      not null default true, -- 방해 금지 중에도 멘션은 받기
    created_at        timestamptz  not null default now(),
    updated_at        timestamptz  not null default now()
);

create table user_oauth_accounts (
    id               bigint generated always as identity primary key,
    user_id          bigint       not null references users (id) on delete cascade,
    provider         varchar(20)  not null check (provider in ('GOOGLE', 'GITHUB')),
    provider_user_id varchar(255) not null,
    access_token_enc text,                                -- 암호화해서 저장 (GitHub 연동용)
    created_at       timestamptz  not null default now(),
    unique (provider, provider_user_id)
);
create index idx_user_oauth_accounts_user on user_oauth_accounts (user_id);

create table teams (
    id                 bigint generated always as identity primary key,
    name               varchar(100) not null,
    project_name       varchar(100),
    intro              varchar(200),                      -- 한 줄 소개
    template           varchar(20)  not null check (template in ('STUDY', 'DEV', 'CONTEST', 'BLANK')),
    final_deadline     date,
    sprint_length_days int          not null default 7 check (sprint_length_days > 0),
    features           jsonb        not null default '{}', -- 켜진 기능 (템플릿 기본값에서 시작)
    next_task_number   int          not null default 1,    -- 할 일 카드 #번호 발급용
    created_by         bigint       references users (id) on delete set null,
    created_at         timestamptz  not null default now()
);

create table team_members (
    team_id      bigint      not null references teams (id) on delete cascade,
    user_id      bigint      not null references users (id) on delete cascade,
    role         varchar(10) not null default 'MEMBER' check (role in ('LEADER', 'MEMBER')),
    hidden_menus jsonb       not null default '[]',       -- 나에게만 숨긴 사이드바 메뉴
    joined_at    timestamptz not null default now(),
    primary key (team_id, user_id)
);
create index idx_team_members_user on team_members (user_id);

create table team_invites (
    id         bigint generated always as identity primary key,
    team_id    bigint      not null references teams (id) on delete cascade,
    token      varchar(64) not null unique,
    created_by bigint      references users (id) on delete set null,
    expires_at timestamptz not null,
    created_at timestamptz not null default now()
);
create index idx_team_invites_team on team_invites (team_id);
```
