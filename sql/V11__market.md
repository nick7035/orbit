# V11 ⑩ 외주·마켓 (2단계)

원본: `backend/src/main/resources/db/migration/V11__market.sql`

테이블 12개: `market_profiles`, `portfolios`, `services`, `service_packages`, `client_requests`, `request_applications`, `contracts`, `milestones`, `payments`, `settlements`, `revenue_shares`, `reviews`

```sql
-- ⑩ 외주·마켓 (2단계)
-- 결제·정산 테이블은 PG사를 정한 뒤 다시 맞춰야 해요. 금액 단위는 원.

create table market_profiles (
    id         bigint generated always as identity primary key,
    owner_type varchar(10)  not null check (owner_type in ('USER', 'TEAM')),
    user_id    bigint       references users (id) on delete cascade,
    team_id    bigint       unique references teams (id) on delete cascade,
    headline   varchar(200),
    bio        text,
    is_public  boolean      not null default false,
    created_at timestamptz  not null default now(),
    check ((owner_type = 'USER' and user_id is not null and team_id is null)
        or (owner_type = 'TEAM' and team_id is not null and user_id is null))
);
create index idx_market_profiles_user on market_profiles (user_id);

create table portfolios (
    id         bigint generated always as identity primary key,
    profile_id bigint      not null references market_profiles (id) on delete cascade,
    team_id    bigint      not null references teams (id) on delete cascade,  -- 공개한 프로젝트
    visibility varchar(10) not null default 'RESULT' check (visibility in ('RESULT', 'PROCESS')),
    consent_at timestamptz,                                                    -- 공개 동의
    created_at timestamptz not null default now(),
    unique (profile_id, team_id)
);

create table services (
    id          bigint generated always as identity primary key,
    profile_id  bigint       not null references market_profiles (id) on delete cascade,
    title       varchar(200) not null,
    category    varchar(50),
    description text,
    created_at  timestamptz  not null default now()
);
create index idx_services_profile on services (profile_id);

create table service_packages (
    id          bigint generated always as identity primary key,
    service_id  bigint      not null references services (id) on delete cascade,
    tier        varchar(10) not null check (tier in ('BASIC', 'STANDARD', 'PREMIUM')),
    price       int         not null check (price >= 0),
    days        int         not null check (days > 0),
    revisions   int         not null default 0,
    description text,
    unique (service_id, tier)
);

create table client_requests (
    id          bigint generated always as identity primary key,
    client_id   bigint       not null references users (id) on delete cascade,
    title       varchar(200) not null,
    description text         not null,
    category    varchar(50),
    budget_type varchar(10)  not null check (budget_type in ('FIXED', 'RANGE', 'QUOTE')),
    budget_min  int,
    budget_max  int,
    scope       varchar(20)  not null default 'ALL' check (scope in ('ALL', 'VERIFIED_ONLY')),
    ai_review   jsonb,                                                          -- AI 의뢰 점검
    status      varchar(10)  not null default 'OPEN' check (status in ('OPEN', 'CLOSED', 'AWARDED')),
    created_at  timestamptz  not null default now()
);
create index idx_client_requests_status on client_requests (status, created_at desc);

create table request_applications (
    id         bigint generated always as identity primary key,
    request_id bigint      not null references client_requests (id) on delete cascade,
    profile_id bigint      not null references market_profiles (id) on delete cascade,
    price      int         not null,
    days       int         not null,
    revisions  int         not null default 0,
    message    text,
    status     varchar(10) not null default 'PENDING'
               check (status in ('PENDING', 'ACCEPTED', 'REJECTED', 'WITHDRAWN')),
    created_at timestamptz not null default now(),
    unique (request_id, profile_id)
);

-- 외주 진행 프로젝트 (거래 성사 후 생성)
create table contracts (
    id           bigint generated always as identity primary key,
    client_id    bigint      not null references users (id),
    profile_id   bigint      not null references market_profiles (id),
    team_id      bigint      references teams (id) on delete set null,          -- 외주 진행 팀
    source       varchar(10) not null check (source in ('PACKAGE', 'REQUEST', 'EXTERNAL')),
    request_id   bigint      references client_requests (id) on delete set null,
    package_id   bigint      references service_packages (id) on delete set null,
    total_amount int         not null check (total_amount >= 0),
    status       varchar(20) not null default 'PENDING_PAYMENT'
                 check (status in ('PENDING_PAYMENT', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'DISPUTED')),
    created_at   timestamptz not null default now()
);
create index idx_contracts_client  on contracts (client_id);
create index idx_contracts_profile on contracts (profile_id);

create table milestones (
    id           bigint generated always as identity primary key,
    contract_id  bigint       not null references contracts (id) on delete cascade,
    title        varchar(200) not null,
    ratio_pct    int          not null check (ratio_pct between 1 and 100),    -- 정산 비율
    due_date     date,
    status       varchar(10)  not null default 'WAITING'
                 check (status in ('WAITING', 'SUBMITTED', 'APPROVED', 'REVISION')),
    submitted_at timestamptz,
    approved_at  timestamptz
);
create index idx_milestones_contract on milestones (contract_id);

create table payments (
    id          bigint generated always as identity primary key,
    contract_id bigint       not null references contracts (id),
    amount      int          not null,
    pg_tid      varchar(100),                                                   -- PG사 거래 번호
    status      varchar(10)  not null default 'READY'
                check (status in ('READY', 'PAID', 'REFUNDED', 'FAILED')),
    paid_at     timestamptz
);
create index idx_payments_contract on payments (contract_id);

create table settlements (
    id           bigint generated always as identity primary key,
    milestone_id bigint      not null unique references milestones (id),
    amount       int         not null,
    settled_at   timestamptz not null default now()
);

-- 팀원 수익 분배
create table revenue_shares (
    settlement_id bigint not null references settlements (id) on delete cascade,
    user_id       bigint not null references users (id),
    amount        int    not null,
    primary key (settlement_id, user_id)
);

create table reviews (
    id          bigint generated always as identity primary key,
    contract_id bigint      not null unique references contracts (id) on delete cascade,
    client_id   bigint      not null references users (id),
    rating      int         not null check (rating between 1 and 5),
    content     text,
    created_at  timestamptz not null default now()
);
```
