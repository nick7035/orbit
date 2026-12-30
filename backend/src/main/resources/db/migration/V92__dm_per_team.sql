-- 1:1 대화를 프로젝트(팀)마다 따로 둬요. 같은 두 사람이라도 프로젝트가 다르면 다른 대화방이에요.
-- 대화 창은 지금 고른 프로젝트의 사람과 대화만 보여 줘요.

alter table orbit.dm_threads add column team_id bigint references orbit.teams (id) on delete cascade;

-- 예전 대화(사람별 하나)는 두 사람이 같이 있는 프로젝트 중 가장 최근에 만든 곳으로 옮겨요.
-- 같이 있는 프로젝트가 없으면 team_id 가 비어서 어느 프로젝트에도 보이지 않아요 (지우지는 않아요).
update orbit.dm_threads t
   set team_id = (select x.team_id
                    from orbit.team_members x
                    join orbit.team_members y on y.team_id = x.team_id and y.user_id = t.user_high_id
                    join orbit.teams g on g.id = x.team_id
                   where x.user_id = t.user_low_id
                   order by g.created_at desc, g.id desc
                   limit 1);

alter table orbit.dm_threads drop constraint dm_threads_pair;
alter table orbit.dm_threads add constraint dm_threads_pair unique (team_id, user_low_id, user_high_id);
create index idx_dm_threads_team on orbit.dm_threads (team_id);

comment on table orbit.dm_threads is '1:1 대화방. 프로젝트마다 두 사람에 하나';
comment on column orbit.dm_threads.team_id is '대화한 프로젝트 (teams.id). 비어 있으면 프로젝트를 나누기 전 대화로, 어디에도 보이지 않아요';
