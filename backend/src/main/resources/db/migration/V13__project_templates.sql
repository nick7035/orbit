-- 프로젝트 템플릿 (V12 는 테이블·컬럼 주석이라 다음 번호 V13 을 써요)
-- 새 팀을 만들 때 고르는 템플릿 4개(조별 과제, 개발 프로젝트, 공모전, 빈 템플릿)와
-- 템플릿마다 다른 할 일 보드 기본 열(→ 팀을 만들 때 task_columns 로 복사)을 저장해요.
-- ERD: docs/erd/01-member-team.mmd

create table templates (
    id          bigint generated always as identity primary key,
    code        varchar(20)  not null unique,              -- teams.template 에 들어가는 값
    name        varchar(50)  not null,                     -- 화면에 보이는 이름
    description varchar(200) not null,
    sort_order  int          not null default 0,           -- 목록 순서
    created_at  timestamptz  not null default now()
);

create table template_columns (
    id          bigint generated always as identity primary key,
    template_id bigint      not null references templates (id) on delete cascade,
    name        varchar(50) not null,                      -- 보드 열 이름 (task_columns.name 으로 복사)
    position    int         not null,                      -- 열 순서 (1부터)
    is_done     boolean     not null default false,        -- 완료 열
    unique (template_id, position)
);

insert into templates (code, name, description, sort_order) values
    ('STUDY',   '조별 과제',     '과제, 조별 발표, 캡스톤처럼 마감이 정해진 프로젝트',              1),
    ('DEV',     '개발 프로젝트', '해커톤, 사이드 프로젝트처럼 코드가 중심인 프로젝트',              2),
    ('CONTEST', '공모전',        '아이디어·디자인 공모전처럼 제출 양식과 심사 일정이 있는 프로젝트', 3),
    ('BLANK',   '빈 템플릿',     '필요한 기능만 골라서 처음부터 직접 구성하는 프로젝트',            4);

insert into template_columns (template_id, name, position, is_done)
select t.id, c.name, c.position, c.is_done
  from templates t
  join (values
    ('STUDY',   '할 일',     1, false),
    ('STUDY',   '진행 중',   2, false),
    ('STUDY',   '완료',      3, true),
    ('DEV',     '할 일',     1, false),
    ('DEV',     '진행 중',   2, false),
    ('DEV',     '리뷰 대기', 3, false),
    ('DEV',     '완료',      4, true),
    ('CONTEST', '아이디어',  1, false),
    ('CONTEST', '준비 중',   2, false),
    ('CONTEST', '검토',      3, false),
    ('CONTEST', '제출 완료', 4, true),
    ('BLANK',   '할 일',     1, false),
    ('BLANK',   '완료',      2, true)
  ) as c (code, name, position, is_done) on c.code = t.code;

-- 팀은 위 템플릿 중 하나로만 만들 수 있어요
alter table teams
    add constraint fk_teams_template foreign key (template) references templates (code);

-- 테이블·컬럼 주석 (docs/erd/comments.txt 와 같은 내용)
comment on table templates is '프로젝트 템플릿 (조별 과제, 개발 프로젝트, 공모전, 빈 템플릿)';
comment on column templates.id is '기본 키 (자동 증가)';
comment on column templates.code is '템플릿 코드: STUDY, DEV, CONTEST, BLANK (teams.template 에 들어가는 값, 중복 불가)';
comment on column templates.name is '화면에 보이는 템플릿 이름';
comment on column templates.description is '템플릿 설명';
comment on column templates.sort_order is '목록 순서 (작을수록 앞)';
comment on column templates.created_at is '만든 시각';

comment on table template_columns is '템플릿의 기본 보드 칸 (팀을 만들 때 task_columns 로 복사)';
comment on column template_columns.id is '기본 키 (자동 증가)';
comment on column template_columns.template_id is '템플릿 (templates.id)';
comment on column template_columns.name is '칸 이름 (할 일·진행 중·완료 등)';
comment on column template_columns.position is '칸 순서 (1부터)';
comment on column template_columns.is_done is '완료 칸인지 (이 칸으로 옮기면 완료)';
