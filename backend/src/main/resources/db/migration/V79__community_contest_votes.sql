-- 커뮤니티 콘테스트 투표: 마감 뒤 투표 기간에 월드컵으로 고른 우승작 1개를 저장하고,
-- 회차마다 수상자를 뽑는 방식(운영자만 · 유저만 · 합산 · 따로)을 정해요. 설계: docs/커뮤니티-콘테스트-투표-설계.md

alter table community.contests
    add column judging      varchar(10) not null default 'ADMIN',
    add column vote_ends_at timestamptz,
    add column user_weight  smallint not null default 50;

alter table community.contests
    add constraint contests_judging_check check (judging in ('ADMIN', 'USER', 'MIXED', 'SPLIT')),
    add constraint contests_user_weight_check check (user_weight between 0 and 100),
    -- 운영자만 뽑으면 투표 기간이 없고, 투표가 있으면 마감 뒤에 끝나요
    add constraint contests_vote_check check (
        (judging = 'ADMIN' and vote_ends_at is null) or (judging <> 'ADMIN' and vote_ends_at > ends_at));

-- 발표는 투표까지 끝난 뒤에
alter table community.contests drop constraint contests_announce_check;
alter table community.contests add constraint contests_announce_check
    check (announced_at is null or announced_at >= coalesce(vote_ends_at, ends_at));

comment on column community.contests.judging is '수상자 뽑는 방식: ADMIN 운영자만 · USER 유저 투표만 · MIXED 합산 · SPLIT 유저상과 운영자상 따로';
comment on column community.contests.vote_ends_at is '투표(월드컵)가 끝나는 때. 마감(ends_at)부터 이때까지 투표 중. ADMIN 이면 비어 있어요';
comment on column community.contests.user_weight is 'MIXED 에서 유저 점수 비율(%). 나머지는 운영자 점수';

-- MIXED · SPLIT 에서 운영자가 매기는 점수
alter table community.contest_entries
    add column admin_score smallint check (admin_score between 0 and 100);
comment on column community.contest_entries.admin_score is '운영자 점수 0~100 (MIXED · SPLIT). 안 매겼으면 비어 있어요';

create table community.contest_votes (
    contest_id bigint not null references community.contests (id) on delete cascade,
    user_id    bigint not null references orbit.users (id) on delete cascade,
    recipe_id  bigint not null,
    voted_at   timestamptz not null default now(),
    primary key (contest_id, user_id),
    -- 참가작에만 투표. 참가가 빠지면(레시피 삭제) 표도 같이 사라져요
    constraint contest_votes_entry_fkey foreign key (contest_id, recipe_id)
        references community.contest_entries (contest_id, recipe_id) on delete cascade
);
create index contest_votes_recipe_idx on community.contest_votes (contest_id, recipe_id);
comment on table community.contest_votes is '월드컵 투표: 한 사람이 한 회차에 고른 우승작 1개. 다시 하면 덮어써요';
