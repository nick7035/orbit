alter table community.community_profiles
    add column avatar varchar(30) check (avatar ~ '^[a-z0-9-]{1,30}$');
create index recipe_results_author_idx on community.recipe_results (author_id, id desc)
    where hidden_at is null and deleted_at is null;
