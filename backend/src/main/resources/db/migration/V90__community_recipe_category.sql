-- 설계도의 카테고리 칸. 설계: docs/커뮤니티-카테고리-설계.md
-- null 허용: 배포하는 동안 예전 서버가 올린 글과, 제목이 바뀌어 못 채운 글을 위해서예요
alter table community.recipes
    add column category varchar(20) constraint recipes_category_check check (category in ('GAME', 'WEBSITE', 'APP', 'ETC'));

comment on column community.recipes.category is '카테고리: GAME | WEBSITE | APP | ETC. null 이면 이름표가 없어요';

-- 이미 올라온 글 채우기. 번호와 제목이 모두 같을 때만 채워서 다른 DB 의 엉뚱한 글을 건드리지 않아요
-- updated_at 은 바꾸지 않아요 (글쓴이가 고친 것이 아니에요)
update community.recipes r
set category = v.category
from (values
    (1::bigint, '헤드 싸커 온라인', 'GAME'),
    (2, '사기경마', 'GAME'),
    (3, '라이어스 바', 'GAME'),
    (4, '달리기 뽑기 어플', 'APP'),
    (5, '단일 HTML 파일로 동작하는 알람·타이머 웹 앱 (스누즈 간격 설정, 라이트/다크 모드)', 'APP'),
    (6, '흑과백 — Claude AI와 두는 숫자 타일 심리전 웹게임 (난이도 3단계)', 'GAME'),
    (7, '오목 게임 설계도 — 렌주룰 금수 + AI 3단계 (만들기 전 설계)', 'GAME'),
    (8, 'WASD 이동·클릭 공격·자원 수집·제작·건설로 밤마다 강해지는 좀비를 막는 탑다운 생존 게임', 'GAME'),
    (9, 'AI랑 1:1 텍사스 홀덤 — 성격 다른 AI 2명 · 프롬프트 100자 설계', 'GAME'),
    (10, '캐리비안 스터드 포커 — 브라우저에서 바로 즐기는 카지노 테이블 게임', 'GAME'),
    (11, '자이로를 활용한 레이싱 게임 Tilt Rush', 'GAME'),
    (12, '이름과 결과를 적으면 색깔 선이 사다리를 타고 내려가는 사다리타기 웹페이지', 'APP'),
    (13, '궤도 점프: 누르면 날아가 다음 행성 궤도에 올라타는 버튼 하나 게임', 'GAME')
) as v(id, title, category)
where r.id = v.id and r.title = v.title and r.category is null;
