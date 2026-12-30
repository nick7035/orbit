# V25 팀 가입 주소

원본: `backend/src/main/resources/db/migration/V25__team_slug.sql`

바뀐 테이블: `teams` (`slug` 칸 추가, 중복 불가). 팀 가입 주소는 `/join/{slug}` 이고 `team_invites` 는 남겨 두지만 더 쓰지 않아요

```sql
-- 팀 가입 주소: 팀마다 고정 주소 /join/{slug} 하나를 둬요.
-- 팀원마다 만들던 랜덤 초대 링크(team_invites)는 더 이상 쓰지 않아요.
-- 테이블은 예전 가입 신청의 invite_id 기록을 남기려고 지우지 않아요.
-- 이미 있는 팀은 'team-팀번호' 로 채워요. 팀장이 팀 설정에서 바꿀 수 있어요.

alter table teams add column slug varchar(30);

update teams set slug = 'team-' || id;

-- 옛 코드 서버(slug 를 모르는 팀원 PC)가 팀을 만들어도 실패하지 않게 기본값을 둬요: 'team-' + 영어 소문자·숫자 8자
alter table teams alter column slug set default ('team-' || substr(md5(random()::text || clock_timestamp()::text), 1, 8));
alter table teams alter column slug set not null;
alter table teams add constraint uq_teams_slug unique (slug);
alter table teams add constraint ck_teams_slug check (slug ~ '^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$');

comment on column teams.slug is '팀 가입 주소 (/join/{slug}). 영어 소문자·숫자·하이픈 3~30자, 팀끼리 중복 불가';
```
