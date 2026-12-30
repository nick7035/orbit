# V21 ⑧ AI: 자료 자동 요약·태그

원본: `backend/src/main/resources/db/migration/V21__file_ai_summary.sql`

바뀐 테이블: `files` (AI 요약 상태 칸 추가). 팀별 켜기·끄기는 `teams.features` 의 `aiFileSummary` (없으면 켜짐)

```sql
-- ⑧ AI: 자료 자동 요약·태그
-- 번호: V18 은 알림(feature/notification), V19·V20 은 실시간 코딩(feature/live-code-github) 이 써요.
--       팀에서 정한 합치는 순서(알림 → 주간 리포트 → 기여도 → 실시간 코딩 → AI)에 맞춰 V21 이에요.
-- 파일을 올리면 AI 가 세 줄 요약과 태그를 만들어 files.ai_summary, files.ai_tags 에 넣어요 (칸은 V5 에 이미 있어요).
-- 여기서는 "지금 요약이 어떤 상태인지"를 담는 칸만 더해요.
-- 팀별 켜기·끄기는 teams.features 의 "aiFileSummary" (true/false, 없으면 켜짐) 로 해요.

alter table files
    add column ai_status     varchar(10)
        check (ai_status in ('PENDING', 'RUNNING', 'DONE', 'FAILED', 'SKIPPED')),
    add column ai_version_id bigint references file_versions (id) on delete set null,
    add column ai_attempts   int          not null default 0,
    add column ai_error      varchar(300),
    add column ai_model      varchar(100),
    add column ai_started_at timestamptz,
    add column ai_updated_at timestamptz;

-- 처리할 파일 찾기 (대기·처리 중인 것만)
create index idx_files_ai_queue on files (ai_status, id) where ai_status in ('PENDING', 'RUNNING');
-- 태그로 거르기 (ai_tags @> '["발표"]')
create index idx_files_ai_tags on files using gin (ai_tags jsonb_path_ops);

comment on column files.ai_status is 'AI 요약 상태: PENDING(대기), RUNNING(처리 중), DONE(완료), FAILED(실패), SKIPPED(요약하지 않는 형식). null 이면 요청한 적 없음';
comment on column files.ai_version_id is 'AI 가 요약한 버전. 최신 버전(current_version_id)과 다르면 예전 버전의 요약이에요';
comment on column files.ai_attempts is 'AI 요약을 시도한 횟수 (실패하면 다시 시도해요)';
comment on column files.ai_error is 'AI 요약에 실패했거나 건너뛴 이유 (화면에 보여 줘요)';
comment on column files.ai_model is 'AI 요약에 쓴 모델';
comment on column files.ai_started_at is 'AI 요약을 시작한 시각 (처리 중에 서버가 꺼졌는지 알아보려고)';
comment on column files.ai_updated_at is 'AI 요약이 끝난 시각';
```
