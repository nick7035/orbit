# V9 ⑧ AI·기여도

원본: `backend/src/main/resources/db/migration/V9__ai_activity.sql`

테이블 6개: `ai_summaries`, `ai_task_suggestions`, `document_chunks`, `ai_qa_logs`, `weekly_reports`, `activity_logs`

```sql
-- ⑧ AI·기여도
-- AI 는 다른 영역의 데이터를 읽기만 하고, 결과만 여기에 저장해요.

create extension if not exists vector; -- pgvector (docker-compose 의 DB 이미지가 pgvector/pgvector:pg18 이어야 해요)

create table ai_summaries (
    id              bigint generated always as identity primary key,
    room_id         bigint      not null references chat_rooms (id) on delete cascade,
    user_id         bigint      references users (id) on delete set null,          -- 요청한 사람
    from_message_id bigint      references chat_messages (id) on delete set null,
    to_message_id   bigint      references chat_messages (id) on delete set null,
    format          varchar(30),                                                   -- 템플릿별 요약 형식
    content         jsonb       not null,                                          -- 결정, 논의 중, 나에게 요청
    model           varchar(100),
    created_at      timestamptz not null default now()
);
create index idx_ai_summaries_room on ai_summaries (room_id, to_message_id);

create table ai_task_suggestions (
    id                bigint generated always as identity primary key,
    team_id           bigint      not null references teams (id) on delete cascade,
    source_message_id bigint      references chat_messages (id) on delete set null,
    payload           jsonb       not null,                                        -- 제목, 담당자, 마감
    status            varchar(10) not null default 'PENDING'
                      check (status in ('PENDING', 'ACCEPTED', 'REJECTED')),
    task_id           bigint      references tasks (id) on delete set null,        -- 수락하면 만든 카드
    decided_by        bigint      references users (id) on delete set null,
    created_at        timestamptz not null default now()
);
create index idx_ai_task_suggestions_team on ai_task_suggestions (team_id, status);

-- RAG: 자료를 잘게 나눈 조각과 벡터. 검색은 항상 team_id 로 거르고 해요.
create table document_chunks (
    id              bigint generated always as identity primary key,
    team_id         bigint       not null references teams (id) on delete cascade,
    file_version_id bigint       not null references file_versions (id) on delete cascade,
    chunk_index     int          not null,
    content         text         not null,
    embedding       vector(1024),                                                  -- bge-m3 기준 1024차원
    created_at      timestamptz  not null default now(),
    unique (file_version_id, chunk_index)
);
create index idx_document_chunks_team      on document_chunks (team_id);
create index idx_document_chunks_embedding on document_chunks using hnsw (embedding vector_cosine_ops);

create table ai_qa_logs (
    id         bigint generated always as identity primary key,
    team_id    bigint      not null references teams (id) on delete cascade,
    user_id    bigint      references users (id) on delete set null,
    question   text        not null,
    answer     text,
    sources    jsonb,                                                              -- 출처 파일
    model      varchar(100),
    created_at timestamptz not null default now()
);
create index idx_ai_qa_logs_team on ai_qa_logs (team_id, created_at desc);

create table weekly_reports (
    id         bigint generated always as identity primary key,
    team_id    bigint      not null references teams (id) on delete cascade,
    week_start date        not null,
    content    jsonb       not null,                                               -- 완료, 밀린 일, 다음 마감
    message_id bigint      references chat_messages (id) on delete set null,      -- 채팅에 올린 글
    created_at timestamptz not null default now(),
    unique (team_id, week_start)
);

-- 기여도 그래프의 재료
create table activity_logs (
    id         bigint generated always as identity primary key,
    team_id    bigint      not null references teams (id) on delete cascade,
    user_id    bigint      references users (id) on delete set null,
    type       varchar(20) not null
               check (type in ('CHAT', 'UPLOAD', 'TASK_DONE', 'VOTE', 'COMMIT', 'REVIEW', 'CODE_EDIT')),
    ref_type   varchar(20),
    ref_id     bigint,
    weight     int         not null default 1,                                     -- 기여도 가중치
    created_at timestamptz not null default now()
);
create index idx_activity_logs_team on activity_logs (team_id, created_at);
create index idx_activity_logs_user on activity_logs (team_id, user_id);
```
