# V57 수익금 출금

작업자(팀이면 팀원 분배 몫)가 안전결제로 쌓인 수익을 출금 계좌로 신청해요. 크몽의 "수익 관리 → 출금 신청"과 같은 흐름이에요.

- **출금 가능액** = 안전결제 승인 정산에서 내 몫(수수료 제외) 합계 − 출금 신청 합계(`REJECTED` 제외)
- 직접 송금(DIRECT) 외주의 돈은 플랫폼을 거치지 않아서 출금 가능액에 안 들어가요
- 출금 계좌는 사용자당 하나. 신청할 때 계좌를 `withdrawals` 에 같이 적어 둬요 (나중에 계좌를 바꿔도 내역은 그대로)
- 최소 출금액 `orbit.market.withdraw-min` (기본 10,000원)
- 지금은 모의라서 신청하면 바로 `PAID` 로 기록돼요. 실제 이체를 붙이면 `REQUESTED` → `PAID` 로 나눠 쓰면 돼요
- API: `GET /api/market/earnings`, `PUT /api/market/earnings/account`, `POST /api/market/earnings/withdraw` {amount}

## SQL

```sql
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
```

- 번호: develop 에 V48(기여도 파일 리뷰)·V51(프로필 사진)이 들어오고, 같은 feature/market 안에서도 V48~V50 이 두 번 쓰여서 마켓 마이그레이션을 V52~V57 로 다시 옮겼어요.
