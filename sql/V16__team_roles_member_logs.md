# V16 ① 회원·팀: 팀장 / 관리자 / 팀원 역할, 팀원 변동 기록

원본: `backend/src/main/resources/db/migration/V16__team_roles_member_logs.sql`

바뀐 테이블: `team_members`(role 에 MANAGER 추가, can_manage_invites 삭제 → 관리자 역할로 옮김)

새 테이블 1개: `team_member_logs`

```sql
-- ① 회원·팀: 팀장 / 관리자 / 팀원 역할, 팀원 변동 기록
-- 관리자(MANAGER): 가입 신청 수락·거절, 초대 링크 관리, 일반 팀원 내보내기
-- V14 의 can_manage_invites(권한 켜고 끄기)를 관리자 역할로 바꿔요

alter table team_members drop constraint team_members_role_check;
update team_members set role = 'MANAGER' where role = 'MEMBER' and can_manage_invites;
alter table team_members
    add constraint team_members_role_check check (role in ('LEADER', 'MANAGER', 'MEMBER'));
alter table team_members drop column can_manage_invites;

-- 팀원 변동 기록: 누가(actor) 언제 누구를(target) 어떻게 했는지
create table team_member_logs (
    id         bigint generated always as identity primary key,
    team_id    bigint      not null references teams (id) on delete cascade,
    action     varchar(20) not null check (action in ('JOINED', 'KICKED', 'LEFT', 'ROLE_CHANGED', 'LEADER_TRANSFERRED')),
    target_id  bigint      references users (id) on delete set null,  -- 대상 팀원
    actor_id   bigint      references users (id) on delete set null,  -- 한 사람 (스스로 나가면 target 과 같음)
    from_role  varchar(10),                                           -- 역할이 바뀐 경우 이전 역할
    to_role    varchar(10),                                           -- 역할이 바뀐 경우 새 역할
    created_at timestamptz not null default now()
);
create index idx_team_member_logs_team on team_member_logs (team_id, created_at desc);

-- 주석 (설명 원본: docs/erd/comments.txt)
comment on column team_members.role is '역할: LEADER(팀장), MANAGER(관리자), MEMBER(팀원)';
comment on table team_member_logs is '팀원 변동 기록 (가입·내보내기·나가기·역할 변경·팀장 넘기기)';
comment on column team_member_logs.id is '기본 키 (자동 증가)';
comment on column team_member_logs.team_id is '팀 (teams.id)';
comment on column team_member_logs.action is '종류: JOINED(가입), KICKED(내보냄), LEFT(스스로 나감), ROLE_CHANGED(역할 변경), LEADER_TRANSFERRED(팀장 넘김)';
comment on column team_member_logs.target_id is '대상 팀원 (users.id)';
comment on column team_member_logs.actor_id is '한 사람 (users.id, 스스로 나가면 대상과 같음)';
comment on column team_member_logs.from_role is '이전 역할 (역할이 바뀐 경우)';
comment on column team_member_logs.to_role is '새 역할 (역할이 바뀐 경우)';
comment on column team_member_logs.created_at is '기록한 시각';
```
