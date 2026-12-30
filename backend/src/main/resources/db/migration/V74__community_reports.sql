-- 커뮤니티 신고 · 운영자 숨기기

-- 운영자가 숨긴 질문. 값이 있으면 쓴 사람과 운영자에게만 내용이 보여요
alter table community.recipe_comments add column hidden_at timestamptz;

create table community.recipe_reports (
    id          bigint generated always as identity primary key,
    recipe_id   bigint not null references community.recipes (id) on delete cascade,
    comment_id  bigint,                                            -- null 이면 레시피 신고
    reporter_id bigint not null references orbit.users (id) on delete cascade,
    reason      varchar(10) not null check (reason in ('SPAM', 'SECRET', 'ABUSE', 'OTHER')),
    note        varchar(200),
    closed_at   timestamptz,
    closed_by   bigint references orbit.users (id) on delete set null,
    created_at  timestamptz not null default now(),
    -- 질문 신고는 같은 레시피의 질문만 (comment_id 가 null 이면 검사 안 함, MATCH SIMPLE)
    foreign key (comment_id, recipe_id) references community.recipe_comments (id, recipe_id) on delete cascade
);
-- 같은 사람이 같은 대상을 처리 전에 또 신고하지 않게 (null 끼리도 같다고 봐요, PG15+)
create unique index recipe_reports_open_key on community.recipe_reports (reporter_id, recipe_id, comment_id)
    nulls not distinct where closed_at is null;
create index recipe_reports_recipe_idx on community.recipe_reports (recipe_id, comment_id);
create index recipe_reports_comment_idx on community.recipe_reports (comment_id) where comment_id is not null;
create index recipe_reports_open_idx on community.recipe_reports (created_at desc) where closed_at is null;

comment on table community.recipe_reports is '레시피 · 질문 신고. 모이기만 하고, 숨기기는 운영자가 직접 해요';
comment on column community.recipe_reports.comment_id is '질문 신고면 질문 번호, 레시피 신고면 null';
comment on column community.recipe_reports.reporter_id is '신고한 사람. 어디에도 내보내지 않아요 (운영자에게도)';
comment on column community.recipe_reports.closed_at is '운영자가 처리한 때 (숨기거나 넘김). null 이면 처리 전';
comment on column community.recipe_comments.hidden_at is '운영자가 숨긴 때. 값이 있으면 쓴 사람과 운영자에게만 내용이 보여요';
comment on column community.recipes.hidden_at is '운영자가 숨긴 때. 값이 있으면 쓴 사람과 운영자에게만 보여요';
