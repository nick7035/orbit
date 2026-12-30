-- 마켓 문의 사항 (12/24). 회원이 관리자에게 묻고, 관리자가 한 번 답해요. 더 물을 것이 있으면 새 문의를 써요.
create table market.market_inquiries (
    id          bigint generated always as identity primary key,
    user_id     bigint        not null references orbit.users (id) on delete cascade,
    role        varchar(10)   not null check (role in ('CLIENT', 'WORKER')),
    category    varchar(20)   not null check (category in ('PAYMENT', 'CONTRACT', 'SERVICE', 'WITHDRAWAL', 'ACCOUNT', 'BUG', 'SUGGEST', 'OTHER')),
    title       varchar(100)  not null,
    body        varchar(2000) not null,
    images      text[]        not null default '{}',
    answer      varchar(2000),
    answered_by bigint        references orbit.users (id) on delete set null,
    answered_at timestamptz,
    read_at     timestamptz,
    created_at  timestamptz   not null default now(),
    check ((answer is null) = (answered_at is null)),
    check (read_at is null or answered_at is not null)
);
create index market_inquiries_user_idx on market.market_inquiries (user_id, id desc);
create index market_inquiries_open_idx on market.market_inquiries (id) where answered_at is null;
comment on table market.market_inquiries is '마켓 문의 사항 (회원 → 관리자)';
comment on column market.market_inquiries.role is '어느 화면에서 물었는지: CLIENT 마켓 / WORKER 전문가';
comment on column market.market_inquiries.images is '같이 올린 사진 주소 (/api/market/images/…, 3장까지)';
comment on column market.market_inquiries.read_at is '회원이 답변을 읽은 때 (null 이면 메뉴에 빨간 알림)';
