# V33 외주 돈 흐름: 계약금 + 직접 송금

플랫폼이 돈을 받아 보관했다가 단계마다 나눠 주던 방식(모의 안전결제)을 **의뢰인이 작업자에게 직접 보내고, Orbit 은 기록만 하는 방식**으로 바꿔요.
플랫폼이 대금을 받아 다른 사람에게 나눠 주면(재정산) PG 등록이나 PG 지급대행이 필요해서예요.

처음엔 V29 로 만들었는데 develop 의 V29(채팅방 만든 사람)~V32(할 일) 와 겹쳐서 V33 으로 옮겼어요.

## 흐름

```
계약금 (총액 × deposit_pct%, 기본 30%)
  의뢰인 "보냈어요"  payments.status READY → SENT
  작업자 "받았어요"  payments.status → PAID, 계약 IN_PROGRESS, settlements(kind = DEPOSIT, PAID)

단계 잔금 ((총액 − 계약금) × 단계 비율)
  단계 승인          settlements(kind = MILESTONE, PENDING)
  의뢰인 "보냈어요"  → SENT
  작업자 "받았어요"  → PAID (팀이면 revenue_shares 기록)

모든 단계 승인 + 잔금 다 받음 → 계약 COMPLETED
```

- 작업자는 의뢰인이 "보냈어요" 를 누르지 않았어도 "받았어요" 를 누를 수 있어요.
- 계약금 비율(10~50%)은 의뢰인이 보내기 전(READY)에만 바꿀 수 있어요.
- 수수료는 받지 않아요 (`fee_pct = 0`).
- 이미 있던 계약은 `deposit_pct = 0` 으로 남아요 (예전 모의 결제는 처음에 전액을 결제했어요).

## 공용 DB 에 넣을 때

공용 DB 는 Flyway 를 꺼 두었으니 아래 SQL 을 직접 한 번 실행하고, 테스트 데이터는 `sql/seed/market_sample.sql` 을 다시 실행해요.

## SQL

```sql
-- 외주 돈 흐름 바꾸기: 플랫폼이 돈을 받아 보관했다가 나눠 주는 방식(모의 안전결제) → 계약금 + 직접 송금
--
--   의뢰인이 작업자에게 직접 보내고, Orbit 은 "보냈어요 / 받았어요" 기록만 남겨요 (돈을 받거나 보관하지 않아요).
--   · 계약금 = 총액 × deposit_pct% (기본 30%, 10~50%). 작업자가 "받았어요" 를 누르면 작업이 시작돼요
--   · 잔금 = 총액 − 계약금. 단계 비율대로 나눠서, 단계를 승인하면 그 단계 잔금을 보내요
--   · 모든 단계가 승인되고 잔금 수령까지 확인되면 외주 완료
--
-- 이미 있던 계약은 deposit_pct = 0 (예전 모의 결제는 처음에 전액을 결제했어요). 새 계약부터 기본 30%.

-- 1. 계약: 계약금 비율 · 송금 안내
alter table contracts
    add column deposit_pct    int  not null default 0 check (deposit_pct between 0 and 50),
    add column transfer_guide text;
alter table contracts alter column deposit_pct set default 30;

comment on column contracts.deposit_pct is '계약금 비율 (%). 새 계약 10~50, 예전 계약 0';
comment on column contracts.transfer_guide is '송금 안내 (작업자가 적는 받는 곳). 의뢰인에게 보여요';

-- 2. payments: 계약금 기록. 의뢰인이 보냈다고 표시하면 SENT, 작업자가 받았다고 확인하면 PAID
alter table payments drop constraint if exists payments_provider_check;
alter table payments add constraint payments_provider_check check (provider in ('MOCK', 'TOSS', 'DIRECT'));
alter table payments alter column provider set default 'DIRECT';
alter table payments add column sent_at timestamptz;
alter table payments drop constraint if exists payments_status_check;
alter table payments add constraint payments_status_check
    check (status in ('READY', 'SENT', 'PAID', 'PARTIAL_REFUNDED', 'REFUNDED', 'FAILED', 'CANCELLED'));

comment on column payments.provider is '방식: DIRECT(직접 송금 기록), MOCK(예전 모의 결제), TOSS(토스페이먼츠, 나중에)';
comment on column payments.status is '상태: READY(보내기 전), SENT(의뢰인이 보냈다고 표시), PAID(작업자가 받았다고 확인), CANCELLED ...';
comment on column payments.sent_at is '의뢰인이 보냈다고 표시한 시각';

-- 3. settlements: 계약금도 기록 (팀원 수익 분배에 들어가요) + 잔금 송금 상태
alter table settlements add column contract_id bigint references contracts (id) on delete cascade;
update settlements s set contract_id = m.contract_id from milestones m where m.id = s.milestone_id;
alter table settlements alter column contract_id set not null;
alter table settlements alter column milestone_id drop not null;
alter table settlements
    add column kind    varchar(10) not null default 'MILESTONE' check (kind in ('DEPOSIT', 'MILESTONE')),
    add column sent_at timestamptz;
alter table settlements add constraint settlements_kind_milestone_check
    check ((kind = 'DEPOSIT') = (milestone_id is null));
create unique index uq_settlements_deposit on settlements (contract_id) where kind = 'DEPOSIT';
create index idx_settlements_contract on settlements (contract_id);
alter table settlements drop constraint if exists settlements_status_check;
alter table settlements add constraint settlements_status_check check (status in ('PENDING', 'SENT', 'PAID', 'HELD'));

comment on column settlements.contract_id is '계약 (contracts.id)';
comment on column settlements.kind is '종류: DEPOSIT(계약금), MILESTONE(단계 잔금)';
comment on column settlements.status is '상태: PENDING(보내기 전), SENT(의뢰인이 보냈다고 표시), PAID(작업자가 받았다고 확인), HELD(보류)';
comment on column settlements.sent_at is '의뢰인이 보냈다고 표시한 시각';

-- 4. 분쟁 사유: 돈을 보내지 않아요
alter table disputes drop constraint if exists disputes_reason_check;
alter table disputes add constraint disputes_reason_check
    check (reason in ('NO_APPROVAL', 'NO_RESPONSE', 'REVISION_LIMIT', 'QUALITY', 'NO_PAYMENT', 'OTHER'));
```
