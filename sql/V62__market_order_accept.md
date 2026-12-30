# V62 서비스 주문 수락

서비스(패키지)를 결제해도 바로 작업이 시작되지 않게 해요. 작업자가 **수락**해야 시작돼요.

- 결제하면 외주는 진행 중(`IN_PROGRESS`)이지만 `accepted_at` 이 비어 있어서 **수락 대기**예요. 이때는 팀 공간을 만들지 않고, 납품도 할 수 없어요
- 작업자가 **수락**하면 `accepted_at` 이 채워지고 팀 공간이 생기고, 그 서비스 대화방으로 넘어가 의뢰인과 바로 이야기해요
- 작업자가 **거절**하면 사유를 적어야 해요. 보관금은 전액 의뢰인에게 환불되고 외주는 취소되며, 사유는 대화방 메시지로 의뢰인에게 가요
- 의뢰(지원 결정)·견적 수락으로 만든 외주는 이미 서로 합의한 거라 만들 때 바로 수락된 것으로 둬요
- API: `POST /api/market/contracts/{id}/order/accept`, `POST /api/market/contracts/{id}/order/decline` (body `{reason}`), 작업자만. 둘 다 `{threadId, contract}` 를 돌려줘요

## SQL

```sql
alter table contracts add column if not exists accepted_at timestamptz;

update contracts set accepted_at = coalesce(started_at, created_at) where accepted_at is null;

comment on column contracts.accepted_at is '작업자가 주문을 수락한 시각. 서비스 주문은 결제 뒤 이 값이 비어 있으면 수락 대기';
```
