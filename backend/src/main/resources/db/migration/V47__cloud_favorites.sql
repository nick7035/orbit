-- 팀 클라우드 즐겨찾기
-- 사람마다 자기 즐겨찾기만 가져요 (다른 팀원에게는 보이지 않아요).
-- 파일이 영구 삭제되거나 회원이 탈퇴하면 함께 지워져요. 휴지통에 있는 동안은 남겨 두고 목록에서만 빼요.
-- Flyway 를 끈 공용 DB 에서 손으로 실행해도 되게, 여러 번 실행해도 괜찮아요.

create table if not exists cloud_favorites (
    user_id    bigint      not null references users (id) on delete cascade,
    file_id    bigint      not null references files (id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (user_id, file_id)
);
create index if not exists idx_cloud_favorites_file on cloud_favorites (file_id);

comment on table cloud_favorites is '팀 클라우드 즐겨찾기 (회원마다 따로)';
