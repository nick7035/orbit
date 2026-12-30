# V24 팀 사이드바 메뉴 커스텀

원본: `backend/src/main/resources/db/migration/V24__team_menus.sql`

바뀐 테이블: `templates` (`default_menus` 칸 추가). 팀별 순서·켜기는 `teams.features` 의 `menus` (없으면 전부 켜짐), 나에게만 숨기기는 `team_members.hidden_menus`

```sql
-- 팀 사이드바 메뉴 커스텀: 템플릿별 기본 메뉴
-- 팀의 메뉴 순서·켜기/끄기는 teams.features 의 "menus" 에 [{"key":"board","on":true}, ...] 로 저장해요.
--   (없으면 전부 켜진 기본 순서예요. 그래서 기존 팀 데이터는 옮기지 않아요)
-- 나에게만 숨긴 메뉴는 team_members.hidden_menus (V2 에 이미 있는 칸) 에 키 배열로 저장해요.

alter table templates
    add column default_menus jsonb not null
        default '["board","chat","cloud","calendar","code","meeting","reports","contribution"]';

update templates
   set default_menus = case code
       when 'STUDY'   then '["board","chat","cloud","calendar","meeting","reports","contribution"]'::jsonb
       when 'DEV'     then '["board","chat","cloud","calendar","code","meeting","reports","contribution"]'::jsonb
       when 'CONTEST' then '["board","chat","cloud","calendar","meeting","contribution"]'::jsonb
       when 'BLANK'   then '["board","chat"]'::jsonb
       else default_menus
   end;

comment on column templates.default_menus is '이 템플릿으로 팀을 만들 때 켜지는 사이드바 메뉴 키 (JSON 배열, 순서대로)';
comment on column team_members.hidden_menus is '나에게만 숨긴 사이드바 메뉴 키 (JSON 배열)';
comment on column teams.features is '팀 기능 설정 (JSON). menus: 사이드바 메뉴 순서와 켜기·끄기 [{key,on}], aiFileSummary: 자료 자동 요약';
```
