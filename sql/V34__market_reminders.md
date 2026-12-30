# V34 외주 돈 알림 기록

외주 정기 검사(10분마다, `AutoApproveScheduler`)가 같은 알림을 두 번 보내지 않게 "알림 보낸 시각" 칸을 더해요.

| 상황 | 기한 (설정) | 하는 일 |
| --- | --- | --- |
| 계약금을 안 보냄 (READY) | 48시간 (`orbit.market.deposit-remind-hours`) | 의뢰인에게 "곧 자동 취소돼요" |
| 계약금을 안 보냄 (READY) | 72시간 (`orbit.market.deposit-expire-hours`) | **자동 취소** + 양쪽 알림. 의뢰로 시작한 계약이면 의뢰를 다시 고를 수 있게 되돌려요 |
| 계약금 보냈다고 했는데 확인 안 함 (SENT) | 24시간 (`orbit.market.confirm-remind-hours`) | 작업자에게 "받았는지 확인해 주세요" (자동 취소는 안 해요) |
| 승인한 단계 잔금을 안 보냄 (PENDING) | 72시간 (`orbit.market.balance-remind-hours`) | 의뢰인에게 "잔금을 보내 주세요" |
| 잔금 보냈다고 했는데 확인 안 함 (SENT) | 24시간 | 작업자에게 "받았는지 확인해 주세요" |

상태가 바뀌면(보냈어요) `reminded_at` 을 비워서 다음 상태 알림을 한 번 더 보낼 수 있어요.
개발할 때는 `DEV_AUTH=true` 로 켜고 `POST /api/dev/market/waiting-money` 로 바로 돌려 볼 수 있어요.

## SQL

```sql
-- 외주 돈 알림 기록: 같은 알림을 두 번 보내지 않게 (스케줄러가 10분마다 검사해요)
--   payments.reminded_at    계약금 READY → 의뢰인에게 "곧 자동 취소돼요", SENT → 작업자에게 "받았는지 확인해 주세요"
--   settlements.reminded_at 잔금 PENDING → 의뢰인에게 "잔금을 보내 주세요", SENT → 작업자에게 "받았는지 확인해 주세요"
-- 상태가 바뀌면(보냈어요) 다시 비워서 다음 상태 알림을 한 번 더 보낼 수 있게 해요.
alter table payments    add column reminded_at timestamptz;
alter table settlements add column reminded_at timestamptz;

comment on column payments.reminded_at is '지금 상태로 알림을 보낸 시각 (상태가 바뀌면 비워요)';
comment on column settlements.reminded_at is '지금 상태로 알림을 보낸 시각 (상태가 바뀌면 비워요)';

-- 계약금 대기 자동 취소·알림 검사용
create index idx_payments_waiting on payments (status, created_at) where status in ('READY', 'SENT');
create index idx_settlements_waiting on settlements (status) where status in ('PENDING', 'SENT');
```
