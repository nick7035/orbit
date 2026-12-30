-- 팀 보관 (처음엔 V59 였는데 develop 의 V59(채팅방 멤버)·V60(여행 2차)과 겹쳐서 V61 로, 다시 develop 의 V61(회의 참여 확인)과 겹쳐서 V63 으로 옮겼어요. 여러 번 실행해도 안전해요)
--
--   외주 팀 공간(contracts.workspace_team_id)은 외주가 완료되거나 결제 뒤 취소되면 자동으로 보관돼요.
--   보관된 팀은 지워지지 않고 그대로 열어 볼 수 있어요. 팀 목록에서는 "지난 외주"로 내려가고 팀 전환 메뉴에서는 숨겨요.
--   팀장이 "다시 꺼내기"를 누르면 archived_at 이 비워져요. 일반 팀도 팀장이 보관할 수 있어요.

alter table teams add column if not exists archived_at timestamptz;

comment on column teams.archived_at is '보관한 시각 (null = 사용 중). 외주가 끝나면 자동으로 채워져요';

-- 바로잡기: 안전결제(V55)에서 결제한 의뢰인이 외주 팀 공간의 팀장으로 들어간 경우가 있었어요.
-- 팀장은 일을 맡은 쪽(개인 프로필은 본인, 팀 프로필은 그 팀의 팀장)이고, 의뢰인은 팀 공간에 들어가지 않아요.
with ws as (
    select c.workspace_team_id as team_id, c.client_id,
           coalesce(p.user_id, (select tm.user_id from team_members tm
                                 where tm.team_id = p.team_id and tm.role = 'LEADER' order by tm.joined_at limit 1)) as worker_id
      from contracts c join market_profiles p on p.id = c.profile_id
     where c.workspace_team_id is not null
)
insert into team_members (team_id, user_id, role)
select team_id, worker_id, 'LEADER' from ws where worker_id is not null and worker_id <> client_id
on conflict (team_id, user_id) do update set role = 'LEADER';

delete from team_members m
 using contracts c
 where c.workspace_team_id = m.team_id and m.user_id = c.client_id
   and exists (select 1 from team_members l where l.team_id = m.team_id and l.user_id <> c.client_id and l.role = 'LEADER');

update teams t set created_by = l.user_id
  from contracts c, team_members l
 where c.workspace_team_id = t.id and l.team_id = t.id and l.role = 'LEADER' and t.created_by = c.client_id;
