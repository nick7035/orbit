-- 커뮤니티 팔로우: 팔로우한 사람이 새 설계도를 올리면 Launchpad 종으로 알려요. 설계: docs/커뮤니티-팔로우-설계.md
-- community.recipe_follows(발사 기록)와는 다른 표예요.

create table community.member_follows (
    id          bigint generated always as identity primary key,
    follower_id bigint      not null references orbit.users (id) on delete cascade,
    target_id   bigint      not null references orbit.users (id) on delete cascade,
    created_at  timestamptz not null default now(),
    constraint member_follows_pair_key unique (follower_id, target_id),
    constraint member_follows_self_check check (follower_id <> target_id)
);
-- 내 팔로잉 목록
create index member_follows_follower_idx on community.member_follows (follower_id, id desc);
-- 팔로워 수, 알림 받을 사람
create index member_follows_target_idx on community.member_follows (target_id, follower_id);

comment on table community.member_follows is '커뮤니티 팔로우. 누가 팔로우했는지는 아무에게도 안 보여 주고 수만 보여 줘요. 발사 기록은 recipe_follows';
comment on column community.member_follows.id is '팔로우 번호. 팔로잉 목록의 순서와 더 보기에 써요';
comment on column community.member_follows.follower_id is '팔로우한 사람';
comment on column community.member_follows.target_id is '팔로우받은 사람';
comment on column community.member_follows.created_at is '팔로우한 때';

-- 알림 종류에 "팔로우한 사람의 새 설계도"를 더해요
alter table community.community_notifications drop constraint community_notifications_kind_check;
alter table community.community_notifications add constraint community_notifications_kind_check
    check (kind in ('QUESTION', 'REPLY', 'SETUP_APPROVED', 'SETUP_REJECTED', 'AWARD', 'RESULT', 'NEW_RECIPE'));
create unique index community_notifications_new_recipe_key
    on community.community_notifications (user_id, recipe_id) where kind = 'NEW_RECIPE';
comment on column community.community_notifications.kind is 'QUESTION 질문 | REPLY 답글 | SETUP_APPROVED · SETUP_REJECTED 설정 확인 | AWARD 수상 | RESULT 결과물 | NEW_RECIPE 팔로우한 사람의 새 설계도';
