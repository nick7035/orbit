-- "이 설계도로 만들었어요" 결과물에 사용한 도구 · 사용 모델 · 생각 깊이
-- 새로 올리거나 고칠 때는 셋 다 필수예요 (서버가 확인). 이 칸이 생기기 전에 올린 결과물은 비어 있어서 DB 에서는 막지 않아요
alter table community.recipe_results
    add column tools  text[] not null default '{}',
    add column models text[] not null default '{}',
    add column effort varchar(10),
    add constraint recipe_results_tools_check check (cardinality(tools) <= 10),
    add constraint recipe_results_models_check check (cardinality(models) <= 10),
    add constraint recipe_results_effort_check check (effort in ('LOW', 'MEDIUM', 'HIGH', 'MAX'));

comment on column community.recipe_results.tools is '사용한 도구 (10개까지. 예전에 올린 것은 빈 배열)';
comment on column community.recipe_results.models is '사용 모델 (10개까지. 예전에 올린 것은 빈 배열)';
comment on column community.recipe_results.effort is '생각 깊이: LOW | MEDIUM | HIGH | MAX. 예전에 올린 것은 null';
