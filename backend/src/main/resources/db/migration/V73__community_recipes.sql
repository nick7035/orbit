-- 커뮤니티 1차: 레시피(결과물 + 만든 과정). 설계: docs/커뮤니티-1차-설계.md

-- 커뮤니티에서만 쓰는 이름. 실명·이메일은 orbit.users 에만 있어요
create table community.community_profiles (
    user_id    bigint primary key references orbit.users (id) on delete cascade,
    nickname   varchar(20) not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);
-- 대소문자만 다른 이름도 같은 이름으로 봐요
create unique index community_profiles_nickname_key on community.community_profiles (lower(nickname));

create table community.recipes (
    id              bigint generated always as identity primary key,
    author_id       bigint not null references community.community_profiles (user_id) on delete cascade,
    title           varchar(80) not null,
    site_url        varchar(500),
    repo_url        varchar(500),
    tools           text[] not null,
    models          text[] not null,
    stacks          text[] not null default '{}',
    effort          varchar(10) check (effort in ('LOW', 'MEDIUM', 'HIGH', 'MAX')),
    plan            varchar(20) check (plan in ('SUBSCRIPTION', 'API', 'FREE')),
    cost_note       varchar(100),
    duration_note   varchar(40),
    prompt_count    int check (prompt_count between 1 and 100000),
    experience      varchar(20) check (experience in ('FIRST', 'SOME', 'DEVELOPER')),
    workflow        varchar(2000),
    deploy_note     varchar(1000),
    env_names       varchar(1000),
    stuck_note      varchar(2000),
    stuck_bad       varchar(4000),
    stuck_fixed     varchar(4000),
    hidden_at       timestamptz,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    constraint recipes_tools_check check (cardinality(tools) between 1 and 10),
    constraint recipes_models_check check (cardinality(models) between 1 and 10),
    constraint recipes_stacks_check check (cardinality(stacks) <= 20)
);
create index recipes_new_idx on community.recipes (id desc) where hidden_at is null;
create index recipes_author_idx on community.recipes (author_id);
create index recipes_tools_idx on community.recipes using gin (tools);
comment on column community.recipes.hidden_at is '운영자가 숨긴 때. 값이 있으면 쓴 사람에게만 보여요';

create table community.recipe_prompts (
    recipe_id   bigint not null references community.recipes (id) on delete cascade,
    position    int not null check (position between 1 and 50),
    body        text not null check (char_length(body) between 1 and 10000),
    result_note varchar(500),
    primary key (recipe_id, position)
);

create table community.recipe_setups (
    recipe_id bigint not null references community.recipes (id) on delete cascade,
    position  int not null check (position between 1 and 30),
    kind      varchar(20) not null
              check (kind in ('MCP', 'SKILL', 'RULE_FILE', 'SUBAGENT', 'PLUGIN', 'DESIGN_DOC', 'REFERENCE')),
    name      varchar(100) not null,
    note      varchar(500),
    content   text check (char_length(content) <= 30000),
    url       varchar(500),
    source    varchar(200),
    primary key (recipe_id, position)
);

-- 올리기 화면에서 먼저 올리고, 레시피를 저장할 때 recipe_id 를 채워요
create table community.recipe_images (
    id          bigint generated always as identity primary key,
    token       varchar(32) not null unique check (token ~ '^[0-9a-f]{32}$'),
    recipe_id   bigint references community.recipes (id) on delete cascade,
    position    int check (position between 1 and 8),
    uploaded_by bigint not null references orbit.users (id) on delete cascade,
    storage_key varchar(500) not null,
    mime_type   varchar(50) not null check (mime_type in ('image/png', 'image/jpeg', 'image/gif', 'image/webp')),
    size_bytes  bigint not null check (size_bytes > 0),
    created_at  timestamptz not null default now(),
    constraint recipe_images_attached_check check ((recipe_id is null) = (position is null))
);
create index recipe_images_recipe_idx on community.recipe_images (recipe_id, position);
create index recipe_images_unused_idx on community.recipe_images (uploaded_by, created_at) where recipe_id is null;

create table community.recipe_likes (
    recipe_id  bigint not null references community.recipes (id) on delete cascade,
    user_id    bigint not null references orbit.users (id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (recipe_id, user_id)
);
create index recipe_likes_user_idx on community.recipe_likes (user_id);

create table community.recipe_saves (
    recipe_id  bigint not null references community.recipes (id) on delete cascade,
    user_id    bigint not null references orbit.users (id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (recipe_id, user_id)
);
create index recipe_saves_user_idx on community.recipe_saves (user_id, created_at desc);

create table community.recipe_comments (
    id         bigint generated always as identity primary key,
    recipe_id  bigint not null references community.recipes (id) on delete cascade,
    parent_id  bigint,
    author_id  bigint not null references community.community_profiles (user_id) on delete cascade,
    body       varchar(1000) not null,
    deleted_at timestamptz,
    created_at timestamptz not null default now(),
    constraint recipe_comments_body_check check ((deleted_at is null) = (body <> '')),
    unique (id, recipe_id),
    -- 답글은 같은 레시피의 질문에만 달려요
    foreign key (parent_id, recipe_id) references community.recipe_comments (id, recipe_id) on delete cascade
);
create index recipe_comments_recipe_idx on community.recipe_comments (recipe_id, id);
create index recipe_comments_parent_idx on community.recipe_comments (parent_id);
