-- Only show the device that is actually running ReVibe.
--
-- A reinstall gets a fresh local install id, so the previous row for the same
-- device name is stale. Keep the newest report per device name and ignore
-- devices that have not reported for 30 days. The account email is still the
-- one bound to the newest row (empty for guests).

create or replace function public.admin_list_android_devices()
returns table (
    device_id text,
    device_name text,
    app_version text,
    last_seen_at timestamptz,
    user_id uuid,
    email text
)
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
    select
        d.device_id,
        d.device_name,
        d.app_version,
        d.last_seen_at,
        d.user_id,
        d.email
    from (
        select distinct on (coalesce(nullif(i.device_name, ''), i.device_id))
            i.device_id,
            coalesce(nullif(i.device_name, ''), 'Android device') as device_name,
            i.app_version,
            i.last_seen_at,
            i.user_id,
            coalesce(u.email, '')::text as email
        from public.android_app_installs i
        left join auth.users u on u.id = i.user_id
        where i.platform = 'android'
          and i.last_seen_at > now() - interval '30 days'
        order by coalesce(nullif(i.device_name, ''), i.device_id), i.last_seen_at desc
    ) d
    order by d.last_seen_at desc
    limit 200;
end;
$$;

revoke all on function public.admin_list_android_devices() from public;
grant execute on function public.admin_list_android_devices() to authenticated;

notify pgrst, 'reload schema';
