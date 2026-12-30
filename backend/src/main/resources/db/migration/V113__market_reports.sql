-- 마켓 신고 (12/24). 서비스·의뢰·프로필·리뷰·메시지·대화방을 신고하면 한 줄씩 쌓이고, 관리자가 처리해요.
--   evidence   신고한 순간의 내용을 그대로 담아 둬요 (나중에 고치거나 지워도 확인할 수 있게)
--   status     OPEN 처리 전 / ACTIONED 조치함 / DISMISSED 문제 없음
create table market.market_reports (
    id                bigint generated always as identity primary key,
    reporter_id       bigint       not null references orbit.users (id) on delete cascade,
    target_type       varchar(20)  not null check (target_type in ('SERVICE', 'REQUEST', 'PROFILE', 'REVIEW', 'MESSAGE', 'THREAD')),
    target_id         bigint       not null,
    target_label      varchar(200) not null,
    target_user_id    bigint       references orbit.users (id) on delete set null,
    target_profile_id bigint       references market.market_profiles (id) on delete set null,
    reason            varchar(20)  not null check (reason in ('ABUSE', 'FRAUD', 'OUTSIDE', 'SPAM', 'SEXUAL', 'COPYRIGHT', 'PRIVACY', 'FAKE_ID', 'ILLEGAL', 'OTHER')),
    detail            varchar(500),
    evidence          jsonb        not null default '[]',
    status            varchar(10)  not null default 'OPEN' check (status in ('OPEN', 'ACTIONED', 'DISMISSED')),
    result            varchar(10)  check (result in ('STOP', 'HIDE', 'WARN', 'DISMISS')),
    handled_by        bigint       references orbit.users (id) on delete set null,
    handled_at        timestamptz,
    created_at        timestamptz  not null default now(),
    check ((status = 'OPEN') = (handled_at is null))
);
-- 같은 사람이 같은 것을 처리 전에 또 신고하지 않게
create unique index market_reports_open_key on market.market_reports (reporter_id, target_type, target_id) where status = 'OPEN';
create index market_reports_target_idx on market.market_reports (target_type, target_id, status);
create index market_reports_reporter_idx on market.market_reports (reporter_id, id desc);
create index market_reports_accused_user_idx on market.market_reports (target_user_id) where target_user_id is not null;
create index market_reports_accused_profile_idx on market.market_reports (target_profile_id) where target_profile_id is not null;
comment on table market.market_reports is '마켓 신고. 신고한 사람은 관리자만 알아요 (신고당한 쪽에는 알리지 않아요)';
comment on column market.market_reports.target_user_id is '신고당한 사람 (팀 프로필이면 null)';
comment on column market.market_reports.target_profile_id is '신고당한 전문가 프로필 (의뢰인이면 null)';
comment on column market.market_reports.evidence is '신고한 순간의 내용 [{who, text, at, messageId, fileKind, fileName}]';

-- 관리자 처리 기록(market_admin_actions)에 신고 처리를 더해요
alter table market.market_admin_actions drop constraint market_admin_actions_action_check;
alter table market.market_admin_actions add constraint market_admin_actions_action_check
    check (action in ('STOP', 'RELEASE', 'HIDE', 'SHOW', 'RESOLVE', 'WARN', 'DISMISS'));
alter table market.market_admin_actions drop constraint market_admin_actions_target_type_check;
alter table market.market_admin_actions add constraint market_admin_actions_target_type_check
    check (target_type in ('SERVICE', 'REQUEST', 'REVIEW', 'DISPUTE', 'PROFILE', 'MESSAGE', 'THREAD'));
