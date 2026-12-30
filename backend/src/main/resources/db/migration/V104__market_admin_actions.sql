-- 마켓 관리자 처리 기록 (12/24). 관리자 페이지에서 멈추기·풀기·숨기기·분쟁 처리를 하면 한 줄씩 남아요.
--   action       무엇을 했는지 (서버의 MarketAdminActions.Action 과 같은 이름)
--   target_*     무엇에 했는지 (종류 · 번호 · 그때 제목)
--   reason       왜 했는지. 상대에게도 알림으로 가요
-- 서비스·의뢰가 "관리자가 멈춘 상태" 인지는 그 대상의 마지막 STOP / RELEASE 기록으로 정해요
create table market.market_admin_actions (
    id           bigint generated always as identity primary key,
    admin_id     bigint       references orbit.users (id) on delete set null,
    action       varchar(20)  not null check (action in ('STOP', 'RELEASE', 'HIDE', 'SHOW', 'RESOLVE')),
    target_type  varchar(20)  not null check (target_type in ('SERVICE', 'REQUEST', 'REVIEW', 'DISPUTE')),
    target_id    bigint       not null,
    target_label varchar(200) not null,
    reason       text,
    created_at   timestamptz  not null default now()
);
create index market_admin_actions_target_idx on market.market_admin_actions (target_type, target_id, id desc);
comment on table market.market_admin_actions is '마켓 관리자 처리 기록 (누가 · 언제 · 무엇을 · 왜)';
