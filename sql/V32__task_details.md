# V32 할 일 카드 속성·체크리스트·댓글

원본: `backend/src/main/resources/db/migration/V32__task_details.sql` · 설계: `docs/할일검토.md` (Plane 참고)

바뀐 테이블: `tasks` (`priority`·`start_date`·`stage_changed_at` 추가), 새 테이블 `task_labels`, `task_checklist_items`, `task_comments`, `task_comment_mentions`, `task_comment_reactions`

```sql
-- 할 일 카드 속성·체크리스트·댓글 (설계: docs/할일검토.md, Plane 참고)
-- 우선순위·시작일·라벨, 체크리스트(하위 할 일), 카드 댓글(@멘션·이모지 반응), 지금 단계에 들어온 시각

-- ── 1. 카드 속성 ─────────────────────────────

alter table tasks add column priority varchar(10) not null default 'NONE';
alter table tasks add constraint ck_tasks_priority check (priority in ('URGENT', 'HIGH', 'MEDIUM', 'LOW', 'NONE'));
alter table tasks add column start_date date;
-- 지금 단계(칸)에 들어온 시각. "검토 중 2일째" 처럼 보여 줘요. 기존 카드는 마지막으로 바뀐 시각으로 채워요
alter table tasks add column stage_changed_at timestamptz;
update tasks set stage_changed_at = updated_at;
alter table tasks alter column stage_changed_at set default now();
alter table tasks alter column stage_changed_at set not null;

-- 라벨: 카드마다 여러 개 (예: 자료조사, 디자인, 개발). 팀에서 쓴 라벨이 고르기 목록이 돼요
create table task_labels (
    task_id bigint      not null references tasks (id) on delete cascade,
    name    varchar(30) not null,
    primary key (task_id, name)
);
create index idx_task_labels_name on task_labels (name);

-- ── 2. 체크리스트 (하위 할 일) ─────────────────────────────

create table task_checklist_items (
    id         bigint generated always as identity primary key,
    task_id    bigint       not null references tasks (id) on delete cascade,
    title      varchar(200) not null,
    done       boolean      not null default false,
    position   int          not null default 0,
    done_by    bigint       references users (id) on delete set null,
    done_at    timestamptz,
    created_by bigint       references users (id) on delete set null,
    created_at timestamptz  not null default now()
);
create index idx_task_checklist_task on task_checklist_items (task_id, position, id);

-- ── 3. 댓글 · 멘션 · 반응 ─────────────────────────────

create table task_comments (
    id         bigint generated always as identity primary key,
    task_id    bigint      not null references tasks (id) on delete cascade,
    author_id  bigint      references users (id) on delete set null,
    body       text        not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz,
    deleted_at timestamptz
);
create index idx_task_comments_task on task_comments (task_id, created_at, id);

create table task_comment_mentions (
    comment_id bigint not null references task_comments (id) on delete cascade,
    user_id    bigint not null references users (id) on delete cascade,
    primary key (comment_id, user_id)
);

create table task_comment_reactions (
    comment_id bigint      not null references task_comments (id) on delete cascade,
    user_id    bigint      not null references users (id) on delete cascade,
    emoji      varchar(16) not null,
    created_at timestamptz not null default now(),
    primary key (comment_id, user_id, emoji)
);

-- ── 설명 ─────────────────────────────

comment on column tasks.priority is '우선순위: URGENT(긴급)·HIGH(높음)·MEDIUM(보통)·LOW(낮음)·NONE(없음)';
comment on column tasks.start_date is '시작일 (선택). 마감일보다 늦을 수 없어요';
comment on column tasks.stage_changed_at is '지금 단계(칸)에 들어온 시각';
comment on table task_labels is '할 일 라벨 (카드마다 여러 개)';
comment on column task_labels.task_id is '카드 (tasks.id)';
comment on column task_labels.name is '라벨 이름 (30자까지)';
comment on table task_checklist_items is '할 일 체크리스트 (하위 할 일)';
comment on column task_checklist_items.id is '기본 키 (자동 증가)';
comment on column task_checklist_items.task_id is '카드 (tasks.id)';
comment on column task_checklist_items.title is '항목 내용';
comment on column task_checklist_items.done is '끝냈는지';
comment on column task_checklist_items.position is '순서 (작을수록 위)';
comment on column task_checklist_items.done_by is '체크한 사람 (users.id)';
comment on column task_checklist_items.done_at is '체크한 시각';
comment on column task_checklist_items.created_by is '만든 사람 (users.id)';
comment on column task_checklist_items.created_at is '만든 시각';
comment on table task_comments is '할 일 카드 댓글';
comment on column task_comments.id is '기본 키 (자동 증가)';
comment on column task_comments.task_id is '카드 (tasks.id)';
comment on column task_comments.author_id is '쓴 사람 (users.id)';
comment on column task_comments.body is '내용';
comment on column task_comments.created_at is '쓴 시각';
comment on column task_comments.updated_at is '고친 시각 (안 고쳤으면 null)';
comment on column task_comments.deleted_at is '지운 시각 (지웠으면 "삭제된 댓글"로 보여요)';
comment on table task_comment_mentions is '댓글에서 @로 부른 사람 (알림이 가요)';
comment on column task_comment_mentions.comment_id is '댓글 (task_comments.id)';
comment on column task_comment_mentions.user_id is '부른 사람 (users.id)';
comment on table task_comment_reactions is '댓글 이모지 반응';
comment on column task_comment_reactions.comment_id is '댓글 (task_comments.id)';
comment on column task_comment_reactions.user_id is '반응한 사람 (users.id)';
comment on column task_comment_reactions.emoji is '이모지';
comment on column task_comment_reactions.created_at is '반응한 시각';
```
