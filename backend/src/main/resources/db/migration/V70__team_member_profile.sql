-- 프로젝트 안에서의 내 이름·사진. 팀을 나가도 남아요 (지난 글에 그때 이름이 보이게, P4)
create table team_member_profiles (
    team_id            bigint       not null references teams (id) on delete cascade,
    user_id            bigint       not null references users (id) on delete cascade,
    display_name       varchar(50),
    avatar_url         varchar(500),           -- /api/users/avatars/{token} 또는 /avatars/{preset}.svg
    avatar_token       varchar(32)  unique,    -- 이 프로젝트에 올린 사진 (없으면 null)
    avatar_storage_key varchar(500),
    avatar_mime        varchar(50),
    updated_at         timestamptz  not null default now(),
    primary key (team_id, user_id)
);

-- 프로젝트 안에서 보일 이름: 프로젝트 표시 이름 → 별명 → 이름 (나간 사람도 프로필이 있으면 그 이름)
create function member_name(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select coalesce(
             nullif((select p.display_name from team_member_profiles p where p.team_id = p_team and p.user_id = p_user), ''),
             nullif(u.nickname, ''), u.name)
      from users u where u.id = p_user
$$;

-- 프로젝트 안에서 보일 사진 주소 (걸러 내기는 Java 의 UserAvatars.shown 이 그대로 해요)
create function member_avatar(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select coalesce(nullif((select p.avatar_url from team_member_profiles p where p.team_id = p_team and p.user_id = p_user), ''),
                    u.avatar_url)
      from users u where u.id = p_user
$$;
