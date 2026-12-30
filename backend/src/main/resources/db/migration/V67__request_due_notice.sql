-- 마감 희망일이 지난 모집 중 의뢰: 의뢰인에게 한 번만 알리려고 알린 시각을 적어 둬요.
-- 의뢰인이 마감 희망일을 바꾸면 비워서, 새 날짜가 지나면 다시 알려요. 여러 번 실행해도 안전해요
alter table client_requests add column if not exists due_notified_at timestamptz;

comment on column client_requests.due_notified_at is '마감 희망일이 지났다고 의뢰인에게 알린 시각 (마감 희망일을 바꾸면 비워요)';
