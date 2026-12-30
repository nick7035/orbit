-- 여행 경비 · 예상 경비 (여행 3차). 떠나기 전에 항목별로 얼마 쓸지 적어 두고 예산과 비교해요.
-- 실제 지출(trip_expenses)과 따로 저장해요. 공용 DB 에서 손으로 여러 번 실행해도 안전하게 if not exists 로 만들었어요.
-- 이 파일이 아직 실행되지 않은 DB 에서도 서버는 켜지고, 예상 경비만 꺼져요 (TripRepository 의 TableCheck).

create table if not exists trip_expense_estimates (
    id         bigint generated always as identity primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    category   varchar(12)  not null,                     -- TRANSPORT, STAY, FOOD, SIGHT, SHOPPING, ETC
    title      varchar(100) not null,
    amount     bigint       not null check (amount >= 0),
    memo       varchar(300),
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now()
);

create index if not exists idx_trip_expense_estimates_team on trip_expense_estimates (team_id, id);
