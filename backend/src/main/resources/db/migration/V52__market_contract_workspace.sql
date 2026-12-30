-- 외주 계약 → 팀 공간: 작업자가 계약금을 받았다고 확인하면 이 외주만의 Orbit 팀 공간을 새로 만들어요.
--   작업자(개인이면 본인, 팀이면 팀원 전원)가 들어가고, 계약 단계가 할 일 카드로 들어가요. 의뢰인은 넣지 않아요 (클라이언트 보기로만).
alter table contracts add column workspace_team_id bigint references teams (id) on delete set null;
create unique index uq_contracts_workspace_team on contracts (workspace_team_id) where workspace_team_id is not null;

comment on column contracts.workspace_team_id is '이 외주를 진행하는 팀 공간 (계약금 확인 때 만들어요)';
