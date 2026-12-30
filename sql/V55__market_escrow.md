# V55 외주 안전결제 (크몽 방식)

외주 결제를 "직접 송금 기록"에서 **안전결제(에스크로)** 로 바꿔요.

- 의뢰인이 **총액을 먼저 결제**하면 Orbit 이 보관하고 작업이 시작돼요 (팀 공간도 이때 만들어져요)
- 작업자가 납품 → 의뢰인이 **단계를 승인하면** 그 단계 금액(총액 × 단계 비율)에서 **수수료를 뺀 돈이 바로 지급**돼요
- 응답이 없으면 납품 후 N일 뒤 자동 승인(기존 동작) → 지급
- 모든 단계가 승인되면 외주 완료
- 지금은 **모의 결제**예요. "결제하기"를 누르면 결제된 것으로 처리해요 (실제 PG 는 나중에). `payments.provider = 'MOCK'`
- 수수료: `orbit.market.fee-pct` (기본 10%). 계약마다 `contracts.fee_pct` 에 그때 값을 저장해요
- 새 계약을 안전결제로 만들지: `orbit.market.escrow` (기본 true, false 면 예전 직접 송금)
- **이미 있던 계약은 `pay_mode = 'DIRECT'` 그대로** (계약금 + 직접 송금 기록 흐름 유지)
- API: `POST /api/market/payments/{orderId}/pay` {method: CARD|TRANSFER}

## SQL

```sql
alter table contracts
    add column pay_mode varchar(10) not null default 'DIRECT' check (pay_mode in ('DIRECT', 'ESCROW'));

-- 안전결제는 총액 전부를 먼저 결제하므로 계약금 비율이 100 까지 올라가요 (직접 송금은 10~50 그대로, 서비스에서 확인)
alter table contracts drop constraint if exists contracts_deposit_pct_check;
alter table contracts add constraint contracts_deposit_pct_check check (deposit_pct between 0 and 100);

comment on column contracts.pay_mode is '결제 방식: DIRECT(직접 송금 기록), ESCROW(Orbit 안전결제: 결제 → 보관 → 단계 승인마다 지급)';
```

- 번호: develop 에 V48(기여도 파일 리뷰)·V51(프로필 사진)이 들어오고, 같은 feature/market 안에서도 V48~V50 이 두 번 쓰여서 마켓 마이그레이션을 V52~V57 로 다시 옮겼어요.
