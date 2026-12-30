-- 노션 2차 수정: 혼자 쓰기 템플릿 · 팀 인원 제한과 인원 늘리기 결제 · 오래 안 쓴 팀 알림
-- 공용 DB 에서 여러 번 실행해도 안전하게 if not exists / on conflict 로 만들었어요.

-- 1) 혼자 쓰기 템플릿 (SOLO). teams.template 검사에 SOLO 를 더해요
alter table teams drop constraint if exists teams_template_check;
alter table teams add constraint teams_template_check
    check (template in ('STUDY', 'DEV', 'CONTEST', 'BLANK', 'TRAVEL', 'SOLO'));

-- 팀 대화·팀 클라우드는 고정 메뉴라 항상 켜져요. 회의·주간 리포트·기여도처럼 여럿이 쓰는 메뉴는 처음엔 꺼 둬요
insert into templates (code, name, description, sort_order, default_menus)
values ('SOLO', '혼자 쓰기',
        '혼자 진행하는 프로젝트예요. 회의·기여도처럼 여럿이 쓰는 메뉴는 끄고 할 일·자료·일정만으로 가볍게 시작해요. 나중에 팀원을 부르면 팀 설정에서 메뉴를 다시 켤 수 있어요.',
        4, '["board", "cloud", "calendar", "code"]'::jsonb)
on conflict (code) do nothing;

-- 목록 순서: 조별 과제 1 · 개발 프로젝트 2 · 여행 3 · 혼자 쓰기 4 · 빈 템플릿 5
update templates set sort_order = 5 where code = 'BLANK';

-- 보드 칸은 빈 템플릿(할 일·진행 중·완료)과 같아요
insert into template_columns (template_id, name, position, is_done, stage)
select so.id, c.name, c.position, c.is_done, c.stage
  from templates so
  join templates b on b.code = 'BLANK'
  join template_columns c on c.template_id = b.id
 where so.code = 'SOLO'
on conflict (template_id, position) do nothing;

-- 2) 팀 인원 제한. 무료는 5명까지, 인원 늘리기를 결제하면 늘어나요.
--    이미 5명이 넘는 팀은 지금 인원까지 그대로 쓸 수 있게 그 수로 맞춰요 (아무도 쫓겨나지 않아요)
alter table teams add column if not exists member_limit integer not null default 5;
alter table teams drop constraint if exists teams_member_limit_check;
alter table teams add constraint teams_member_limit_check check (member_limit between 1 and 1000);
update teams t
   set member_limit = m.cnt
  from (select team_id, count(*)::int as cnt from team_members group by team_id) m
 where m.team_id = t.id and m.cnt > t.member_limit;

-- 인원 늘리기 결제 기록 (시연용 결제: 실제 결제사는 거치지 않아요)
create table if not exists orbit.team_payments (
    id          bigint generated always as identity primary key,
    team_id     bigint       not null references teams (id) on delete cascade,
    user_id     bigint       references users (id) on delete set null,
    item        varchar(30)  not null,                    -- SEATS_5: 팀원 5명 추가
    seats       integer      not null check (seats > 0),
    amount      integer      not null check (amount >= 0), -- 원
    paid_at     timestamptz  not null default now()
);
create index if not exists idx_team_payments_team on team_payments (team_id, paid_at desc);

comment on column teams.member_limit is '팀에 들어올 수 있는 최대 인원 (무료 5명, 인원 늘리기 결제로 늘어나요)';
comment on table team_payments is '팀 인원 늘리기 결제 기록 (시연용, 실제 결제 없음)';

-- 3) 오래 안 쓴 팀 알림: 마지막으로 팀장에게 알림을 보낸 시각 (7일마다 다시 보내요)
alter table teams add column if not exists idle_notified_at timestamptz;
comment on column teams.idle_notified_at is '30일 넘게 안 쓴 팀이라고 팀장에게 마지막으로 알린 시각';
