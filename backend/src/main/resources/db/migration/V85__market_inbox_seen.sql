-- 의뢰함 항목을 열어 본 때 (12/21). 메뉴의 "의뢰함" 숫자는 아직 안 열어 본 새 의뢰만 세요.
-- 내가 지원했거나 직접 가져온 의뢰는 넣을 때 바로 본 것으로 해요.
alter table studio_inbox add column if not exists seen_at timestamptz;
-- 이미 있던 항목은 본 것으로 (지금까지는 열어 봐도 숫자가 안 줄어서 1 이 계속 남아 있었어요)
update studio_inbox set seen_at = coalesce(updated_at, created_at, now()) where seen_at is null;
