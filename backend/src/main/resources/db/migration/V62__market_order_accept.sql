-- (처음엔 V60 이었는데 develop 의 V60(여행 2차)과 겹쳐서 V62 로 옮겼어요. 여러 번 실행해도 안전해요)
-- 서비스 주문 수락: 서비스(패키지)를 결제해도 바로 작업이 시작되지 않고, 작업자가 "수락" 해야 시작돼요.
-- accepted_at 이 비어 있는 동안은 수락 대기예요. 작업자가 거절하면 보관금을 전액 환불하고 외주를 취소해요.
-- 의뢰(지원 결정)·견적 수락으로 만든 외주는 이미 서로 합의한 거라 만들 때 바로 수락된 것으로 둬요.
alter table contracts add column if not exists accepted_at timestamptz;

-- 이미 있는 외주는 모두 수락된 것으로 (지금 진행 중인 일이 멈추지 않게)
update contracts set accepted_at = coalesce(started_at, created_at) where accepted_at is null;

comment on column contracts.accepted_at is '작업자가 주문을 수락한 시각. 서비스 주문은 결제 뒤 이 값이 비어 있으면 수락 대기';
