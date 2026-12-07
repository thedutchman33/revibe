-- The recipients RPC declared text for email but selected auth.users.email,
-- which is character varying; PostgreSQL rejects the returned row type, so the
-- Admin screen always saw an empty device list. Cast the column explicitly.
create or replace function public.admin_list_push_recipients()
returns table (user_id uuid, email text, device_count bigint)
language plpgsql
stable
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    return query
    select t.user_id, coalesce(u.email, '')::text, count(*)::bigint
    from public.android_device_tokens t
    left join auth.users u on u.id = t.user_id
    where t.enabled = true and t.platform = 'android'
    group by t.user_id, u.email
    order by lower(coalesce(u.email, '')::text);
end;
$$;

revoke all on function public.admin_list_push_recipients() from public;
grant execute on function public.admin_list_push_recipients() to authenticated;
