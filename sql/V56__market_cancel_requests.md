# V56 결제 뒤 취소 (취소 요청)

안전결제(V55)로 결제한 뒤에도 외주를 취소할 수 있어요. 크몽처럼 "작업 시작 전 취소"와 "취소 요청"이 있어요.

| 상황 | 방법 | 돈 |
|---|---|---|
| 결제 전 | 취소 (기존) | 환불할 돈 없음 |
| 결제 뒤, **납품이 하나도 없음** | 의뢰인·작업자 누구나 바로 취소 | 보관금 **전액 환불** |
| 결제 뒤, **납품이 있음** | 한쪽이 이유를 적어 **취소 요청** → 상대가 **수락** 하거나 **24시간 답이 없으면** 취소 | 보관 중인 돈 **전액 환불** (부분 환불 없음) |

- 이미 승인되어 지급된 단계는 그대로예요 (그 돈은 환불되지 않아요)
- 요청은 한 번에 하나만. 상대는 수락·거절하고, 요청한 쪽은 거둘 수 있어요
- 요청이 열려 있는 동안은 **자동 승인이 멈춰요**. 24시간(`orbit.market.cancel-auto-hours`) 뒤 자동 취소가 먼저 처리돼요
- 납품 기록·팀 공간·대화 기록은 지우지 않고 남겨요 (분쟁 때 근거)
- 환불 기록: `payments.refunded_amount`, 상태 `REFUNDED`(전액) / `PARTIAL_REFUNDED`(이미 지급된 단계가 있을 때)
- API: `POST /api/market/contracts/{id}/cancel` (납품 전 바로 취소), `…/cancel-request` {reason}, `…/cancel-request/accept|decline|withdraw`

## SQL

```sql
create table contract_cancel_requests (
    id             bigint generated always as identity primary key,
    contract_id    bigint      not null references contracts (id) on delete cascade,
    requested_by   bigint      references users (id) on delete set null,
    requested_role varchar(10) not null check (requested_role in ('CLIENT', 'WORKER')),
    reason         text,
    refund_amount  int         not null check (refund_amount > 0),
    status         varchar(10) not null default 'OPEN' check (status in ('OPEN', 'ACCEPTED', 'DECLINED', 'WITHDRAWN')),
    created_at     timestamptz not null default now(),
    responded_at   timestamptz
);
create unique index uq_cancel_requests_open on contract_cancel_requests (contract_id) where status = 'OPEN';
create index idx_cancel_requests_contract on contract_cancel_requests (contract_id);

comment on table contract_cancel_requests is '결제 뒤 외주 취소 요청. 수락하거나 24시간 답이 없으면 보관금을 환불하고 계약이 취소돼요';
comment on column contract_cancel_requests.refund_amount is '요청 당시 보관 중이던 금액 (환불은 처리할 때 남은 보관금 전액)';
comment on column contract_cancel_requests.status is 'OPEN(답 기다림), ACCEPTED(수락해서 취소됨), DECLINED(거절), WITHDRAWN(요청한 쪽이 거둠)';
```

- 번호: develop 에 V48(기여도 파일 리뷰)·V51(프로필 사진)이 들어오고, 같은 feature/market 안에서도 V48~V50 이 두 번 쓰여서 마켓 마이그레이션을 V52~V57 로 다시 옮겼어요.
