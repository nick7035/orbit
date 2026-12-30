# V30 할 일 검토 (배정 → 제출 → 검토 → 완료)

원본: `backend/src/main/resources/db/migration/V30__task_review.sql` · 설계: `docs/할일검토.md`

바뀐 테이블: `task_columns`·`template_columns` (`stage` 추가, 팀·템플릿마다 4칸), `tasks` (`submitted_at`·`approved_at`·`reject_count` 추가), 새 테이블 `task_events` (카드 기록)

V27 은 마켓 외주, V28 은 카카오 로그인, V29 는 채팅방 만든 사람이 써서 겹치지 않게 V30 으로 했어요.

```sql
-- 할 일 보드: 배정 → 제출 → 검토 → 완료 (설계: docs/할일검토.md)
-- 칸마다 단계(stage)를 붙이고, 보드는 언제나 4칸(할 일·진행 중·검토 중·완료)이 되게 맞춰요.
-- 완료 기준(task_columns.is_done, tasks.completed_at)은 그대로라 대시보드·주간 리포트·기여도 쿼리는 안 바뀌어요.

-- ── 1. 팀 보드 칸에 단계 붙이기 ─────────────────────────────

alter table task_columns add column stage varchar(20);

-- 완료 칸 → DONE
update task_columns set stage = 'DONE' where is_done;

-- 팀마다 완료가 아닌 칸 중 맨 앞 칸 → TODO
update task_columns c set stage = 'TODO'
 where not c.is_done
   and c.id = (select c2.id from task_columns c2
                where c2.team_id = c.team_id and not c2.is_done
                order by c2.position, c2.id limit 1);

-- 나머지: 이름에 리뷰·검토가 있으면 REVIEW, 할 일·백로그·아이디어면 TODO(맨 앞 칸과 합쳐요), 아니면 IN_PROGRESS
-- (예: 백로그 / 할 일 / 진행 중 / 코드 리뷰 / 완료 → 백로그·할 일이 할 일 칸 하나로)
update task_columns set stage = case
        when name ~ '(리뷰|검토)' then 'REVIEW'
        when name ~* '(할 ?일|백로그|아이디어|todo|backlog)' then 'TODO'
        else 'IN_PROGRESS' end
 where stage is null;

-- 같은 단계 칸이 여럿이면 맨 앞 칸 하나만 남겨요. 카드를 먼저 그 칸으로 옮기고 나머지 칸은 지워요
update tasks t
   set column_id = (select k.id from task_columns k
                     where k.team_id = c.team_id and k.stage = c.stage
                     order by k.position, k.id limit 1)
  from task_columns c
 where c.id = t.column_id
   and exists (select 1 from task_columns k
                where k.team_id = c.team_id and k.stage = c.stage
                  and (k.position, k.id) < (c.position, c.id));

delete from task_columns c
 where exists (select 1 from task_columns k
                where k.team_id = c.team_id and k.stage = c.stage
                  and (k.position, k.id) < (c.position, c.id));

-- 없는 단계 칸은 새로 만들어요 (예: 조별 과제에는 검토 칸이 없었어요)
insert into task_columns (team_id, name, position, is_done, stage)
select t.id, s.name, s.ord, s.stage = 'DONE', s.stage
  from teams t
 cross join (values ('TODO', '할 일', 1), ('IN_PROGRESS', '진행 중', 2),
                    ('REVIEW', '검토 중', 3), ('DONE', '완료', 4)) as s (stage, name, ord)
 where not exists (select 1 from task_columns c where c.team_id = t.id and c.stage = s.stage);

-- 칸 순서를 단계 순서로, 완료 표시도 단계에 맞게
update task_columns
   set position = case stage when 'TODO' then 1 when 'IN_PROGRESS' then 2 when 'REVIEW' then 3 else 4 end,
       is_done = (stage = 'DONE');

-- 옛 코드 서버(단계를 모르는 팀원 PC)가 팀을 만들며 칸을 넣어도 단계가 채워지게 해요
create function task_columns_fill_stage() returns trigger
language plpgsql as $$
begin
    if new.stage is null then
        new.stage := case
            when new.is_done then 'DONE'
            when new.position <= 1 then 'TODO'
            when new.name ~ '(리뷰|검토)' then 'REVIEW'
            when new.name ~* '(할 ?일|백로그|아이디어|todo|backlog)' then 'TODO'
            else 'IN_PROGRESS'
        end;
    end if;
    return new;
end;
$$;

create trigger trg_task_columns_fill_stage
    before insert on task_columns
    for each row execute function task_columns_fill_stage();

alter table task_columns alter column stage set not null;
alter table task_columns add constraint ck_task_columns_stage
    check (stage in ('TODO', 'IN_PROGRESS', 'REVIEW', 'DONE'));
alter table task_columns add constraint uq_task_columns_team_stage unique (team_id, stage);

-- ── 2. 템플릿 칸도 4단계로 ─────────────────────────────

alter table template_columns add column stage varchar(20);

update template_columns set stage = 'DONE' where is_done;
update template_columns c set stage = 'TODO'
 where not c.is_done
   and c.id = (select c2.id from template_columns c2
                where c2.template_id = c.template_id and not c2.is_done
                order by c2.position, c2.id limit 1);
update template_columns set stage = case
        when name ~ '(리뷰|검토)' then 'REVIEW'
        when name ~* '(할 ?일|백로그|아이디어|todo|backlog)' then 'TODO'
        else 'IN_PROGRESS' end
 where stage is null;

-- 같은 단계 칸이 여럿이면 맨 앞 칸 하나만 남겨요 (공용 DB 의 개발 템플릿은 5칸이었어요)
delete from template_columns c
 where exists (select 1 from template_columns k
                where k.template_id = c.template_id and k.stage = c.stage
                  and (k.position, k.id) < (c.position, c.id));

-- 순서 칸(position)은 템플릿 안에서 중복 불가라, 새 칸은 잠깐 뒤쪽 번호로 넣었다가 아래에서 맞춰요
insert into template_columns (template_id, name, position, is_done, stage)
select t.id, s.name, 100 + s.ord, s.stage = 'DONE', s.stage
  from templates t
 cross join (values ('TODO', '할 일', 1), ('IN_PROGRESS', '진행 중', 2),
                    ('REVIEW', '검토 중', 3), ('DONE', '완료', 4)) as s (stage, name, ord)
 where not exists (select 1 from template_columns c where c.template_id = t.id and c.stage = s.stage);

update template_columns set position = position + 1000;
update template_columns
   set position = case stage when 'TODO' then 1 when 'IN_PROGRESS' then 2 when 'REVIEW' then 3 else 4 end,
       is_done = (stage = 'DONE');

alter table template_columns alter column stage set not null;
alter table template_columns add constraint ck_template_columns_stage
    check (stage in ('TODO', 'IN_PROGRESS', 'REVIEW', 'DONE'));
alter table template_columns add constraint uq_template_columns_stage unique (template_id, stage);

-- ── 3. 카드: 제출·승인 시각, 반려 횟수 ─────────────────────────────

alter table tasks add column submitted_at timestamptz;
alter table tasks add column approved_at  timestamptz;
alter table tasks add column reject_count int not null default 0;

-- 이미 검토 칸에 있던 카드는 마지막으로 바뀐 시각에 제출한 걸로 봐요
update tasks t set submitted_at = t.updated_at
  from task_columns c
 where c.id = t.column_id and c.stage = 'REVIEW';

-- 이미 완료된 카드는 완료한 시각에 승인된 걸로 봐요
update tasks t set completed_at = coalesce(t.completed_at, t.updated_at),
                   approved_at  = coalesce(t.completed_at, t.updated_at)
  from task_columns c
 where c.id = t.column_id and c.stage = 'DONE';

-- 진행 중·검토 중인데 담당자가 없으면 할 일 칸으로 (진행 중 이후 단계는 언제나 담당자가 있어요)
update tasks t
   set column_id = (select k.id from task_columns k where k.team_id = t.team_id and k.stage = 'TODO'),
       submitted_at = null
  from task_columns c
 where c.id = t.column_id and c.stage in ('IN_PROGRESS', 'REVIEW') and t.assignee_id is null;

-- ── 4. 카드 기록 ─────────────────────────────

create table task_events (
    id             bigint generated always as identity primary key,
    task_id        bigint       not null references tasks (id) on delete cascade,
    actor_id       bigint       references users (id) on delete set null,
    kind           varchar(20)  not null,
    target_user_id bigint       references users (id) on delete set null,
    message        text,
    links          text,
    created_at     timestamptz  not null default now(),
    check (kind in ('CREATED', 'ASSIGNED', 'UNASSIGNED', 'STARTED', 'SUBMITTED', 'CANCELED',
                    'APPROVED', 'REJECTED', 'REOPENED', 'RELEASED'))
);
create index idx_task_events_task on task_events (task_id, created_at, id);

comment on column task_columns.stage is '단계: TODO(할 일)·IN_PROGRESS(진행 중)·REVIEW(검토 중)·DONE(완료). 팀마다 단계별 칸 하나';
comment on column template_columns.stage is '단계: TODO·IN_PROGRESS·REVIEW·DONE (팀을 만들 때 task_columns.stage 로 복사)';
comment on column tasks.submitted_at is '마지막으로 제출한 시각 (검토 중·완료일 때). 반려·제출 취소·다시 열기면 비워요';
comment on column tasks.approved_at is '팀장·관리자가 승인한 시각. completed_at 은 승인된 제출의 제출 시각이에요';
comment on column tasks.reject_count is '반려된 횟수';
comment on table task_events is '할 일 카드 기록 (만들기·배정·시작·제출·취소·승인·반려·다시 열기·담당자가 팀을 나감)';
comment on column task_events.id is '기본 키 (자동 증가)';
comment on column task_events.task_id is '카드 (tasks.id)';
comment on column task_events.actor_id is '한 사람 (users.id). 자동으로 생긴 기록이면 null';
comment on column task_events.kind is '종류: CREATED·ASSIGNED·UNASSIGNED·STARTED·SUBMITTED·CANCELED·APPROVED·REJECTED·REOPENED·RELEASED';
comment on column task_events.target_user_id is '배정받은 사람·팀을 나간 사람 (users.id)';
comment on column task_events.message is '제출 메모·반려 피드백·승인 한마디·다시 연 이유';
comment on column task_events.links is '제출 링크 (줄바꿈으로 구분, 5개까지)';
comment on column task_events.created_at is '기록 시각';
```
