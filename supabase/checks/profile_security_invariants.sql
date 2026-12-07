-- Read-only security invariants for the deployed schema.
--
-- Run with:
--   supabase db query --remote=<project-ref> --read-only \
--     --file supabase/checks/profile_security_invariants.sql
--
-- Any drift raises an exception, so the command and the CI job fail. This file
-- performs no writes and is safe to run against production at any time.
do $$
begin
    if not exists (
        select 1
        from pg_proc p
        join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname = 'guard_profile_role'
    ) then
        raise exception 'DRIFT: public.guard_profile_role() is missing';
    end if;

    if not exists (
        select 1
        from pg_trigger
        where tgrelid = 'public.profiles'::regclass
          and tgname = 'guard_profile_role'
          and not tgisinternal
          and tgfoid = 'public.guard_profile_role()'::regprocedure
    ) then
        raise exception 'DRIFT: guard_profile_role trigger is missing on public.profiles';
    end if;

    if has_column_privilege('authenticated', 'public.profiles', 'role', 'UPDATE') then
        raise exception 'DRIFT: authenticated can UPDATE public.profiles.role';
    end if;
    if has_column_privilege('authenticated', 'public.profiles', 'email', 'UPDATE') then
        raise exception 'DRIFT: authenticated can UPDATE public.profiles.email';
    end if;
    if has_column_privilege('authenticated', 'public.profiles', 'id', 'UPDATE') then
        raise exception 'DRIFT: authenticated can UPDATE public.profiles.id';
    end if;
    if not has_column_privilege('authenticated', 'public.profiles', 'display_name', 'UPDATE') then
        raise exception 'DRIFT: authenticated lost UPDATE on public.profiles.display_name';
    end if;
    if not has_column_privilege('authenticated', 'public.profiles', 'avatar_url', 'UPDATE') then
        raise exception 'DRIFT: authenticated lost UPDATE on public.profiles.avatar_url';
    end if;
    if not has_column_privilege('authenticated', 'public.profiles', 'updated_at', 'UPDATE') then
        raise exception 'DRIFT: authenticated lost UPDATE on public.profiles.updated_at';
    end if;

    if has_table_privilege('authenticated', 'public.profiles', 'INSERT') then
        raise exception 'DRIFT: authenticated can INSERT into public.profiles';
    end if;
    if has_table_privilege('authenticated', 'public.profiles', 'DELETE') then
        raise exception 'DRIFT: authenticated can DELETE from public.profiles';
    end if;

    if has_function_privilege('anon', 'public.guard_profile_role()', 'EXECUTE') then
        raise exception 'DRIFT: anon can EXECUTE public.guard_profile_role()';
    end if;
    if has_function_privilege('authenticated', 'public.guard_profile_role()', 'EXECUTE') then
        raise exception 'DRIFT: authenticated can EXECUTE public.guard_profile_role()';
    end if;

    if has_function_privilege('anon', 'public.is_admin(uuid)', 'EXECUTE') then
        raise exception 'DRIFT: anon can EXECUTE public.is_admin(uuid)';
    end if;

    if has_column_privilege('anon', 'public.dev_choice_playlists', 'playlist_id', 'SELECT') then
        raise exception 'DRIFT: anon can SELECT public.dev_choice_playlists.playlist_id';
    end if;
    if has_column_privilege('anon', 'public.dev_choice_playlists', 'published_by', 'SELECT') then
        raise exception 'DRIFT: anon can SELECT public.dev_choice_playlists.published_by';
    end if;
end;
$$;

select 'profile security invariants: OK' as result;
