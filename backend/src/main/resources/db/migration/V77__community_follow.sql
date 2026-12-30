-- 따라 만들기(화면 글자는 "발사"): 커뮤니티 설계도 → Orbit 팀의 마일스톤 + 할 일 카드. 설계: docs/커뮤니티-따라만들기-설계.md

-- 1) 개인 공간 표시. 한 사람에 하나 (만든 사람 기준)
alter table orbit.teams add column personal boolean not null default false;
create unique index teams_personal_owner_key on orbit.teams (created_by) where personal;
comment on column orbit.teams.personal is '발사(따라 만들기)로 생기거나 직접 만든 개인 공간이면 true. 다른 사람을 초대할 수 없어요. 한 사람에 하나';

-- 2) 어느 설계도를 어느 팀 · 마일스톤으로 발사했는지
create table community.recipe_follows (
    id           bigint generated always as identity primary key,
    recipe_id    bigint references community.recipes (id) on delete set null,
    user_id      bigint not null references orbit.users (id) on delete cascade,
    team_id      bigint not null,      -- orbit.teams.id (외래 키 없음: community 밖으로는 orbit.users 만 걸어요)
    milestone_id bigint not null,      -- orbit.task_milestones.id (외래 키 없음)
    task_count   int    not null check (task_count between 0 and 31),  -- 작업 카드 30 + 설정 목록 카드 1
    created_at   timestamptz not null default now()
);
create index recipe_follows_user_idx on community.recipe_follows (user_id, created_at desc);
create index recipe_follows_recipe_idx on community.recipe_follows (recipe_id, user_id);
comment on table community.recipe_follows is '발사 기록. 하루 횟수 제한 · 10분 중복 · 발사한 사람 수에 써요. 팀 · 마일스톤을 지워도 줄은 남아요';
