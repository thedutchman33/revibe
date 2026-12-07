-- Revibe security fix: restore the profile role guard and restrict client
-- writes on public.profiles to the columns the app actually owns.
--
-- Production drift: 20261204000100_admin_developer_choice_push.sql added
-- public.profiles.role and its check constraint, but the deployed database has
-- neither public.guard_profile_role() nor the guard_profile_role trigger.
-- Combined with the table-wide UPDATE grant to `authenticated` and the
-- "profiles are self-updatable" policy (auth.uid() = id), any signed-in user
-- could PATCH their own row to role = 'admin', after which public.is_admin()
-- returns true and every admin-only policy and RPC accepts them.
-- See docs/SECURITY_SQL_INJECTION_AUDIT.md, findings C-01 and L-03.
--
-- This migration only changes one function, one trigger and column privileges.
-- It does not read or modify rows, so existing administrators are preserved.
-- Apply it once through the SQL editor or `supabase db query` (the project has
-- no supabase_migrations.schema_migrations ledger yet), then run the
-- verification queries at the bottom of this file.

-- --------------------------------------------------------------- role guard
-- Security definer so RLS on profiles cannot hide the caller's own role, and so
-- the guard behaves identically for every caller. Trigger-only: the execute
-- grant is revoked below, and PostgreSQL refuses direct calls to trigger
-- functions outside a trigger context.
create or replace function public.guard_profile_role()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    if tg_op = 'INSERT' then
        if new.role is distinct from 'user'
            and coalesce(current_setting('request.jwt.claim.role', true), '') <> 'service_role'
            and auth.uid() is not null then
            raise exception 'Administrator role can only be assigned by the backend.'
                using errcode = '42501';
        end if;
        return new;
    end if;

    if new.role is distinct from old.role
        and coalesce(current_setting('request.jwt.claim.role', true), '') <> 'service_role'
        and auth.uid() is not null then
        raise exception 'Administrator role can only be assigned by the backend.'
            using errcode = '42501';
    end if;
    return new;
end;
$$;

revoke all on function public.guard_profile_role() from public;

drop trigger if exists guard_profile_role on public.profiles;
create trigger guard_profile_role
    before insert or update on public.profiles
    for each row execute function public.guard_profile_role();

-- --------------------------------------------- column-level profile writes
-- The table-wide UPDATE grant is what let clients write role, email and id.
-- App clients only save display_name and avatar_url (AuthApi.updateProfile),
-- and set_updated_at() still needs to stamp updated_at. Role assignment stays
-- available to postgres/service_role (scripts/grant_admin.sql, SQL editor and
-- backend jobs), which bypass these authenticated-role column grants.
revoke update on table public.profiles from anon, authenticated;
grant update (display_name, avatar_url, updated_at)
    on table public.profiles to authenticated;

-- Verification queries (run after applying; intentionally commented out):
--
-- select tgname
-- from pg_trigger
-- where tgrelid = 'public.profiles'::regclass
--   and not tgisinternal;
--   -- must include guard_profile_role and set_updated_at
--
-- select has_column_privilege('authenticated', 'public.profiles', 'role', 'UPDATE');
--   -- must be false
-- select has_column_privilege('authenticated', 'public.profiles', 'email', 'UPDATE');
--   -- must be false
-- select has_column_privilege('authenticated', 'public.profiles', 'id', 'UPDATE');
--   -- must be false
-- select has_column_privilege('authenticated', 'public.profiles', 'display_name', 'UPDATE');
--   -- must be true
-- select has_function_privilege('authenticated', 'public.guard_profile_role()', 'EXECUTE');
--   -- must be false
