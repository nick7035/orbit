-- 외주 결제를 크몽처럼: 안전결제(에스크로)
--
--   의뢰인이 총액을 Orbit 에 먼저 결제하면 Orbit 이 보관하고, 단계를 승인할 때마다 그 단계 금액에서
--   수수료를 뺀 돈이 작업자에게 지급돼요. 모든 단계가 승인되면 외주가 끝나요.
--   (지금은 실제 카드 결제 없이 "결제하기" 를 누르면 결제된 것으로 처리하는 모의 결제예요. 나중에 PG 로 바꿔요)
--
-- 이미 있던 계약은 pay_mode = 'DIRECT' (직접 송금 기록) 그대로 두고, 새 계약부터 'ESCROW'.

alter table contracts
    add column pay_mode varchar(10) not null default 'DIRECT' check (pay_mode in ('DIRECT', 'ESCROW'));

-- 안전결제는 총액 전부를 먼저 결제하므로 계약금 비율이 100 까지 올라가요 (직접 송금은 10~50 그대로, 서비스에서 확인)
alter table contracts drop constraint if exists contracts_deposit_pct_check;
alter table contracts add constraint contracts_deposit_pct_check check (deposit_pct between 0 and 100);

comment on column contracts.pay_mode is '결제 방식: DIRECT(직접 송금 기록), ESCROW(Orbit 안전결제: 결제 → 보관 → 단계 승인마다 지급)';
