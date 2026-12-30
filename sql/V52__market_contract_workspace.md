# V52 외주 계약 → 팀 공간

작업자가 "계약금 받았어요" 를 누르면(계약이 진행 중이 될 때) 이 외주만의 **Orbit 팀 공간**을 새로 만들어요.

| 무엇 | 어떻게 |
| --- | --- |
| 팀 이름 | `[외주] 계약 제목` (프로젝트 이름 = 계약 제목, 마감 = 마지막 단계 마감일) |
| 템플릿 | 개발(앱·웹) 분야면 `DEV`, 나머지는 `BLANK` |
| 팀원 | 계약금을 확인한 사람이 팀장. 팀 프로필로 계약했으면 그 팀의 팀원도 모두 팀원으로 |
| 할 일 | 계약 단계(마일스톤)마다 할 일 카드 하나 (마감일 그대로) |
| 의뢰인 | 넣지 않아요. 외주 진행 화면(클라이언트 보기)으로만 봐요 |

이미 진행 중인 예전 계약은 외주 진행 화면의 "팀 공간 만들기" 버튼(작업자만)으로 만들 수 있어요 (`POST /api/market/contracts/{id}/workspace`).

## SQL

```sql
-- 외주 계약 → 팀 공간: 작업자가 계약금을 받았다고 확인하면 이 외주만의 Orbit 팀 공간을 새로 만들어요.
--   작업자(개인이면 본인, 팀이면 팀원 전원)가 들어가고, 계약 단계가 할 일 카드로 들어가요. 의뢰인은 넣지 않아요 (클라이언트 보기로만).
alter table contracts add column workspace_team_id bigint references teams (id) on delete set null;
create unique index uq_contracts_workspace_team on contracts (workspace_team_id) where workspace_team_id is not null;

comment on column contracts.workspace_team_id is '이 외주를 진행하는 팀 공간 (계약금 확인 때 만들어요)';
```

- 번호: develop 에 V44(대시보드)·V45(회의록)·V47(클라우드 즐겨찾기)가 먼저 들어가서 V48~V50 으로 옮겼다가, 다시 V52~V57 로 옮겼어요 (원래 V44).
