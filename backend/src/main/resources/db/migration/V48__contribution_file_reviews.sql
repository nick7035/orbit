-- 기여도: 파일 검토
-- 파일은 올리기만 해서는 기여 점수가 없고, 팀장·관리자가 승인한 파일만 올린 사람에게 점수가 가요 (파일 하나에 한 번).
-- 공용 DB 에 손으로 실행할 수 있게 여러 번 실행해도 안전하게 만들었어요 (if not exists).
--
-- 검토 기록이 없는 파일은 "대기"예요. 단, 할 일 제출에 붙어 승인된 파일(task_event_files)은
-- 기록이 없어도 "승인"으로 봐요 (카드 승인 = 첨부 검토). 그래서 기존 파일을 이 표에 옮겨 담지 않아요.
-- 관련 업무 카드는 기존 task_files·task_event_files 를 그대로 써요.

create table if not exists file_reviews (
    file_id       bigint       primary key references files (id) on delete cascade,
    status        varchar(10),
    reviewer_id   bigint       references users (id) on delete set null,
    reviewed_at   timestamptz,
    reject_reason text,
    purpose       varchar(300),
    updated_at    timestamptz  not null default now(),
    constraint ck_file_reviews_status check (status in ('PENDING', 'APPROVED', 'REJECTED'))
);
create index if not exists idx_file_reviews_status on file_reviews (status);

create table if not exists file_review_logs (
    id          bigint generated always as identity primary key,
    file_id     bigint       not null references files (id) on delete cascade,
    actor_id    bigint       references users (id) on delete set null,
    from_status varchar(10)  not null,
    to_status   varchar(10)  not null,
    reason      text,
    created_at  timestamptz  not null default now()
);
create index if not exists idx_file_review_logs_file on file_review_logs (file_id, created_at, id);

comment on table file_reviews is '파일 검토 (기여도). 행이 없으면 대기, 단 승인된 할 일 제출에 붙은 파일은 승인으로 봐요';
comment on column file_reviews.file_id is '파일 (files.id). 새 버전·이름 바꾸기는 같은 파일이라 검토도 하나예요';
comment on column file_reviews.status is '검토 상태: PENDING(대기)·APPROVED(승인)·REJECTED(반려). null 이면 아직 아무도 정하지 않았어요 (승인된 제출 첨부면 승인, 아니면 대기)';
comment on column file_reviews.reviewer_id is '마지막으로 승인·반려한 팀장·관리자 (users.id)';
comment on column file_reviews.reviewed_at is '마지막으로 승인·반려한 시각. 기여도 기간은 승인 시각으로 나눠요';
comment on column file_reviews.reject_reason is '반려 사유';
comment on column file_reviews.purpose is '파일 용도 설명 (올린 사람이나 팀장·관리자가 적어요)';
comment on column file_reviews.updated_at is '마지막으로 바뀐 시각';
comment on table file_review_logs is '파일 검토 상태가 바뀐 기록 (승인·반려·대기로 되돌리기)';
comment on column file_review_logs.id is '기본 키 (자동 증가)';
comment on column file_review_logs.file_id is '파일 (files.id)';
comment on column file_review_logs.actor_id is '바꾼 사람 (users.id)';
comment on column file_review_logs.from_status is '바뀌기 전 상태 (승인된 제출 첨부로 자동 승인이었으면 APPROVED)';
comment on column file_review_logs.to_status is '바뀐 상태';
comment on column file_review_logs.reason is '반려 사유나 한마디';
comment on column file_review_logs.created_at is '기록 시각';
