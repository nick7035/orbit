# V63 팀 보관

외주가 끝난 팀 공간이 팀 목록에 계속 쌓이지 않게 **보관**해요. 지우지 않아서 할 일·회의록·자료는 그대로 남아요.

- 외주가 **완료**되거나 **결제 뒤 취소**되면 그 외주의 팀 공간(`contracts.workspace_team_id`)이 자동으로 보관돼요
- 보관된 팀: 팀 목록 아래 "지난 외주·보관한 팀"으로 내려가고, 팀 전환 메뉴에서는 숨겨요. 열어 보기·고치기는 그대로 돼요
- 팀장은 "다시 꺼내기"(재의뢰·유지보수 때)와 "보관"(일반 팀도)을 할 수 있어요
- API: `POST /api/teams/{id}/archive`, `POST /api/teams/{id}/unarchive` (팀장만), `GET /api/teams` 의 `archivedAt`·`contractId`

- **바로잡기:** 안전결제로 결제한 의뢰인이 외주 팀 공간의 팀장으로 들어간 경우가 있었어요. 일을 맡은 쪽(개인은 본인, 팀은 그 팀의 팀장)을 팀장으로 넣고, 의뢰인은 팀 공간에서 빼요

## SQL

```sql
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
```
