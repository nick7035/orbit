-- 마켓 관리자: 멈춘 게시물 삭제 + 상대방에게 띄우는 안내 창 (12/24)

-- 1) 처리 기록(market_admin_actions)에 삭제를 더해요
alter table market.market_admin_actions drop constraint market_admin_actions_action_check;
alter table market.market_admin_actions add constraint market_admin_actions_action_check
    check (action in ('STOP', 'RELEASE', 'HIDE', 'SHOW', 'RESOLVE', 'WARN', 'DISMISS', 'DELETE'));

-- 2) 관리자가 지운 서비스는 DELETED. 이미 시작한 외주가 가리키고 있어서 줄은 남겨 두고 어디에도 안 보여요
alter table market.services drop constraint services_status_check;
alter table market.services add constraint services_status_check check (status in ('DRAFT', 'PUBLISHED', 'PAUSED', 'DELETED'));
comment on column market.services.status is '상태: DRAFT(작성 중), PUBLISHED(판매 중), PAUSED(잠시 멈춤), DELETED(관리자가 지움)';

-- 3) 안내 창: 받는 사람마다 한 줄. 게시물이 지워져도 보이게 그때의 제목·사진을 그대로 담아 둬요
create table market.market_admin_notices (
    id          bigint generated always as identity primary key,
    user_id     bigint       not null references orbit.users (id) on delete cascade,
    action      varchar(20)  not null check (action in ('STOP', 'HIDE', 'DELETE')),
    target_type varchar(20)  not null check (target_type in ('SERVICE', 'REQUEST', 'REVIEW')),
    target_id   bigint       not null,
    title       varchar(200) not null,
    category    varchar(30),
    image_url   varchar(500),
    excerpt     varchar(300),
    reason      varchar(500) not null,
    seen_at     timestamptz,
    created_at  timestamptz  not null default now()
);
create index market_admin_notices_unseen_idx on market.market_admin_notices (user_id, id) where seen_at is null;
create index market_admin_notices_target_idx on market.market_admin_notices (target_type, target_id) where seen_at is null;
comment on table market.market_admin_notices is '관리자가 내 게시물을 멈추거나 숨기거나 지웠을 때 마켓에 띄우는 안내 창';
comment on column market.market_admin_notices.excerpt is '리뷰일 때 쓴 내용';
comment on column market.market_admin_notices.seen_at is '창을 닫은 때 (null 이면 마켓에 들어올 때 떠요)';
