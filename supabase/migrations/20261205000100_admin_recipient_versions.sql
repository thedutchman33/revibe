-- Admin Mode now shows which app version each signed-in Android device is
-- running. The recipient RPC stays administrator-only and never returns a
-- device token; it aggregates the version values recorded at registration.

drop function if exists public.admin_list_push_recipients();

create function public.admin_list_push_recipients()
returns table (
    user_id uuid,
    email text,
    device_count bigint,
    app_versions text[],
    last_seen_at timestamptz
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
        t.user_id,
        coalesce(u.email, '')::text,
        count(*)::bigint,
        coalesce(
            array_agg(distinct nullif(t.app_version, ''))
                filter (where nullif(t.app_version, '') is not null),
            '{}'::text[]
        ) as app_versions,
        max(t.last_seen_at) as last_seen_at
    from public.android_device_tokens t
    left join auth.users u on u.id = t.user_id
    where t.enabled = true and t.platform = 'android'
    group by t.user_id, u.email
    order by lower(coalesce(u.email, '')::text);
end;
$$;

revoke all on function public.admin_list_push_recipients() from public;
grant execute on function public.admin_list_push_recipients() to authenticated;

notify pgrst, 'reload schema';
