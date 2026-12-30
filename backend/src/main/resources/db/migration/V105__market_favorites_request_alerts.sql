-- 마켓 찜 · 새 의뢰 알림 (12/24)
--   favorites               회원이 하트를 누른 전문가 프로필 · 서비스 · 의뢰 (한 줄에 셋 중 하나만). 원래 글이 지워지면 같이 지워져요
--   request_alert_settings  새 의뢰 알림을 켜고 끈 기록. 줄이 없으면 켜진 거예요 (받는 분야는 전문가 프로필의 분야를 그대로 써요)
--   client_requests.alerted_at  전문가들에게 새 의뢰로 알린 시각. 한 의뢰는 한 번만 알려요
create table market.favorites (
    id         bigint generated always as identity primary key,
    user_id    bigint      not null references orbit.users (id) on delete cascade,
    profile_id bigint      references market.market_profiles (id) on delete cascade,
    service_id bigint      references market.services (id) on delete cascade,
    request_id bigint      references market.client_requests (id) on delete cascade,
    created_at timestamptz not null default now(),
    constraint ck_favorites_one check (num_nonnulls(profile_id, service_id, request_id) = 1),
    constraint uq_favorites_profile unique (user_id, profile_id),
    constraint uq_favorites_service unique (user_id, service_id),
    constraint uq_favorites_request unique (user_id, request_id)
);
create index idx_favorites_profile on market.favorites (profile_id) where profile_id is not null;
create index idx_favorites_service on market.favorites (service_id) where service_id is not null;
create index idx_favorites_request on market.favorites (request_id) where request_id is not null;

create table market.request_alert_settings (
    user_id    bigint      primary key references orbit.users (id) on delete cascade,
    enabled    boolean     not null,
    updated_at timestamptz not null default now()
);

alter table market.client_requests add column alerted_at timestamptz;
-- 이미 올라와 있던 공개 의뢰는 고쳐도 새 의뢰로 알리지 않아요
update market.client_requests set alerted_at = created_at where scope <> 'INVITED_ONLY';
