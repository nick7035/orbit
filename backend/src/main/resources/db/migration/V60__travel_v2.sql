-- 여행 템플릿 2차 (V58 다음). develop 이 V59 를 써서 V60 이에요.
-- 공용 DB 에서 손으로 여러 번 실행해도 안전하게 if not exists / do 블록으로 만들었어요.
-- 이 파일이 아직 실행되지 않은 DB 에서도 서버는 켜지고, 아래 기능만 꺼져요 (TripRepository 의 TableCheck).

-- 1) 준비물: "각자 챙기기" (신분증·옷·칫솔처럼 사람마다 따로 챙기는 것)
--    personal = true 면 담당자가 없고, 챙김 체크는 사람마다 trip_packing_checks 에 따로 저장해요
do $$
begin
    if not exists (select 1 from information_schema.columns
                    where table_schema = current_schema() and table_name = 'trip_packing_items' and column_name = 'personal') then
        alter table trip_packing_items add column personal boolean not null default false;
        -- 처음 한 번만: 기본 준비물 중 개인 물건을 각자 챙기기로 바꿔요 (담당자를 정해 둔 것은 그대로)
        update trip_packing_items
           set personal = true, done = false
         where assignee_id is null
           and name in ('신분증', '갈아입을 옷', '잠옷', '겉옷', '칫솔·치약', '세면도구', '휴대폰 충전기', '개인 복용 약');
    end if;
end $$;

create table if not exists trip_packing_checks (
    item_id    bigint      not null references trip_packing_items (id) on delete cascade,
    user_id    bigint      not null references users (id) on delete cascade,
    checked_at timestamptz not null default now(),
    primary key (item_id, user_id)
);

comment on table trip_packing_checks is '여행 준비물 "각자 챙기기" 항목을 누가 챙겼는지 (사람마다 한 행)';

-- 2) 여행 일정: 시간이 지나면 자동 완료 (팀 전체 설정, 팀장·관리자만 켜고 꺼요)
alter table trip_info add column if not exists auto_done boolean not null default false;
-- auto_skip: 사람이 직접 체크를 푼 일정은 다시 자동으로 체크하지 않아요 (날짜·시간을 고치면 다시 대상이 돼요)
alter table trip_schedule_items add column if not exists auto_skip boolean not null default false;
-- auto_checked: 자동으로 완료된 일정 (화면에 "자동" 표시, 시간을 뒤로 미루면 다시 안 한 일정이 돼요)
alter table trip_schedule_items add column if not exists auto_checked boolean not null default false;

-- 3) 여행 일정 종류를 직접 입력 (예: 식사, 관광, 이동). kind(NORMAL·CHECK_IN·CHECK_OUT)는 숙소 체크인·체크아웃 구분용으로 그대로 써요
alter table trip_schedule_items add column if not exists kind_label varchar(20);

-- 4) 여행 사진첩 (팀 클라우드 대신). 사진 주소는 /api/trip/photos/{token} (무작위 32글자, img 태그로 보여요)
--    사진 내용은 대표 사진처럼 StorageService 에 저장하고, 여기에는 위치(storage_key)만 둬요
create table if not exists trip_photos (
    id          bigserial    primary key,
    team_id     bigint       not null references teams (id) on delete cascade,
    token       varchar(32)  not null unique,
    storage_key varchar(255) not null,
    mime_type   varchar(40)  not null,
    size_bytes  bigint       not null default 0,
    taken_on    date         not null,                                  -- 찍은 날 (사진 정보가 없으면 올린 날)
    taken_at    timestamp,                                              -- 찍은 시각 (사진 정보에 있을 때만)
    caption     varchar(200),
    uploaded_by bigint       references users (id) on delete set null,
    created_at  timestamptz  not null default now()
);

create index if not exists trip_photos_team_idx on trip_photos (team_id, taken_on, taken_at, id);

comment on table trip_photos is '여행 사진첩 사진 (팀 하나 = 여행 하나)';

-- 여행 팀 기본 메뉴에 사진첩을 더해요 (이미 있으면 그대로)
update templates
   set default_menus = default_menus || '["photos"]'::jsonb
 where code = 'TRAVEL'
   and not (default_menus ? 'photos');

-- 이미 만든 여행 팀: 저장된 메뉴 순서에서 팀 클라우드 자리를 사진첩(켜짐)으로 바꿔요 (사진첩이 이미 있으면 그대로)
update teams t
   set features = jsonb_set(t.features, '{menus}', (
           select jsonb_agg(case when e ->> 'key' = 'cloud' then jsonb_build_object('key', 'photos', 'on', true) else e end
                            order by o)
             from jsonb_array_elements(t.features -> 'menus') with ordinality as x (e, o)))
 where t.template = 'TRAVEL'
   and jsonb_typeof(t.features -> 'menus') = 'array'
   and (t.features -> 'menus') @> '[{"key": "cloud"}]'
   and not ((t.features -> 'menus') @> '[{"key": "photos"}]');

-- 5) 여행 도우미(AI) 대화 기록: 사람마다 따로 저장해요 (다른 팀원에게는 안 보여요)
create table if not exists trip_chat_messages (
    id         bigserial    primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    user_id    bigint       not null references users (id) on delete cascade,
    role       varchar(10)  not null check (role in ('user', 'assistant')),
    content    text         not null,
    places     jsonb,                                                   -- AI 가 추천하고 카카오에서 찾은 장소들
    model      varchar(60),                                             -- 답한 모델 (가짜 모드면 fake)
    created_at timestamptz  not null default now()
);

create index if not exists trip_chat_messages_owner_idx on trip_chat_messages (team_id, user_id, id);

comment on table trip_chat_messages is '여행 팀 옆 패널의 여행 도우미 대화 (사람마다 따로)';
