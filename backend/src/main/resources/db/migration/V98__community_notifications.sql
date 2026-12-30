-- 커뮤니티 알림: Launchpad 머리말의 종에서만 봐요. Orbit 알림(orbit.notifications)과 섞이지 않아요. 설계: docs/커뮤니티-알림-설계.md
-- 제목 · 닉네임 · 질문 내용 · 상 이름 · 거절 이유는 복사해 두지 않고, 읽을 때 원래 표에서 가져와요.

create table community.community_notifications (
    id         bigint generated always as identity primary key,
    user_id    bigint      not null references orbit.users (id) on delete cascade,
    kind       varchar(20) not null
               check (kind in ('QUESTION', 'REPLY', 'SETUP_APPROVED', 'SETUP_REJECTED', 'AWARD', 'RESULT')),
    recipe_id  bigint      references community.recipes (id) on delete cascade,
    comment_id bigint,
    result_id  bigint,
    contest_id bigint      references community.contests (id) on delete cascade,
    review_key varchar(64),
    label      varchar(200),
    read_at    timestamptz,
    created_at timestamptz not null default now(),
    -- 질문 · 결과물은 같은 설계도의 것만
    foreign key (comment_id, recipe_id) references community.recipe_comments (id, recipe_id) on delete cascade,
    foreign key (result_id, recipe_id) references community.recipe_results (id, recipe_id) on delete cascade,
    -- AWARD 만 설계도를 비워요. 발표가 설계도를 가리키는 줄을 넣으면 참가 취소와 서로 기다리다 멈춰요
    constraint community_notifications_recipe_check check ((recipe_id is null) = (kind = 'AWARD')),
    constraint community_notifications_comment_check check ((comment_id is not null) = (kind in ('QUESTION', 'REPLY'))),
    constraint community_notifications_result_check check ((result_id is not null) = (kind = 'RESULT')),
    constraint community_notifications_contest_check check ((contest_id is not null) = (kind = 'AWARD')),
    constraint community_notifications_key_check
        check ((review_key is not null) = (kind in ('SETUP_APPROVED', 'SETUP_REJECTED'))),
    constraint community_notifications_label_check
        check ((label is not null) = (kind in ('SETUP_APPROVED', 'SETUP_REJECTED')))
);

create unique index community_notifications_comment_key
    on community.community_notifications (user_id, comment_id) where comment_id is not null;
create unique index community_notifications_result_key
    on community.community_notifications (user_id, result_id) where result_id is not null;
create unique index community_notifications_contest_key
    on community.community_notifications (user_id, contest_id) where contest_id is not null;
create unique index community_notifications_setup_key
    on community.community_notifications (user_id, recipe_id, review_key) where review_key is not null;

create index community_notifications_user_idx on community.community_notifications (user_id, id desc);
create index community_notifications_unread_idx on community.community_notifications (user_id) where read_at is null;
-- 원래 줄을 지울 때 함께 지우려고
create index community_notifications_recipe_idx
    on community.community_notifications (recipe_id) where recipe_id is not null;
create index community_notifications_comment_idx
    on community.community_notifications (comment_id) where comment_id is not null;
create index community_notifications_result_idx
    on community.community_notifications (result_id) where result_id is not null;
create index community_notifications_contest_idx
    on community.community_notifications (contest_id) where contest_id is not null;

comment on table community.community_notifications is '커뮤니티 알림. Launchpad 머리말의 종에서만 보여요';
comment on column community.community_notifications.user_id is '받는 사람';
comment on column community.community_notifications.kind is 'QUESTION 질문 | REPLY 답글 | SETUP_APPROVED · SETUP_REJECTED 설정 확인 | AWARD 수상 | RESULT 결과물';
comment on column community.community_notifications.recipe_id is '어느 설계도인지. AWARD 는 비우고 참가작에서 찾아요';
comment on column community.community_notifications.comment_id is '질문 · 답글 알림이 가리키는 글';
comment on column community.community_notifications.result_id is '결과물 알림이 가리키는 결과물';
comment on column community.community_notifications.contest_id is '수상 알림의 콘테스트';
comment on column community.community_notifications.review_key is '설정 알림의 확인 지문';
comment on column community.community_notifications.label is '설정 이름. 설정은 고치면 행이 새로 들어가서 이름만 남겨 둬요';
comment on column community.community_notifications.read_at is '읽은 때. 비어 있으면 안 읽음';
comment on column community.community_notifications.created_at is '알림이 생긴 때';
