-- 서비스·의뢰 조회수 (12/22). 서비스 조회수는 인기 점수에도 들어가요 (docs/마켓-인기순.md).
--   view_count               누적 조회수 (카드·상세에 보여요)
--   service_views 등 기록     같은 사람이 하루에 여러 번 열어도 한 번만 세려고 남겨요. 최근 30일 조회수도 여기서 세요
--   viewer                   로그인했으면 'u:회원번호', 아니면 날마다 바뀌는 주소 해시 (IP 는 저장하지 않아요)
-- 오래된 기록은 MarketViewService 가 매일 지워요. 지워도 view_count 는 그대로예요.
alter table market.services        add column view_count bigint not null default 0;
alter table market.client_requests add column view_count bigint not null default 0;

create table market.service_views (
    service_id bigint      not null references market.services (id) on delete cascade,
    viewed_on  date        not null,
    viewer     varchar(80) not null,
    primary key (service_id, viewed_on, viewer)
);
create index idx_service_views_day on market.service_views (viewed_on);

create table market.request_views (
    request_id bigint      not null references market.client_requests (id) on delete cascade,
    viewed_on  date        not null,
    viewer     varchar(80) not null,
    primary key (request_id, viewed_on, viewer)
);
create index idx_request_views_day on market.request_views (viewed_on);
