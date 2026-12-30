# V26 랜덤 팀 주소

원본: `backend/src/main/resources/db/migration/V26__random_team_slug.sql`

바뀐 테이블: `teams` (`slug` 기본값을 랜덤 10자로, V25 가 채운 `team-번호` 주소를 랜덤 주소로 바꿈)

```sql
-- 기본 팀 주소를 랜덤 문자열(영어 소문자·숫자 10자)로 바꿔요.
-- 주소를 정하지 않은 팀은 번호(team-11) 대신 짐작하기 어려운 랜덤 주소를 써요.
-- 주소를 직접 정하는 것은 나중에 유료 기능 후보예요.

-- slug 를 모르는 옛 코드 서버가 팀을 만들 때 쓰는 기본값 (md5 라 0-9a-f 지만 주소 형식에는 맞아요)
alter table teams alter column slug set default substr(md5(random()::text || clock_timestamp()::text), 1, 10);

-- V25 가 채운 번호 주소만 바꿔요. 방금 배포해서 아직 공유한 적 없는 주소예요. 직접 정한 주소는 그대로예요.
update teams
   set slug = substr(md5(random()::text || id::text || clock_timestamp()::text), 1, 10)
 where slug ~ '^team-[0-9]+$';
```
