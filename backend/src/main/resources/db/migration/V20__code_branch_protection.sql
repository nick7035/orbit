-- ⑥-2 실시간 코딩: 보호 브랜치 (main·develop 처럼 Orbit 에서 바로 커밋하지 못하게 하고 PR 로만 합쳐요)
-- 쉼표로 구분한 브랜치 이름. null 이면 기본값(저장소 기본 브랜치 + develop)
alter table github_repos add column protected_branches varchar(500);
