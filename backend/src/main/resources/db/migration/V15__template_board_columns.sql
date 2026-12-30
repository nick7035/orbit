-- 템플릿별 기본 보드 칸을 템플릿 성격에 맞게 다시 정해요.
-- (V13 은 이미 모두의 DB 에 실행돼서 고치지 않고, 여기서 template_columns 를 새로 채워요)
-- 이미 만들어진 팀의 보드 칸(task_columns)은 바뀌지 않아요. 앞으로 만드는 팀부터 적용돼요.
--
--   조별 과제     자료 조사 → 작성 중 → 팀원 검토 → 제출 완료
--   개발 프로젝트 백로그 → 할 일 → 개발 중 → 코드 리뷰 → 완료
--   공모전        아이디어 → 기획 → 제작 중 → 최종 점검 → 제출 완료
--   빈 템플릿     할 일 → 진행 중 → 완료

delete from template_columns;

insert into template_columns (template_id, name, position, is_done)
select t.id, c.name, c.position, c.is_done
  from templates t
  join (values
    ('STUDY',   '자료 조사', 1, false),
    ('STUDY',   '작성 중',   2, false),
    ('STUDY',   '팀원 검토', 3, false),
    ('STUDY',   '제출 완료', 4, true),

    ('DEV',     '백로그',    1, false),
    ('DEV',     '할 일',     2, false),
    ('DEV',     '개발 중',   3, false),
    ('DEV',     '코드 리뷰', 4, false),
    ('DEV',     '완료',      5, true),

    ('CONTEST', '아이디어',  1, false),
    ('CONTEST', '기획',      2, false),
    ('CONTEST', '제작 중',   3, false),
    ('CONTEST', '최종 점검', 4, false),
    ('CONTEST', '제출 완료', 5, true),

    ('BLANK',   '할 일',     1, false),
    ('BLANK',   '진행 중',   2, false),
    ('BLANK',   '완료',      3, true)
  ) as c (code, name, position, is_done) on c.code = t.code;

-- 템플릿 고르는 화면에 보여 줄 소개 글
update templates set description = case code
    when 'STUDY'   then '과제, 조별 발표, 캡스톤처럼 제출 마감이 정해진 프로젝트예요. 자료 조사부터 제출까지 단계별로 나눠 관리해요.'
    when 'DEV'     then '해커톤, 사이드 프로젝트처럼 코드가 중심인 프로젝트예요. 할 일을 백로그에 쌓아 두고 코드 리뷰를 거쳐 완료해요.'
    when 'CONTEST' then '아이디어·디자인·창업 공모전처럼 제출 양식과 심사 일정이 있는 프로젝트예요. 아이디어를 모아 기획하고, 최종 점검 후 제출해요.'
    when 'BLANK'   then '정해진 틀 없이 시작하는 프로젝트예요. 기본 칸 3개(할 일·진행 중·완료)로 가볍게 시작해요.'
    else description
end;
