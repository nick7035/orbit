-- 여행 템플릿 (TRAVEL). V52~V57 은 feature/market 이 쓰고 있어서 V58 을 써요.
-- 팀 하나 = 여행 하나 (국내). 여행 정보·일정·경비·준비물·저장한 장소를 trip_* 표에 저장해요.
-- 공용 DB 에서 손으로 여러 번 실행해도 안전하게 if not exists / on conflict 로 만들었어요.
-- 팀이 지워지면 trip_* 행도 같이 지워져요 (on delete cascade).
-- 새 팀 만들기 목록에서 공모전(CONTEST) 자리에 여행이 들어가요. 공모전은 목록에서만 빠지고
-- (서버 코드 Templates.RETIRED) 행은 남겨요: 이미 만든 공모전 팀이 templates 를 가리키고 있어서예요.

-- 0) teams.template 검사(V2)에 TRAVEL 을 더해요. 지웠다 다시 만들어서 여러 번 실행해도 같아요
alter table teams drop constraint if exists teams_template_check;
alter table teams add constraint teams_template_check
    check (template in ('STUDY', 'DEV', 'CONTEST', 'BLANK', 'TRAVEL'));

-- 1) 템플릿 한 행 + 기본 메뉴 (여행 메뉴 키는 TeamMenus.TRAVEL 과 같아요)
insert into templates (code, name, description, sort_order, default_menus)
values ('TRAVEL', '여행',
        '친구·가족과 함께 떠나는 국내 여행이에요. 날짜별 일정, 경비, 준비물, 가 볼 곳을 한곳에서 같이 챙겨요.',
        3, '["itinerary","places","map","expenses","packing","favorites","chat"]'::jsonb)
on conflict (code) do nothing;

-- 목록 순서: 조별 과제 1 · 개발 프로젝트 2 · 여행 3 (공모전이 있던 자리) · 빈 템플릿 4
update templates set sort_order = 3 where code = 'TRAVEL';

-- 여행 팀도 할 일 보드 칸을 복사하는 공통 흐름을 타요 (보드 메뉴는 없지만 칸이 있어야 기존 기능이 안전해요).
-- 빈 템플릿(BLANK)의 칸을 그대로 복사해요 (단계 stage 까지 같아요)
insert into template_columns (template_id, name, position, is_done, stage)
select tr.id, c.name, c.position, c.is_done, c.stage
  from templates tr
  join templates b on b.code = 'BLANK'
  join template_columns c on c.template_id = b.id
 where tr.code = 'TRAVEL'
on conflict (template_id, position) do nothing;

-- 2) 여행 정보 (팀당 한 행)
create table if not exists trip_info (
    team_id            bigint       primary key references teams (id) on delete cascade,
    destination        varchar(60),                                  -- 여행지 이름 (예: 강릉·속초)
    region_code        varchar(20),                                  -- 날씨 지역 (WeatherRegion 코드, 예: GANGWON_EAST)
    start_date         date,
    end_date           date,
    budget             bigint       not null default 0 check (budget >= 0),   -- 전체 예산 (원)
    cover_token        varchar(32)  unique,                          -- 대표 사진 주소 /api/trip/covers/{token}
    cover_storage_key  varchar(255),
    cover_mime_type    varchar(40),
    packing_seeded     boolean      not null default false,          -- 기본 준비물을 넣었는지
    updated_at         timestamptz  not null default now(),
    check (end_date is null or start_date is null or end_date >= start_date)
);

-- 3) 저장한 장소 (즐겨찾기). 실제 API 에서 받은 값만 저장해요 (source: KAKAO, TOURAPI)
create table if not exists trip_places (
    id           bigint generated always as identity primary key,
    team_id      bigint        not null references teams (id) on delete cascade,
    source       varchar(10)   not null,
    external_id  varchar(60)   not null,
    kind         varchar(10)   not null,                   -- FOOD, SIGHT, STAY, ETC
    name         varchar(120)  not null,
    category     varchar(120),                             -- 출처가 준 분류 글자 그대로
    address      varchar(200),
    road_address varchar(200),
    phone        varchar(40),
    lat          double precision,
    lng          double precision,
    place_url    varchar(300),
    image_url    varchar(500),
    saved_by     bigint        references users (id) on delete set null,
    created_at   timestamptz   not null default now(),
    unique (team_id, source, external_id)
);
create index if not exists idx_trip_places_team on trip_places (team_id);

-- 4) 여행 일정 (날짜별 동선·시간표)
create table if not exists trip_schedule_items (
    id               bigint generated always as identity primary key,
    team_id          bigint       not null references teams (id) on delete cascade,
    day              date         not null,
    position         int          not null default 0,
    start_time       time,
    duration_minutes int          check (duration_minutes is null or duration_minutes between 0 and 1440),
    title            varchar(100) not null,
    place_name       varchar(120),                         -- 직접 입력한 장소
    place_id         bigint       references trip_places (id) on delete set null,
    kind             varchar(12)  not null default 'NORMAL', -- NORMAL, CHECK_IN, CHECK_OUT
    memo             varchar(500),
    done             boolean      not null default false,
    created_by       bigint       references users (id) on delete set null,
    created_at       timestamptz  not null default now()
);
create index if not exists idx_trip_schedule_team_day on trip_schedule_items (team_id, day, position);

-- 5) 여행 경비
create table if not exists trip_expenses (
    id          bigint generated always as identity primary key,
    team_id     bigint       not null references teams (id) on delete cascade,
    spent_on    date         not null,
    category    varchar(12)  not null,                     -- TRANSPORT, STAY, FOOD, SIGHT, SHOPPING, ETC
    title       varchar(100) not null,
    amount      bigint       not null check (amount >= 0),
    paid_by     bigint       references users (id) on delete set null,
    memo        varchar(300),
    created_by  bigint       references users (id) on delete set null,
    created_at  timestamptz  not null default now()
);
create index if not exists idx_trip_expenses_team on trip_expenses (team_id, spent_on);

-- 6) 준비물
create table if not exists trip_packing_items (
    id          bigint generated always as identity primary key,
    team_id     bigint       not null references teams (id) on delete cascade,
    category    varchar(12)  not null,                     -- DOCS, CLOTHES, TOILETRY, ELECTRONIC, MEDICINE, ETC
    name        varchar(60)  not null,
    done        boolean      not null default false,
    assignee_id bigint       references users (id) on delete set null,
    position    int          not null default 0,
    created_at  timestamptz  not null default now()
);
create index if not exists idx_trip_packing_team on trip_packing_items (team_id, position);

comment on table trip_info is '여행 팀의 여행 정보 (팀 하나 = 여행 하나, 국내)';
comment on table trip_places is '여행 팀이 저장한 장소 (카카오 로컬·한국관광공사에서 받은 값만)';
comment on table trip_schedule_items is '여행 일정: 날짜별 동선과 시간표';
comment on table trip_expenses is '여행 경비 지출';
comment on table trip_packing_items is '여행 준비물';
