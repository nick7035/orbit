# V27 ⑩ 외주·마켓 (보강)

원본: `backend/src/main/resources/db/migration/V27__market_outsourcing.sql`

[디스코딩 외주 · 마켓 기능 정리](https://claude.ai/artifact/6qq13aA9tofv2aLiXwJi8r) 문서에 맞춰 V11 마켓 테이블을 보강했어요.

- 새 테이블 13개: `service_options`, `service_portfolios`, `request_attachments`, `request_invites`, `request_comparisons`, `market_threads`, `market_messages`, `quotes`, `studio_inbox`, `milestone_submissions`, `contract_documents`, `contract_shares`, `disputes`
- 보강한 테이블 11개: `market_profiles`, `portfolios`, `services`, `service_packages`, `client_requests`, `request_applications`, `contracts`, `milestones`, `payments`, `settlements`, `reviews`
- 뷰 1개: `market_profile_stats` (인증 지표: 인증 프로젝트 수, 기한 내 승인, 수정 요청, 재의뢰, 후기, 첫 답변 시간)

| 문서 기능 | 테이블 |
| --- | --- |
| 서비스 판매 (3단 패키지·추가 옵션·인증 포트폴리오) | `services`, `service_packages`, `service_options`, `service_portfolios` |
| 의뢰 올리기 (예산 3가지·지원 범위·첨부·AI 점검) | `client_requests`, `request_attachments`, `request_invites` |
| 지원 팀 비교 (제안 마일스톤·보류·AI 비교) | `request_applications`, `request_comparisons` |
| 질문·메시지·맞춤 견적 | `market_threads`, `market_messages`, `quotes` |
| 외주 스튜디오 의뢰함 (마켓·직접 링크·재의뢰·AI 분석) | `studio_inbox` |
| 외주 진행 프로젝트 (납품·승인·수정 요청·자동 승인·계약 문서) | `contracts`, `milestones`, `milestone_submissions`, `contract_documents` |
| 안전결제·정산·수수료·수익 분배 | `payments`, `settlements`, `contract_shares`, `revenue_shares` |
| 분쟁 (기록만, 절차 미정) | `disputes` |
| 인증 이력·후기 | `market_profile_stats`, `reviews`, `portfolios` |

정한 것: 외부 외주 사이트는 연동하지 않아요. 분쟁은 기록 테이블만 있어요.

가정: 결제는 모의 결제(`provider = 'MOCK'`)로 시작하고 PG 를 붙일 때 같은 칸을 써요. 외주 진행 프로젝트는 작업 팀 워크스페이스(`contracts.team_id`)에 붙여요.

```sql
-- ⑩ 외주·마켓 (2단계 보강) — 디스코딩 외주·마켓 기능 정리 문서 기준
--
-- V11 에서 만든 마켓 테이블 12개(아직 쓰는 코드 없음)를 문서에 맞게 보강하고, 빠진 테이블을 더해요.
-- 정해 둔 가정:
--   · 결제: 지금은 모의 결제(provider = 'MOCK'). PG(토스페이먼츠 등)를 붙일 때 같은 칸에 결제 키만 채우면 돼요.
--   · 외주 진행 프로젝트: 작업 팀의 Orbit 워크스페이스(contracts.team_id)에 붙이고, 의뢰인은 '클라이언트 보기'로만 봐요.
--   · AI 결과(요약·점검·견적 초안·비교)는 jsonb 로 저장하고, 어디서 만들었는지(LOCAL/SERVER)를 같이 남겨요.
--   · 외부 외주 사이트(크몽 등)는 연동하지 않아요. 의뢰는 Orbit 마켓·직접 의뢰 링크·재의뢰로만 들어와요.
--   · 분쟁은 절차를 아직 안 정해서 기록 테이블(disputes)만 있어요.
-- 금액 단위는 원(int), 비율은 % (int).

-- ─────────────────────────────────────────────────────────────
-- 1. 마켓 프로필 · 포트폴리오
-- ─────────────────────────────────────────────────────────────

alter table market_profiles
    add column categories   varchar(20)[] not null default '{}',          -- 분야
    add column skills       varchar(50)[] not null default '{}',          -- 기술 스택 (의뢰 적합도 계산용)
    add column available    boolean       not null default true,          -- 의뢰 가능 여부
    add column direct_token varchar(40)   unique,                         -- 직접 의뢰 링크 /m/r/{token}
    add column updated_at   timestamptz   not null default now();
alter table market_profiles add constraint market_profiles_user_key unique (user_id);  -- 개인 프로필은 1인 1개
alter table market_profiles add constraint market_profiles_categories_check
    check (categories <@ array['DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING']::varchar[]);

alter table portfolios
    add column title         varchar(200),                                 -- 비우면 팀(프로젝트) 이름
    add column summary       text,
    add column is_assignment boolean     not null default false,          -- 학교 과제 (기본 비공개 + 동의 경고)
    add column is_public     boolean     not null default false,          -- 공개 전 동의(consent_at) 필요
    add column consent_by    bigint      references users (id) on delete set null,
    add column sort_order    int         not null default 0;
alter table portfolios add constraint portfolios_public_needs_consent
    check (not is_public or consent_at is not null);

-- ─────────────────────────────────────────────────────────────
-- 2. 서비스 판매 (3단 패키지 + 추가 옵션)
-- ─────────────────────────────────────────────────────────────

alter table services
    add column status        varchar(10)  not null default 'DRAFT',
    add column thumbnail_url varchar(500),
    add column updated_at    timestamptz  not null default now();
alter table services add constraint services_status_check check (status in ('DRAFT', 'PUBLISHED', 'PAUSED'));
alter table services add constraint services_category_check
    check (category is null or category in ('DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING'));
create index idx_services_public on services (category, created_at desc) where status = 'PUBLISHED';

alter table service_packages
    add column name     varchar(100),                                      -- 패키지 이름 (비우면 베이직/스탠다드/프리미엄)
    add column includes text[] not null default '{}';                      -- 포함 내용 (체크 목록)
alter table service_packages add constraint service_packages_revisions_check check (revisions >= 0);

create table service_options (
    id         bigint generated always as identity primary key,
    service_id bigint       not null references services (id) on delete cascade,
    title      varchar(200) not null,                                      -- 예: 관리자 웹 추가, 빠른 작업
    price      int          not null check (price >= 0),
    extra_days int          not null default 0,                            -- 빠른 작업이면 음수
    sort_order int          not null default 0
);
create index idx_service_options_service on service_options (service_id);

-- 서비스에 붙인 인증 포트폴리오
create table service_portfolios (
    service_id   bigint not null references services (id) on delete cascade,
    portfolio_id bigint not null references portfolios (id) on delete cascade,
    primary key (service_id, portfolio_id)
);

-- ─────────────────────────────────────────────────────────────
-- 3. 공개 의뢰 · 지원
-- ─────────────────────────────────────────────────────────────

alter table client_requests
    add column due_date     date,                                          -- 마감 희망일
    add column deliverables text[]      not null default '{}',             -- 요청 산출물
    add column ai_by        varchar(10),                                   -- ai_review 를 만든 곳
    add column closed_at    timestamptz,
    add column updated_at   timestamptz not null default now();
alter table client_requests drop constraint client_requests_scope_check;
alter table client_requests add constraint client_requests_scope_check
    check (scope in ('ALL', 'VERIFIED_ONLY', 'INVITED_ONLY'));
alter table client_requests add constraint client_requests_category_check
    check (category is null or category in ('DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING'));
alter table client_requests add constraint client_requests_budget_check check (
       (budget_type = 'FIXED' and budget_min is not null and budget_min >= 0 and budget_max is null)
    or (budget_type = 'RANGE' and budget_min is not null and budget_max is not null and 0 <= budget_min and budget_min <= budget_max)
    or (budget_type = 'QUOTE' and budget_min is null and budget_max is null));
alter table client_requests add constraint client_requests_ai_by_check check (ai_by is null or ai_by in ('LOCAL', 'SERVER'));
create index idx_client_requests_client on client_requests (client_id, created_at desc);

-- 참고 자료 첨부
create table request_attachments (
    id          bigint generated always as identity primary key,
    request_id  bigint       not null references client_requests (id) on delete cascade,
    name        varchar(255) not null,
    storage_key varchar(500) not null,                                     -- 업로드 저장소 경로
    size_bytes  bigint       not null default 0,
    mime_type   varchar(100),
    created_at  timestamptz  not null default now()
);
create index idx_request_attachments_request on request_attachments (request_id);

-- "내가 초대한 팀만" 의뢰의 초대 대상
create table request_invites (
    request_id bigint      not null references client_requests (id) on delete cascade,
    profile_id bigint      not null references market_profiles (id) on delete cascade,
    invited_at timestamptz not null default now(),
    primary key (request_id, profile_id)
);

alter table request_applications
    add column applicant_id bigint references users (id) on delete set null,  -- 지원 버튼을 누른 사람 (팀이면 팀원 중 한 명)
    add column milestones   jsonb not null default '[]',                   -- 제안 마일스톤 [{title, ratioPct, days}]
    add column updated_at   timestamptz not null default now();
alter table request_applications drop constraint request_applications_status_check;
alter table request_applications add constraint request_applications_status_check
    check (status in ('PENDING', 'ON_HOLD', 'ACCEPTED', 'REJECTED', 'WITHDRAWN'));
alter table request_applications add constraint request_applications_amount_check
    check (price >= 0 and days > 0 and revisions >= 0);
create index idx_request_applications_profile on request_applications (profile_id, created_at desc);

-- 지원 팀 AI 비교 요약 (참고용, 결정은 의뢰인이)
create table request_comparisons (
    id         bigint generated always as identity primary key,
    request_id bigint      not null references client_requests (id) on delete cascade,
    result     jsonb       not null,                                       -- {summary, rows:[{applicationId, ...}]}
    ai_by      varchar(10) not null check (ai_by in ('LOCAL', 'SERVER')),
    created_at timestamptz not null default now()
);
create index idx_request_comparisons_request on request_comparisons (request_id, created_at desc);

-- ─────────────────────────────────────────────────────────────
-- 4. 대화 · 맞춤 견적 (의뢰인 ↔ 작업자)
-- ─────────────────────────────────────────────────────────────

-- 대화방: 의뢰 질문, 서비스 맞춤 견적 문의, 외주 진행 중 클라이언트 문의를 모두 여기서
create table market_threads (
    id          bigint generated always as identity primary key,
    client_id   bigint      not null references users (id) on delete cascade,
    profile_id  bigint      not null references market_profiles (id) on delete cascade,
    request_id  bigint      references client_requests (id) on delete set null,
    service_id  bigint      references services (id) on delete set null,
    contract_id bigint,                                                    -- FK 는 아래 contracts 보강 뒤에
    created_at  timestamptz not null default now(),
    last_at     timestamptz not null default now()
);
create index idx_market_threads_client  on market_threads (client_id, last_at desc);
create index idx_market_threads_profile on market_threads (profile_id, last_at desc);

create table market_messages (
    id         bigint generated always as identity primary key,
    thread_id  bigint      not null references market_threads (id) on delete cascade,
    sender_id  bigint      references users (id) on delete set null,
    body       text        not null,
    created_at timestamptz not null default now(),
    read_at    timestamptz
);
create index idx_market_messages_thread on market_messages (thread_id, id);

-- 맞춤 견적 (서비스 문의 · 의뢰함에서 보낸 견적)
create table quotes (
    id          bigint generated always as identity primary key,
    thread_id   bigint      references market_threads (id) on delete set null,
    profile_id  bigint      not null references market_profiles (id) on delete cascade,
    client_id   bigint      references users (id) on delete cascade,       -- 직접 의뢰 링크로 온 의뢰인은 가입 전이라 null 가능
    service_id  bigint      references services (id) on delete set null,
    title       varchar(200) not null,
    price       int         not null check (price >= 0),
    days        int         not null check (days > 0),
    revisions   int         not null default 0 check (revisions >= 0),
    milestones  jsonb       not null default '[]',                         -- [{title, ratioPct, days}]
    message     text,
    status      varchar(10) not null default 'SENT' check (status in ('DRAFT', 'SENT', 'ACCEPTED', 'DECLINED', 'EXPIRED')),
    expires_at  timestamptz,
    created_by  bigint      references users (id) on delete set null,
    created_at  timestamptz not null default now()
);
create index idx_quotes_profile on quotes (profile_id, created_at desc);
create index idx_quotes_client  on quotes (client_id, created_at desc);

-- ─────────────────────────────────────────────────────────────
-- 5. 외주 스튜디오 의뢰함 (들어온 의뢰를 한곳에)
-- ─────────────────────────────────────────────────────────────

create table studio_inbox (
    id             bigint generated always as identity primary key,
    profile_id     bigint       not null references market_profiles (id) on delete cascade,
    source         varchar(10)  not null check (source in ('MARKET', 'LINK', 'REPEAT')),
    -- MARKET: 마켓 공개 의뢰 지원·초대 / LINK: 직접 의뢰 링크 / REPEAT: 재의뢰
    request_id     bigint       references client_requests (id) on delete set null,
    client_id      bigint       references users (id) on delete set null,
    client_name    varchar(100),                                           -- 가입 안 한 의뢰인
    client_contact varchar(200),
    title          varchar(200) not null,
    body           text,
    category       varchar(20)  check (category is null or category in ('DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING')),
    budget_min     int,
    budget_max     int,
    due_date       date,
    deliverables   text[]       not null default '{}',
    fit_score      int          check (fit_score between 0 and 100),       -- 팀 기술 스택 적합도
    ai_analysis    jsonb,                                                  -- {summary, requirements, questions, features:[{name, level}], tasks:[...], quote:{...}}
    ai_by          varchar(10)  check (ai_by is null or ai_by in ('LOCAL', 'SERVER')),
    status         varchar(10)  not null default 'NEW'
                   check (status in ('NEW', 'QUESTION', 'QUOTED', 'DECLINED', 'ACCEPTED', 'ARCHIVED')),
    quote_id       bigint       references quotes (id) on delete set null,
    created_at     timestamptz  not null default now(),
    updated_at     timestamptz  not null default now()
);
create index idx_studio_inbox_profile on studio_inbox (profile_id, status, created_at desc);

-- ─────────────────────────────────────────────────────────────
-- 6. 외주 진행 프로젝트 (계약 · 마일스톤 · 납품)
-- ─────────────────────────────────────────────────────────────

alter table contracts
    add column title          varchar(200),
    add column quote_id       bigint      references quotes (id) on delete set null,
    add column application_id bigint      references request_applications (id) on delete set null,
    add column options        jsonb       not null default '[]',           -- 고른 추가 옵션 [{optionId, title, price}]
    add column revisions      int         not null default 0 check (revisions >= 0),  -- 무료 수정 횟수
    add column revisions_used int         not null default 0 check (revisions_used >= 0),
    add column fee_pct        int         not null default 0 check (fee_pct between 0 and 100),  -- 플랫폼 수수료
    add column auto_approve_days int      not null default 7 check (auto_approve_days > 0),  -- 납품 후 N일 무응답 → 자동 승인
    add column started_at     timestamptz,
    add column completed_at   timestamptz,
    add column cancelled_at   timestamptz,
    add column updated_at     timestamptz not null default now();
alter table contracts drop constraint contracts_source_check;
alter table contracts add constraint contracts_source_check
    check (source in ('PACKAGE', 'REQUEST', 'QUOTE', 'REPEAT'));
alter table contracts add constraint contracts_source_ref_check check (
       (source = 'PACKAGE' and package_id is not null)
    or (source = 'REQUEST' and request_id is not null)
    or source in ('QUOTE', 'REPEAT'));
create index idx_contracts_team on contracts (team_id);

alter table market_threads add constraint market_threads_contract_fkey
    foreign key (contract_id) references contracts (id) on delete set null;
create unique index uq_market_threads_contract on market_threads (contract_id) where contract_id is not null;

alter table milestones
    add column sort_order      int         not null default 0,
    add column description     text,                                       -- 이 단계에서 낼 것
    add column revision_count  int         not null default 0,             -- 이 단계 수정 요청 횟수 (인증 이력)
    add column auto_approve_at timestamptz;                                -- 납품 후 자동 승인 예정 시각
create index idx_milestones_contract_order on milestones (contract_id, sort_order);

-- 단계별 납품과 의뢰인 응답 (승인 / 수정 요청) 기록
create table milestone_submissions (
    id             bigint generated always as identity primary key,
    milestone_id   bigint      not null references milestones (id) on delete cascade,
    submitted_by   bigint      references users (id) on delete set null,
    note           text,
    attachments    jsonb       not null default '[]',                      -- [{name, storageKey, size}] 또는 팀 클라우드 파일
    submitted_at   timestamptz not null default now(),
    response       varchar(20) check (response is null or response in ('APPROVED', 'REVISION', 'AUTO_APPROVED')),
    response_note  text,
    responded_by   bigint      references users (id) on delete set null,
    responded_at   timestamptz,
    check ((response is null) = (responded_at is null))
);
create index idx_milestone_submissions_milestone on milestone_submissions (milestone_id, submitted_at desc);

-- 계약 문서 (계약서·요구사항 정의서 등)
create table contract_documents (
    id          bigint generated always as identity primary key,
    contract_id bigint       not null references contracts (id) on delete cascade,
    title       varchar(200) not null,
    storage_key varchar(500),
    file_id     bigint       references files (id) on delete set null,     -- 팀 클라우드 파일로 올렸으면
    created_by  bigint       references users (id) on delete set null,
    created_at  timestamptz  not null default now(),
    check (storage_key is not null or file_id is not null)
);
create index idx_contract_documents_contract on contract_documents (contract_id);

-- 팀원 수익 분배 약속 (클라이언트에게는 숨김). 합계 100% 는 서버에서 확인해요
create table contract_shares (
    contract_id bigint not null references contracts (id) on delete cascade,
    user_id     bigint not null references users (id),
    ratio_pct   int    not null check (ratio_pct between 0 and 100),
    primary key (contract_id, user_id)
);

-- 분쟁 (승인 거부·연락 두절·무료 수정 초과)
create table disputes (
    id           bigint generated always as identity primary key,
    contract_id  bigint      not null references contracts (id) on delete cascade,
    milestone_id bigint      references milestones (id) on delete set null,
    opened_by    bigint      references users (id) on delete set null,
    reason       varchar(20) not null check (reason in ('NO_APPROVAL', 'NO_RESPONSE', 'REVISION_LIMIT', 'QUALITY', 'OTHER')),
    detail       text,
    status       varchar(10) not null default 'OPEN' check (status in ('OPEN', 'RESOLVED', 'CANCELLED')),
    resolution   text,
    created_at   timestamptz not null default now(),
    resolved_at  timestamptz
);
create index idx_disputes_contract on disputes (contract_id);
create unique index uq_disputes_open on disputes (contract_id) where status = 'OPEN';

-- ─────────────────────────────────────────────────────────────
-- 7. 결제 · 정산 (안전결제: 결제 → 보관 → 단계 승인마다 지급)
-- ─────────────────────────────────────────────────────────────

alter table payments
    add column provider    varchar(10)  not null default 'MOCK',          -- MOCK(모의 결제), TOSS(토스페이먼츠)
    add column order_id    varchar(64)  unique,                            -- 우리 쪽 주문 번호 (PG 에 넘기는 값)
    add column method      varchar(20),                                    -- CARD, TRANSFER ...
    add column refunded_amount int      not null default 0 check (refunded_amount >= 0),
    add column refunded_at timestamptz,
    add column created_at  timestamptz  not null default now();
alter table payments add constraint payments_provider_check check (provider in ('MOCK', 'TOSS'));
alter table payments add constraint payments_amount_check check (amount > 0 and refunded_amount <= amount);
alter table payments alter column status type varchar(20);   -- PARTIAL_REFUNDED 가 10자를 넘어요
alter table payments drop constraint payments_status_check;
alter table payments add constraint payments_status_check
    check (status in ('READY', 'PAID', 'PARTIAL_REFUNDED', 'REFUNDED', 'FAILED', 'CANCELLED'));
alter table payments add constraint payments_paid_check check (status not in ('PAID', 'PARTIAL_REFUNDED', 'REFUNDED') or paid_at is not null);

alter table settlements
    add column profile_id bigint      references market_profiles (id),    -- 받는 쪽
    add column gross      int,                                             -- 단계 금액 (수수료 떼기 전)
    add column fee        int         not null default 0 check (fee >= 0),
    add column status     varchar(10) not null default 'PENDING' check (status in ('PENDING', 'PAID', 'HELD')),
    add column paid_at    timestamptz;
alter table settlements alter column settled_at drop not null;            -- 지급 예정 상태로 먼저 만들 수 있게
alter table settlements add constraint settlements_amount_check check (amount >= 0 and (gross is null or amount = gross - fee));

-- ─────────────────────────────────────────────────────────────
-- 8. 후기 · 인증 이력
-- ─────────────────────────────────────────────────────────────

alter table reviews
    add column profile_id bigint      references market_profiles (id) on delete cascade,  -- 후기를 받은 프로필
    add column reply      text,                                            -- 작업자 답글
    add column replied_at timestamptz,
    add column hidden     boolean     not null default false;               -- 신고 등으로 숨김
create index idx_reviews_profile on reviews (profile_id, created_at desc);

-- 인증 지표: 디스코딩 안에서 진행된 기록으로만 계산해요 (사용자가 고칠 수 없음)
create view market_profile_stats as
select p.id as profile_id,
       -- 인증 프로젝트 수: 완료한 외주 + 공개한 포트폴리오
       (select count(*) from contracts c where c.profile_id = p.id and c.status = 'COMPLETED')
     + (select count(*) from portfolios f where f.profile_id = p.id and f.is_public)            as verified_projects,
       (select count(*) from contracts c where c.profile_id = p.id and c.status = 'COMPLETED')   as completed_contracts,
       -- 마일스톤 기한 내 승인
       (select count(*) from milestones m join contracts c on c.id = m.contract_id
         where c.profile_id = p.id and m.status = 'APPROVED')                                    as approved_milestones,
       (select count(*) from milestones m join contracts c on c.id = m.contract_id
         where c.profile_id = p.id and m.status = 'APPROVED'
           and (m.due_date is null or m.approved_at::date <= m.due_date))                        as on_time_milestones,
       -- 수정 요청 수
       (select coalesce(sum(m.revision_count), 0) from milestones m join contracts c on c.id = m.contract_id
         where c.profile_id = p.id)                                                              as revision_requests,
       -- 재의뢰: 두 번 이상 맡긴 의뢰인 수
       (select count(*) from (select c.client_id from contracts c
                               where c.profile_id = p.id and c.status in ('IN_PROGRESS', 'COMPLETED')
                               group by c.client_id having count(*) >= 2) r)                     as repeat_clients,
       -- 후기
       (select count(*) from reviews v where v.profile_id = p.id and not v.hidden)               as review_count,
       (select round(avg(v.rating)::numeric, 1) from reviews v where v.profile_id = p.id and not v.hidden) as avg_rating,
       -- 첫 답변까지 걸린 시간 (분, 중앙값): 의뢰인 첫 메시지 → 작업자 쪽 첫 답장
       (select percentile_cont(0.5) within group (order by extract(epoch from (r.first_reply - r.first_ask)) / 60)
          from (select min(m.created_at) filter (where m.sender_id = t.client_id)  as first_ask,
                       min(m.created_at) filter (where m.sender_id <> t.client_id) as first_reply
                  from market_threads t join market_messages m on m.thread_id = t.id
                 where t.profile_id = p.id
                 group by t.id) r
         where r.first_reply > r.first_ask)                                                      as first_reply_minutes
  from market_profiles p;

-- ─────────────────────────────────────────────────────────────
-- 8-1. 알림 종류에 외주(MARKET) 추가 (결제 완료, 납품, 승인·수정 요청, 후기, 분쟁 신청)
-- ─────────────────────────────────────────────────────────────

alter table notifications drop constraint notifications_type_check;
alter table notifications add constraint notifications_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE', 'MARKET'));
alter table notification_settings drop constraint notification_settings_type_check;
alter table notification_settings add constraint notification_settings_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE', 'MARKET'));

-- ─────────────────────────────────────────────────────────────
-- 9. 주석 (DBeaver 에서 컬럼 설명으로 보여요)
-- ─────────────────────────────────────────────────────────────

comment on column market_profiles.categories is '분야: DEV_APP(개발·앱), DEV_WEB(개발·웹), DESIGN, DOC(PPT·문서), VIDEO, MARKETING';
comment on column market_profiles.skills is '기술 스택 (의뢰 적합도 계산용)';
comment on column market_profiles.available is '지금 의뢰를 받을 수 있는지';
comment on column market_profiles.direct_token is '직접 의뢰 링크용 토큰';
comment on column portfolios.is_assignment is '학교 과제 여부 (기본 비공개, 공개 전 동의 안내)';
comment on column portfolios.is_public is '마켓에 공개 여부 (consent_at 이 있어야 켤 수 있음)';
comment on column portfolios.consent_by is '공개에 동의한 사람 (users.id)';
comment on column services.status is '상태: DRAFT(작성 중), PUBLISHED(판매 중), PAUSED(잠시 멈춤)';
comment on column service_packages.includes is '패키지에 포함된 내용 목록';
comment on table service_options is '서비스 추가 옵션 (예: 관리자 웹 추가, 빠른 작업)';
comment on table service_portfolios is '서비스에 연결한 인증 포트폴리오';
comment on column client_requests.scope is '지원 범위: ALL(누구나), VERIFIED_ONLY(인증 팀·전문가만), INVITED_ONLY(초대한 팀만)';
comment on column client_requests.due_date is '마감 희망일';
comment on column client_requests.deliverables is '요청 산출물';
comment on column client_requests.ai_by is 'AI 점검을 만든 곳: LOCAL(사용자 기기), SERVER';
comment on table request_attachments is '의뢰 참고 자료 첨부';
comment on table request_invites is '초대한 팀만 지원할 수 있는 의뢰의 초대 대상';
comment on column request_applications.milestones is '제안 마일스톤 [{title, ratioPct, days}]';
comment on column request_applications.status is '상태: PENDING, ON_HOLD(보류), ACCEPTED, REJECTED, WITHDRAWN(지원 취소)';
comment on table request_comparisons is '지원 팀 AI 비교 요약 (참고용)';
comment on table market_threads is '의뢰인 ↔ 작업자 대화방 (의뢰 질문, 맞춤 견적 문의, 외주 진행 중 문의)';
comment on table market_messages is '대화방 메시지';
comment on table quotes is '맞춤 견적';
comment on table studio_inbox is '외주 스튜디오 의뢰함: MARKET(마켓), LINK(직접 의뢰 링크), REPEAT(재의뢰)';
comment on column studio_inbox.ai_analysis is 'AI 의뢰 분석: 요약·기능 설계·할 일 초안·견적 초안';
comment on column contracts.source is '시작 경로: PACKAGE(서비스 구매), REQUEST(공개 의뢰), QUOTE(맞춤 견적), REPEAT(재의뢰)';
comment on column contracts.options is '구매할 때 고른 추가 옵션';
comment on column contracts.revisions is '무료 수정 횟수';
comment on column contracts.revisions_used is '쓴 수정 횟수';
comment on column contracts.fee_pct is '플랫폼 수수료 (%)';
comment on column contracts.auto_approve_days is '납품 후 이 기간 동안 응답이 없으면 자동 승인';
comment on column milestones.revision_count is '이 단계의 수정 요청 횟수 (인증 이력)';
comment on column milestones.auto_approve_at is '자동 승인 예정 시각';
comment on table milestone_submissions is '단계별 납품과 의뢰인 응답 기록';
comment on table contract_documents is '계약 문서';
comment on table contract_shares is '팀원 수익 분배 약속 (클라이언트 비공개)';
comment on table disputes is '분쟁 기록 (처리 절차는 아직 안 정함)';
comment on column payments.provider is '결제 방식: MOCK(모의 결제), TOSS(토스페이먼츠)';
comment on column payments.order_id is '주문 번호 (PG 에 넘기는 값)';
comment on column settlements.status is '상태: PENDING(지급 예정), PAID(지급됨), HELD(분쟁 등으로 보류)';
comment on column settlements.fee is '플랫폼 수수료 (원)';
comment on column reviews.profile_id is '후기를 받은 프로필 (market_profiles.id)';
comment on column notifications.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE, MARKET';
comment on column notification_settings.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE, MARKET';
comment on view market_profile_stats is '인증 지표 (디스코딩 안의 기록으로만 계산)';
```
