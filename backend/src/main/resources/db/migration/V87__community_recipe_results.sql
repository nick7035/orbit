-- "이 설계도로 만들었어요": 설계도를 발사한 사람이 올린 결과물
create table community.recipe_results (
    id         bigint generated always as identity primary key,
    recipe_id  bigint not null references community.recipes (id) on delete cascade,
    author_id  bigint not null references community.community_profiles (user_id) on delete cascade,
    site_url   varchar(500) not null,
    note       varchar(100) not null,
    hidden_at  timestamptz,                 -- 운영자가 숨긴 때
    deleted_at timestamptz,                 -- 숨긴 것을 쓴 사람이 지운 때 (안 숨긴 것은 줄을 바로 지워요)
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (recipe_id, author_id),          -- 한 설계도에 한 사람 1개
    unique (id, recipe_id)                  -- 신고 외래 키용
);
create index recipe_results_list_idx on community.recipe_results (recipe_id, id desc)
    where hidden_at is null and deleted_at is null;

comment on table community.recipe_results is '설계도를 발사한 사람이 올린 결과물 (사이트 주소 + 한 줄 소개). 한 설계도에 한 사람 1개';
comment on column community.recipe_results.hidden_at is '운영자가 숨긴 때. 값이 있으면 쓴 사람과 운영자에게만 보여요';
comment on column community.recipe_results.deleted_at is '숨긴 결과물을 쓴 사람이 지운 때. 줄을 남겨 다시 올리기를 막아요';

-- 신고: 설계도 · 질문 · 결과물 셋 중 하나
alter table community.recipe_reports add column result_id bigint;
alter table community.recipe_reports
    add constraint recipe_reports_result_fkey foreign key (result_id, recipe_id)
        references community.recipe_results (id, recipe_id) on delete cascade,
    add constraint recipe_reports_target_check check (comment_id is null or result_id is null);
drop index community.recipe_reports_open_key;
create unique index recipe_reports_open_key
    on community.recipe_reports (reporter_id, recipe_id, comment_id, result_id)
    nulls not distinct where closed_at is null;
create index recipe_reports_result_idx on community.recipe_reports (result_id) where result_id is not null;

comment on column community.recipe_reports.result_id is '결과물 신고면 결과물 번호. comment_id 와 result_id 가 둘 다 null 이면 설계도 신고';
