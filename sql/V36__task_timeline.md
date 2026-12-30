# V36 할 일 타임라인 (마일스톤 · 선행 작업)

원본: `backend/src/main/resources/db/migration/V36__task_timeline.sql` · 설계: `docs/타임라인.md`

마켓(V33·V34)·채팅 공지(V35)가 먼저 번호를 써서 V36 으로 옮겼어요. 공용 DB 에는 33 → 35 → 36 순서로 기록 번호를 고쳤어요.

바뀐 테이블: `tasks` (`milestone_id` 추가), 새 테이블 `task_milestones`, `task_dependencies`

```sql
-- 할 일 타임라인(간트 차트): 마일스톤(큰 단계)과 선행 작업 (설계: docs/타임라인.md)
-- 할 일 막대는 tasks.start_date ~ tasks.due_date 로 그려요 (V32). 여기서는 묶음과 화살표만 더해요

-- ── 1. 마일스톤: 자료조사 → 기획안 → 발표자료 → 리허설 같은 큰 단계 ─────────────

create table task_milestones (
    id         bigint generated always as identity primary key,
    team_id    bigint       not null references teams (id) on delete cascade,
    title      varchar(100) not null,
    start_date date         not null,
    end_date   date         not null,
    position   int          not null default 0,
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now(),
    check (end_date >= start_date)
);
create index idx_task_milestones_team on task_milestones (team_id, start_date, position);

-- 할 일이 속한 마일스톤 (없어도 돼요). 마일스톤을 지우면 할 일은 '마일스톤 없음' 으로
alter table tasks add column milestone_id bigint references task_milestones (id) on delete set null;
create index idx_tasks_milestone on tasks (milestone_id);

-- ── 2. 선행 작업: depends_on_id 가 끝나야 task_id 를 시작해요 (타임라인의 화살표) ─────────────

create table task_dependencies (
    task_id       bigint      not null references tasks (id) on delete cascade,
    depends_on_id bigint      not null references tasks (id) on delete cascade,
    created_by    bigint      references users (id) on delete set null,
    created_at    timestamptz not null default now(),
    primary key (task_id, depends_on_id),
    check (task_id <> depends_on_id)
);
create index idx_task_dependencies_on on task_dependencies (depends_on_id);

comment on table task_milestones is '할 일 타임라인의 큰 단계 (예: 자료조사, 기획안, 발표 준비). 기간과 순서가 있어요';
comment on column tasks.milestone_id is '이 할 일이 속한 마일스톤 (task_milestones.id). 없으면 null';
comment on table task_dependencies is '선행 작업: depends_on_id 할 일이 끝나야 task_id 할 일을 시작해요. 순환은 서버가 막아요';
```
