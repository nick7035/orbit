-- 설계도의 "역할 · 모델" 칸. 어느 AI 가 무슨 일을 맡았는지 줄마다 적어요. 설계: docs/커뮤니티-역할-모델-설계.md
create table community.recipe_roles (
    recipe_id bigint not null references community.recipes (id) on delete cascade,
    position  int not null check (position between 1 and 10),
    role      varchar(40) not null check (btrim(role) <> ''),
    tool      varchar(40),
    model     varchar(40),
    effort    varchar(10) check (effort in ('LOW', 'MEDIUM', 'HIGH', 'MAX')),
    note      varchar(200),
    primary key (recipe_id, position),
    constraint recipe_roles_who_check check (tool is not null or model is not null),
    -- null 은 통과하고 공백뿐인 글만 막아요
    constraint recipe_roles_blank_check check (btrim(tool) <> '' and btrim(model) <> '' and btrim(note) <> '')
);

comment on table community.recipe_roles is '설계도의 역할 줄. 2줄 이상이면 멀티 에이전트';
comment on column community.recipe_roles.position is '1부터 빈틈없이 (최대 10)';
comment on column community.recipe_roles.role is '역할 이름 (설계 · 검수 · 구현 …)';
comment on column community.recipe_roles.tool is 'AI 도구. 도구나 모델 중 하나는 있어야 해요';
comment on column community.recipe_roles.model is '모델 이름';
comment on column community.recipe_roles.effort is '생각 깊이: LOW | MEDIUM | HIGH | MAX';
comment on column community.recipe_roles.note is '한 줄 설명';
