-- 팀마다 다른 프로필(이름·사진)을 없애요. 모든 팀에서 계정 이름(별명 → 이름)과 계정 사진이 보여요.
-- 정해 두었던 값(team_member_profiles)은 지우지 않고 남겨 둬요. 되돌리려면 V72 의 두 함수로 다시 바꾸면 돼요.

create or replace function orbit.member_name(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select coalesce(nullif(u.nickname, ''), u.name)
      from orbit.users u where u.id = p_user
$$;

create or replace function orbit.member_avatar(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select u.avatar_url
      from orbit.users u where u.id = p_user
$$;
