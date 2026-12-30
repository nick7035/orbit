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
