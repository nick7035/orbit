-- 외주 진행 일지 + 의뢰인 공개 동의 (12/14 정기회의 혼합안).
-- 모두 market 구역에 만들어요. 나중에 마켓 DB 를 따로 떼어 낼 수 있게 orbit 표(users 등)에는 외래 키를 걸지 않고 번호만 둬요.

-- ① 진행 일지: 작업자가 쓰고(AI 초안 가능) "공유" 를 누른 글만 의뢰인이 봐요.
--    공유한 뒤에는 고치거나 지울 수 없어요 (공유한 날짜와 글이 진행 기록·분쟁 증거로 남아요)
create table market.devlogs (
    id           bigint generated always as identity primary key,
    contract_id  bigint       not null references market.contracts (id) on delete cascade,
    author_id    bigint       not null,                       -- 쓴 사람 (orbit.users.id, 외래 키 없음)
    period_start date,
    period_end   date,
    title        varchar(200) not null,
    body         text         not null default '',            -- 이번에 한 일
    next_plan    text,                                        -- 다음에 할 일
    question     text,                                        -- 의뢰인에게 확인 부탁 (공개 사례에는 안 나가요)
    photos       jsonb        not null default '[]'::jsonb,   -- 화면 사진 (/api/market/images/… 주소)
    links        jsonb        not null default '[]'::jsonb,   -- 노션·피그마·GitHub 등 외부 링크
    ai_drafted   boolean      not null default false,         -- AI 초안에서 시작했는지 (얼마나 쓰는지 보려고)
    ai_model     varchar(100),
    status       varchar(10)  not null default 'DRAFT' check (status in ('DRAFT', 'SHARED')),
    shared_at    timestamptz,
    read_at      timestamptz,                                  -- 의뢰인이 처음 읽은 때
    answer       text,                                         -- 의뢰인의 답 (외주 메시지에도 같이 남겨요)
    answered_at  timestamptz,
    created_at   timestamptz  not null default now(),
    updated_at   timestamptz  not null default now(),
    check (status = 'DRAFT' or shared_at is not null)
);
create index idx_devlogs_contract on market.devlogs (contract_id, status, shared_at desc);

-- ② 의뢰인 공개 동의: 끝난 외주를 작업자 프로필의 사례로 보여 줘도 되는지.
--    NONE 공개 안 함(기본) / RESULT 결과물만 / PROCESS 과정(진행 일지)까지
alter table market.contracts
    add column client_disclosure    varchar(10) not null default 'NONE'
        check (client_disclosure in ('NONE', 'RESULT', 'PROCESS')),
    add column client_disclosure_at timestamptz;
