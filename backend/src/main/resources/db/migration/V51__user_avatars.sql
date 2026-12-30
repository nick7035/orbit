-- 프로필 사진 파일 (users.avatar_url 이 /api/users/avatars/{token} 일 때 그 token 의 내용)
create table if not exists user_avatars (
    token        varchar(32)  primary key check (token ~ '^[0-9a-f]{32}$'),
    user_id      bigint       not null unique references users (id) on delete cascade,
    storage_key  varchar(500) not null,
    mime_type    varchar(20)  not null check (mime_type in ('image/png', 'image/jpeg', 'image/webp')),
    size_bytes   bigint       not null,
    created_at   timestamptz  not null default now()
);

comment on table user_avatars is '프로필 사진 파일. 한 사람에 0~1줄 (users.avatar_url 이 가리키는 것만 남겨요)';
