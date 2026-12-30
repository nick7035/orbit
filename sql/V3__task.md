# V3 ② 할 일 보드

원본: `backend/src/main/resources/db/migration/V3__task.sql`

테이블 3개: `sprints`, `task_columns`, `tasks`

```sql
-- ② 할 일 보드
-- 카드와 파일 연결(task_files)은 파일 테이블이 생기는 V5 에 있어요.

create table sprints (
    id         bigint generated always as identity primary key,
    team_id    bigint not null references teams (id) on delete cascade,
    number     int    not null,                           -- 1주차 = 1
    start_date date   not null,
    end_date   date   not null,
    unique (team_id, number),
    check (end_date >= start_date)
);

create table task_columns (
    id       bigint generated always as identity primary key,
    team_id  bigint       not null references teams (id) on delete cascade,
    name     varchar(50)  not null,                       -- 템플릿마다 다름 (할 일·진행 중·리뷰 대기·완료 등)
    position int          not null,
    is_done  boolean      not null default false          -- 이 열로 옮기면 완료
);
create index idx_task_columns_team on task_columns (team_id, position);

create table tasks (
    id               bigint generated always as identity primary key,
    team_id          bigint       not null references teams (id) on delete cascade,
    number           int          not null,               -- 팀 안에서 #번호
    sprint_id        bigint       references sprints (id) on delete set null,
    column_id        bigint       not null references task_columns (id),
    title            varchar(200) not null,
    description      text,
    tag              varchar(30),                         -- 분야 태그
    assignee_id      bigint       references users (id) on delete set null,
    due_at           timestamptz,
    position         int          not null default 0,     -- 열 안 순서
    review_requested boolean      not null default false,
    reviewer_id      bigint       references users (id) on delete set null,
    created_by       bigint       references users (id) on delete set null,
    completed_at     timestamptz,
    created_at       timestamptz  not null default now(),
    updated_at       timestamptz  not null default now(),
    unique (team_id, number)
);
create index idx_tasks_board    on tasks (team_id, column_id, position);
create index idx_tasks_sprint   on tasks (sprint_id);
create index idx_tasks_assignee on tasks (assignee_id);
create index idx_tasks_due_open on tasks (due_at) where completed_at is null; -- 마감 알림 스케줄러용
```
