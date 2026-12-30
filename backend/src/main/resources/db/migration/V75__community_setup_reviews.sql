-- MCP · skill · 플러그인 설정의 운영자 확인
-- 확인 결과를 "내용의 지문"으로 따로 저장해요. 레시피를 고쳐도 설정 행은 새로 들어가지만 같은 내용이면 결과가 이어져요.

-- 지문 = 종류 · 내용 · 링크의 SHA-256. 서버 Java 는 계산하지 않고 이 함수만 불러요
create function community.setup_review_key(kind text, content text, url text) returns varchar
    language sql immutable parallel safe
    return encode(sha256(convert_to(json_build_array(kind, content, url)::text, 'UTF8')), 'hex');

create table community.recipe_setup_reviews (
    recipe_id   bigint not null references community.recipes (id) on delete cascade,
    review_key  varchar(64) not null check (review_key ~ '^[0-9a-f]{64}$'),
    status      varchar(10) not null check (status in ('APPROVED', 'REJECTED')),
    reason      varchar(200),
    reviewed_by bigint references orbit.users (id) on delete set null,
    reviewed_at timestamptz not null default now(),
    primary key (recipe_id, review_key),
    constraint recipe_setup_reviews_reason_check check (
        (status = 'REJECTED') = (reason is not null)
        and (reason is null or (btrim(reason) <> '' and reason !~ '[\r\n]')))
);
create index recipe_setup_reviews_status_idx on community.recipe_setup_reviews (status, reviewed_at desc);

comment on function community.setup_review_key(text, text, text) is '설정의 확인 지문. 종류 · 내용 · 링크의 SHA-256 (소문자 16진수 64자리)';
comment on table community.recipe_setup_reviews is '운영자가 확인한 설정(MCP · SKILL · PLUGIN)의 결과. 행이 없으면 확인 대기';
comment on column community.recipe_setup_reviews.review_key is '확인한 내용의 지문. 내용 · 링크 · 종류가 바뀌면 다른 지문이라 다시 확인 대기';
comment on column community.recipe_setup_reviews.status is 'APPROVED 공개 | REJECTED 그 칸만 계속 가림';
comment on column community.recipe_setup_reviews.reason is '거절 이유 한 줄(줄바꿈 없음). 거절일 때만 있고 작성자에게 보여요';
comment on column community.recipe_setup_reviews.reviewed_by is '확인한 운영자. 어디에도 내보내지 않아요';
