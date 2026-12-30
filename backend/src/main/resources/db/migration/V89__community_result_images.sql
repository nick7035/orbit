-- "이 설계도로 만들었어요" 결과물 사진 (한 결과물에 5장까지)
-- 설계도 사진 표(community.recipe_images)와 따로 둬요: 그 표는 "설계도에 안 붙은 사진은 24시간 뒤 지우기"라서 같이 쓰면 결과물 사진이 지워져요
-- 쓰는 창에서 먼저 올리고, 결과물을 저장할 때 result_id 를 채워요
create table community.recipe_result_images (
    id          bigint generated always as identity primary key,
    token       varchar(32) not null unique check (token ~ '^[0-9a-f]{32}$'),
    result_id   bigint references community.recipe_results (id) on delete cascade,
    position    int check (position between 1 and 5),
    uploaded_by bigint not null references orbit.users (id) on delete cascade,
    storage_key varchar(500) not null,
    mime_type   varchar(50) not null check (mime_type in ('image/png', 'image/jpeg', 'image/gif', 'image/webp')),
    size_bytes  bigint not null check (size_bytes > 0),
    created_at  timestamptz not null default now(),
    constraint recipe_result_images_attached_check check ((result_id is null) = (position is null))
);
create index recipe_result_images_result_idx on community.recipe_result_images (result_id, position);
create index recipe_result_images_unused_idx on community.recipe_result_images (uploaded_by, created_at) where result_id is null;

comment on table community.recipe_result_images is '결과물 사진. 파일 내용은 저장소의 storage_key 위치에 있어요';
comment on column community.recipe_result_images.result_id is '붙은 결과물. null 이면 아직 저장하지 않은 사진이고 24시간 뒤에 지워요';
