-- "Delete history" failed in Admin Mode with:
--   DELETE requires a WHERE clause
--
-- PostgREST connects as the `authenticator` role, whose role settings preload
-- the safeupdate library (session_prevent_update_delete = on). safeupdate
-- inspects every DELETE in the session, including statements inside
-- SECURITY DEFINER functions, so `delete from public.push_notifications;`
-- raised SQLSTATE 21000 even though the function caller is an administrator.
--
-- Clearing history still means "every row". The explicit predicate keeps the
-- intent readable and satisfies the guard.
create or replace function public.admin_clear_push_history()
returns integer
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    deleted integer;
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    delete from public.push_notifications where id is not null;
    get diagnostics deleted = row_count;
    return deleted;
end;
$$;

revoke all on function public.admin_clear_push_history() from public;
grant execute on function public.admin_clear_push_history() to authenticated;
