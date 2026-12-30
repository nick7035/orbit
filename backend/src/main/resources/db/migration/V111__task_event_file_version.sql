-- 제출에 붙인 파일이 그때의 버전을 가리키게 해요.
-- 같은 파일에 새 버전이 올라오면, 예전 제출을 열어도 최신 내용이 보였어요
alter table orbit.task_event_files
    add column file_version_id bigint references orbit.file_versions (id) on delete set null;

-- 예전 제출은 제출한 때까지 올라온 마지막 버전으로 채워요
update orbit.task_event_files ef
   set file_version_id = (select v.id from orbit.file_versions v
                           where v.file_id = ef.file_id and v.created_at <= e.created_at
                           order by v.version_no desc limit 1)
  from orbit.task_events e
 where e.id = ef.event_id;

create index idx_task_event_files_version on orbit.task_event_files (file_version_id);
comment on column orbit.task_event_files.file_version_id is '제출한 때의 파일 버전 (file_versions.id). 모르면 null 이고 지금 버전을 보여 줘요';
