-- 표를 서비스별 구역(스키마)으로 나눠요: orbit(협업) · market(외주마켓) · community(커뮤니티, 아직 비어 있음)
-- 표 안의 자료는 그대로이고 "어느 구역에 있는지"만 바뀌어요. 외래 키·인덱스·번호표(시퀀스)는 같이 따라가요.
-- public 에는 확장 프로그램(vector, pg_trgm)과 flyway_schema_history 만 남아요.

create schema orbit;
create schema market;
create schema community;

do $$
declare
    t text;
    market_tables constant text[] := array[
        'market_profiles', 'market_images', 'market_threads', 'market_thread_hidden', 'market_messages',
        'market_contract_hidden', 'profile_works', 'profile_work_files', 'profile_work_links', 'portfolios',
        'services', 'service_packages', 'service_options', 'service_portfolios',
        'client_requests', 'request_attachments', 'request_invites', 'request_applications', 'request_comparisons',
        'request_ai_analyses', 'studio_inbox', 'quotes',
        'contracts', 'contract_documents', 'contract_shares', 'contract_cancel_requests',
        'milestones', 'milestone_submissions', 'payments', 'settlements', 'revenue_shares',
        'withdrawal_accounts', 'withdrawals', 'disputes', 'reviews'];
begin
    foreach t in array market_tables loop
        execute format('alter table public.%I set schema market', t);
    end loop;
    -- 나머지는 모두 Orbit 표
    for t in select tablename from pg_tables where schemaname = 'public' and tablename <> 'flyway_schema_history' loop
        execute format('alter table public.%I set schema orbit', t);
    end loop;
end $$;

alter view public.market_profile_stats set schema market;
alter function public.task_columns_fill_stage() set schema orbit;

-- 이름·사진 함수: 부르는 쪽의 찾는 순서와 상관없이 되게, 안에서 읽는 표에 구역을 적어요 (내용은 V70 과 같아요)
alter function public.member_name(bigint, bigint) set schema orbit;
alter function public.member_avatar(bigint, bigint) set schema orbit;

create or replace function orbit.member_name(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select coalesce(
             nullif((select p.display_name from orbit.team_member_profiles p where p.team_id = p_team and p.user_id = p_user), ''),
             nullif(u.nickname, ''), u.name)
      from orbit.users u where u.id = p_user
$$;

create or replace function orbit.member_avatar(p_team bigint, p_user bigint) returns text
    language sql stable strict as $$
    select coalesce(nullif((select p.avatar_url from orbit.team_member_profiles p where p.team_id = p_team and p.user_id = p_user), ''),
                    u.avatar_url)
      from orbit.users u where u.id = p_user
$$;

-- 서버 말고 직접 붙는 곳(psql, DBeaver, sql/seed, 아직 pull 하지 않은 서버)도 표를 찾게 DB 의 기본 순서를 정해요.
-- DB 백업에는 이 설정이 안 들어가서, 다른 DB 로 복사하면 다시 넣어야 해요
do $$ begin
    execute format('alter database %I set search_path = orbit, market, community, public', current_database());
end $$;

-- 빠뜨린 것이 있으면 여기서 멈추고 모두 없던 일로 해요
do $$
declare
    left_over text;
begin
    select string_agg(x.name, ', ') into left_over from (
        select c.relname::text as name from pg_class c
         where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p', 'v', 'm', 'f', 'S')
           and c.relname <> 'flyway_schema_history'
           and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')
        union all
        select p.proname::text from pg_proc p
         where p.pronamespace = 'public'::regnamespace
           and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e')) x;
    if left_over is not null then
        raise exception 'public 에 남은 것이 있어요: %', left_over;
    end if;
end $$;
