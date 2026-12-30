-- 외주 결제 뒤 취소: 합의 취소 요청
--
--   안전결제로 결제한 뒤에도 취소할 수 있어요.
--   · 납품이 하나도 없으면 바로 취소하고 보관금 전액을 의뢰인에게 환불해요 (요청 없이)
--   · 납품이 있으면 한쪽이 사유를 적어 취소를 요청해요. 상대가 수락하거나 24시간 답이 없으면 취소되고
--     보관 중인 돈 전액이 의뢰인에게 환불돼요 (크몽처럼 부분 환불은 없어요)
--   · 이미 승인되어 지급된 단계는 그대로예요
-- 납품 기록·팀 공간·대화 기록은 지우지 않고 남겨요 (분쟁 때 근거가 돼요).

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
