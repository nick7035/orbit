-- 커뮤니티 콘테스트: 운영자가 열고 · 마감하고 · 수상작을 골라 발표해요. 설계: docs/커뮤니티-콘테스트-설계.md
-- 상태(예정 · 진행 중 · 심사 중 · 발표됨)는 칸에 두지 않고 시각으로 정해요.

create table community.contests (
    id           bigint generated always as identity primary key,
    title        varchar(80) not null,
    description  varchar(2000) not null default '',
    starts_at    timestamptz not null,
    ends_at      timestamptz not null,
    announced_at timestamptz,
    created_by   bigint references orbit.users (id) on delete set null,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    constraint contests_period_check check (ends_at > starts_at),
    -- 발표는 마감 뒤에만
    constraint contests_announce_check check (announced_at is null or announced_at >= ends_at)
);
create index contests_starts_idx on community.contests (starts_at desc);
comment on column community.contests.announced_at is '결과를 발표한 때. 비어 있으면 수상작이 남에게 안 보여요';

create table community.contest_entries (
    contest_id  bigint not null references community.contests (id) on delete restrict,
    recipe_id   bigint not null references community.recipes (id) on delete cascade,
    author_id   bigint not null references community.community_profiles (user_id) on delete cascade,
    award       varchar(20),
    award_order smallint check (award_order between 1 and 100),
    created_at  timestamptz not null default now(),
    primary key (contest_id, recipe_id),
    -- 한 회차에 한 사람당 1개
    constraint contest_entries_author_key unique (contest_id, author_id),
    constraint contest_entries_award_check check ((award is null) = (award_order is null))
);
create index contest_entries_contest_idx on community.contest_entries (contest_id, created_at desc);
-- 레시피가 나간 회차들 (카드 · 상세 표시, 다시 내기 검사)
create index contest_entries_recipe_idx on community.contest_entries (recipe_id);
comment on column community.contest_entries.author_id is '레시피의 쓴 사람. 한 회차 한 사람 1개를 DB 가 막게 적어 둬요';
