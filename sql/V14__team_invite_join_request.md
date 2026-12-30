# V14 ① 회원·팀: 초대 링크 옵션 + 가입 신청

원본: `backend/src/main/resources/db/migration/V14__team_invite_join_request.sql`

바뀐 테이블: `users`(nickname), `teams`(image_url), `team_members`(can_manage_invites), `team_invites`(max_uses, use_count, expires_at null 허용)

새 테이블 1개: `team_join_requests`

테스트 데이터: [seed/invite_test_data.sql](seed/invite_test_data.sql) (자기 PC Docker DB 에서만 실행)

```sql
-- ① 회원·팀: 초대 링크 옵션 + 가입 신청
-- 흐름: 팀원 누구나 초대 링크 생성 → 받은 사람이 링크로 가입 신청
--       → 팀 리더 또는 리더가 권한을 준 팀원이 수락하면 팀원이 돼요

-- 화면에 보여 줄 별명 (없으면 name 을 보여 줘요)
alter table users add column nickname varchar(50);

-- 팀 이미지 (없으면 화면에서 팀 이름 첫 글자로 기본 이미지를 그려요)
alter table teams add column image_url varchar(500);

-- 리더가 준 권한: 가입 신청 수락·거절, 초대 링크 목록 보기·삭제 (리더는 항상 가능)
alter table team_members add column can_manage_invites boolean not null default false;

-- 초대 링크: 만료 없음(null) / 사용 횟수 제한 추가
alter table team_invites alter column expires_at drop not null;  -- null = 무제한
alter table team_invites
    add column max_uses  int check (max_uses is null or max_uses > 0), -- null = 무제한
    add column use_count int not null default 0 check (use_count >= 0);
-- 관리자가 링크를 삭제하면 행을 지워요. 그 링크로 온 가입 신청은 남아요 (invite_id 만 null)

create table team_join_requests (
    id          bigint generated always as identity primary key,
    team_id     bigint      not null references teams (id) on delete cascade,
    user_id     bigint      not null references users (id) on delete cascade,  -- 신청한 사람
    invite_id   bigint      references team_invites (id) on delete set null,   -- 사용한 초대 링크
    inviter_id  bigint      references users (id) on delete set null,          -- 초대한 사람 (링크가 지워져도 남김)
    status      varchar(10) not null default 'PENDING' check (status in ('PENDING', 'APPROVED', 'REJECTED')),
    reviewed_by bigint      references users (id) on delete set null,          -- 수락·거절한 사람
    reviewed_at timestamptz,
    created_at  timestamptz not null default now()
);
create index idx_team_join_requests_team on team_join_requests (team_id, status);
-- 같은 팀에 대기 중인 신청은 한 사람당 하나만
create unique index uq_team_join_requests_pending on team_join_requests (team_id, user_id) where status = 'PENDING';

-- 주석 (설명 원본: docs/erd/comments.txt)
comment on column users.nickname is '닉네임 (화면에 보여 줄 별명, 없으면 name 을 보여 줌)';
comment on column teams.image_url is '팀 이미지 주소 (없으면 팀 이름 첫 글자로 기본 이미지)';
comment on column team_members.can_manage_invites is '초대 관리 권한: 가입 신청 수락·거절, 초대 링크 보기·삭제 (리더가 부여, 리더는 항상 가능)';
comment on column team_invites.expires_at is '만료 시각 (null 이면 무제한)';
comment on column team_invites.max_uses is '최대 사용 횟수 (null 이면 무제한)';
comment on column team_invites.use_count is '이 링크로 가입 신청한 횟수';

comment on table team_join_requests is '초대 링크로 들어온 가입 신청';
comment on column team_join_requests.id is '기본 키 (자동 증가)';
comment on column team_join_requests.team_id is '팀 (teams.id)';
comment on column team_join_requests.user_id is '신청한 회원 (users.id)';
comment on column team_join_requests.invite_id is '사용한 초대 링크 (team_invites.id, 링크가 삭제되면 null)';
comment on column team_join_requests.inviter_id is '초대한 사람 (users.id, 링크가 삭제돼도 남김)';
comment on column team_join_requests.status is '상태: PENDING(대기), APPROVED(수락), REJECTED(거절)';
comment on column team_join_requests.reviewed_by is '수락·거절한 사람 (users.id)';
comment on column team_join_requests.reviewed_at is '수락·거절한 시각';
comment on column team_join_requests.created_at is '만든 시각';
```
