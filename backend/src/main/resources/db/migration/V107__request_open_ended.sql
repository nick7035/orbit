-- 견적 받는 기간을 꼭 정하지 않아도 되게 (12/24)
--   recruit_auto = true 면 의뢰인이 마감일을 정하지 않은 의뢰예요 ("전문가를 고를 때까지").
--   잊힌 의뢰가 계속 남지 않게 recruit_until 에는 알아서 끝나는 날(30일 뒤)을 넣어 둬요.
--   지금까지 올라온 의뢰는 모두 마감일이 있으니 false 예요.
alter table market.client_requests add column if not exists recruit_auto boolean not null default false;
alter table market.client_requests add column if not exists recruit_remind_at timestamptz;
comment on column market.client_requests.recruit_auto is '견적 마감일을 정하지 않았어요 (recruit_until 은 알아서 끝나는 날)';
comment on column market.client_requests.recruit_remind_at is '곧 끝난다고 의뢰인에게 미리 알린 시각 (끝나는 날을 바꾸면 비워요)';
