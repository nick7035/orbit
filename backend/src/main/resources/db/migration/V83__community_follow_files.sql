-- 발사할 때 설계도 자료를 팀 클라우드 폴더로도 넣어요. 설계: docs/커뮤니티-발사-클라우드-설계.md
alter table community.recipe_follows add column folder_id bigint;   -- orbit.folders.id (외래 키 없음)
alter table community.recipe_follows add column file_count int not null default 0
    check (file_count between 0 and 32);                            -- 시작하기 + 프롬프트 + 설정 30
alter table community.recipe_follows alter column milestone_id drop not null; -- 파일만 넣은 발사는 마일스톤이 없어요
alter table community.recipe_follows
    add constraint recipe_follows_something_check check (milestone_id is not null or folder_id is not null),
    add constraint recipe_follows_cards_check check (milestone_id is not null or task_count = 0),
    add constraint recipe_follows_files_check check ((folder_id is null) = (file_count = 0));
