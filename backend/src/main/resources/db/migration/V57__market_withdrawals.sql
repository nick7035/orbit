-- 수익금 출금 신청
--
--   안전결제(V55)로 단계가 승인되면 작업자(팀이면 팀원 분배 몫)의 수익이 쌓여요.
--   쌓인 수익 중 출금하지 않은 돈을 출금 계좌로 신청해요. 지금은 모의라서 신청하면 바로 지급 완료로 기록돼요.
--   출금 가능액 = 안전결제 승인 정산에서 내 몫(수수료 제외) 합계 − 출금 신청 합계(거절 제외)

create table withdrawal_accounts (
    user_id    bigint      primary key references users (id) on delete cascade,
    bank       varchar(30) not null,
    account_no varchar(40) not null,
    holder     varchar(50) not null,
    updated_at timestamptz not null default now()
);

create table withdrawals (
    id           bigint generated always as identity primary key,
    user_id      bigint      not null references users (id) on delete cascade,
    amount       int         not null check (amount > 0),
    bank         varchar(30) not null,
    account_no   varchar(40) not null,
    holder       varchar(50) not null,
    status       varchar(10) not null default 'REQUESTED' check (status in ('REQUESTED', 'PAID', 'REJECTED')),
    requested_at timestamptz not null default now(),
    paid_at      timestamptz
);
create index idx_withdrawals_user on withdrawals (user_id, id desc);

comment on table withdrawal_accounts is '수익금 출금 계좌 (사용자당 하나)';
comment on table withdrawals is '수익금 출금 신청 내역. 신청 당시 계좌를 같이 적어 둬요';
comment on column withdrawals.status is 'REQUESTED(처리 중), PAID(지급 완료), REJECTED(반려 — 출금 가능액에 다시 돌아와요)';
