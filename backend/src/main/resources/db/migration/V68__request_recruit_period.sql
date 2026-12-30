-- 의뢰의 "마감 희망일" 하나를 둘로 나눠요.
--   recruit_until: 모집 마감일 (이날까지 지원을 받아요. 지나면 의뢰 찾기에서 내려가고 새 지원을 막아요)
--   work_days    : 희망 작업 기간 (외주가 시작된 날부터 며칠 안에 끝내길 원하는지. 비면 협의)
-- 날짜로 박힌 마감 희망일은 작업자를 고르는 동안 실제 작업 기간이 줄어드는 문제가 있었어요.
-- due_date 칸은 지우지 않고 남겨 둬요 (더는 쓰지 않아요). 여러 번 실행해도 안전해요.

alter table client_requests add column if not exists recruit_until date;
alter table client_requests add column if not exists work_days integer;

do $$
begin
    if not exists (select 1 from pg_constraint where conname = 'client_requests_work_days_check') then
        alter table client_requests add constraint client_requests_work_days_check
            check (work_days is null or work_days between 1 and 365);
    end if;
end $$;

-- 예전 의뢰 옮기기: 작업 기간 = 마감 희망일 - 올린 날, 모집 마감일 = 올린 날 + 14일
-- 아직 모집 중인 의뢰는 갑자기 내려가지 않게 오늘부터 7일은 더 받아요
update client_requests
   set work_days = case when due_date is not null then least(365, greatest(1, due_date - created_at::date)) end
 where work_days is null and due_date is not null;

update client_requests
   set recruit_until = case when status = 'OPEN' then greatest(created_at::date + 14, current_date + 7)
                            else created_at::date + 14 end
 where recruit_until is null;

-- V67 의 "알림 보낸 시각" 은 이제 모집 마감 알림에 써요
do $$
begin
    if exists (select 1 from information_schema.columns
                where table_name = 'client_requests' and column_name = 'due_notified_at')
       and not exists (select 1 from information_schema.columns
                where table_name = 'client_requests' and column_name = 'recruit_notified_at') then
        alter table client_requests rename column due_notified_at to recruit_notified_at;
    end if;
end $$;
alter table client_requests add column if not exists recruit_notified_at timestamptz;
update client_requests set recruit_notified_at = null where status = 'OPEN' and recruit_until >= current_date;

create index if not exists idx_client_requests_recruit on client_requests (recruit_until) where status = 'OPEN';

comment on column client_requests.recruit_until is '모집 마감일: 이날까지 지원을 받아요. 지나면 의뢰 찾기에서 내려가고 새 지원을 막아요';
comment on column client_requests.work_days is '희망 작업 기간(일): 외주가 시작된 날부터. 비면 협의';
comment on column client_requests.recruit_notified_at is '모집 기간이 끝났다고 의뢰인에게 알린 시각 (모집 마감일을 바꾸면 비워요)';
comment on column client_requests.due_date is '(더 쓰지 않아요) 예전 마감 희망일. recruit_until · work_days 로 나눴어요';

-- 받은 요청함(외부 의뢰 직접 입력 포함)도 작업 기간으로
alter table studio_inbox add column if not exists work_days integer;
update studio_inbox i
   set work_days = least(365, greatest(1, i.due_date - i.created_at::date))
 where i.work_days is null and i.due_date is not null;
comment on column studio_inbox.work_days is '희망 작업 기간(일). 마켓 의뢰면 의뢰의 값을 복사해요';
