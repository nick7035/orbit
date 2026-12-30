alter table team_members
    add column dashboard_layout  jsonb,
    add column dashboard_version integer not null default 0;
comment on column team_members.dashboard_layout  is '내 팀 현황 대시보드 배치 (위젯 목록·설정·포스트잇·바로가기, JSON). 없으면 기본 배치';
comment on column team_members.dashboard_version is '대시보드 배치 버전. 저장할 때마다 1 올라가요 (두 창 동시 저장 충돌 확인)';
