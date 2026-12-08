-- Guest push support.
--
-- Guests have no auth.users row, so their FCM tokens cannot live under the
-- original non-null user_id. A null user_id marks a guest device token; the
-- token is still unique and is never exposed through the API. Signed-in devices
-- keep using the existing registration function.

alter table public.android_device_tokens
    alter column user_id drop not null;

-- A single guest row per physical device. Signed-in rows are still unique by
-- (user_id, device_id), which does not constrain null user_ids.
create unique index if not exists android_device_tokens_guest_device
    on public.android_device_tokens (device_id)
    where user_id is null;

alter table public.push_notifications
    add column if not exists target_device_ids text[] not null default '{}';

-- Called when the app is signed out. It may move the current device's token
-- from a previous signed-in account to the guest pool, but it will not touch a
-- token registered to a different device.
create or replace function public.register_android_guest_device_token(
    p_device_id text,
    p_token text,
    p_app_version text default '',
    p_device_name text default ''
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    v_device_id text := btrim(coalesce(p_device_id, ''));
    v_token text := btrim(coalesce(p_token, ''));
begin
    if v_device_id !~ '^[A-Za-z0-9._:-]{8,200}$' then
        raise exception 'invalid device id';
    end if;
    if v_token = '' then
        raise exception 'a device token is required';
    end if;
    if length(v_token) > 4096 then
        raise exception 'the device token is too long';
    end if;

    if exists (
        select 1 from public.android_device_tokens
        where token = v_token and device_id <> v_device_id
    ) then
        raise exception 'this device token is registered to another device'
            using errcode = '42501';
    end if;

    -- Move the same physical device out of any earlier account association.
    delete from public.android_device_tokens
    where token = v_token and device_id = v_device_id;

    -- Replace an older guest token for this install.
    delete from public.android_device_tokens
    where user_id is null and device_id = v_device_id;

    insert into public.android_device_tokens (
        user_id, device_id, token, platform, app_version, device_name, enabled, last_seen_at
    ) values (
        null,
        v_device_id,
        v_token,
        'android',
        left(coalesce(p_app_version, ''), 100),
        left(coalesce(p_device_name, ''), 120),
        true,
        now()
    );
end;
$$;

revoke all on function public.register_android_guest_device_token(text, text, text, text) from public;
grant execute on function public.register_android_guest_device_token(text, text, text, text) to anon, authenticated;

-- Selectable recipients for Admin Mode. Signed-in accounts are grouped by
-- account; guests are separate rows keyed by device_id. The client never sees
-- an FCM token, only labels and counts.
create or replace function public.admin_list_push_targets()
returns table (
    target_kind text,
    user_id uuid,
    device_id text,
    label text,
    email text,
    device_count bigint,
    app_version text,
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
    with targets as (
        select
            'account'::text as target_kind,
            t.user_id,
            null::text as device_id,
            coalesce(u.email, '')::text as label,
            coalesce(u.email, '')::text as email,
            count(*)::bigint as device_count,
            coalesce(
                array_agg(distinct nullif(t.app_version, ''))
                    filter (where nullif(t.app_version, '') is not null),
                '{}'::text[]
            ) as app_versions,
            max(t.last_seen_at) as last_seen_at
        from public.android_device_tokens t
        left join auth.users u on u.id = t.user_id
        where t.enabled = true
          and t.platform = 'android'
          and t.user_id is not null
        group by t.user_id, u.email

        union all

        select
            'guest'::text,
            null::uuid,
            t.device_id,
            coalesce(nullif(t.device_name, ''), 'Guest device')::text,
            ''::text,
            1::bigint,
            array[t.app_version]::text[],
            t.last_seen_at
        from public.android_device_tokens t
        where t.enabled = true
          and t.platform = 'android'
          and t.user_id is null
    )
    select
        targets.target_kind,
        targets.user_id,
        targets.device_id,
        targets.label,
        targets.email,
        targets.device_count,
        coalesce(array_to_string(targets.app_versions, ', '), '')::text,
        targets.last_seen_at
    from targets
    order by
        case targets.target_kind when 'account' then 0 else 1 end,
        lower(targets.label),
        targets.device_id;
end;
$$;

revoke all on function public.admin_list_push_targets() from public;
grant execute on function public.admin_list_push_targets() to authenticated;

-- Queue a notification for accounts, guest devices, or both.
drop function if exists public.admin_create_notification(text, text, text, text, uuid[]);

create function public.admin_create_notification(
    p_title text,
    p_body text,
    p_route text default null,
    p_audience text default 'all',
    p_target_user_ids uuid[] default '{}',
    p_target_device_ids text[] default '{}'
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    notification uuid;
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;
    if p_audience not in ('all', 'selected') then
        raise exception 'unsupported audience';
    end if;
    if p_audience = 'selected'
       and coalesce(array_length(p_target_user_ids, 1), 0) = 0
       and coalesce(array_length(p_target_device_ids, 1), 0) = 0 then
        raise exception 'select at least one recipient';
    end if;

    insert into public.push_notifications (
        created_by, title, body, route, audience, target_user_ids, target_device_ids, status
    ) values (
        uid,
        btrim(p_title),
        btrim(p_body),
        nullif(btrim(p_route), ''),
        p_audience,
        coalesce(p_target_user_ids, '{}'),
        coalesce(p_target_device_ids, '{}'),
        'queued'
    ) returning id into notification;

    return notification;
end;
$$;

revoke all on function public.admin_create_notification(text, text, text, text, uuid[], text[]) from public;
grant execute on function public.admin_create_notification(text, text, text, text, uuid[], text[]) to authenticated;

-- Delivery history is admin-only; push_deliveries cascades from this delete.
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

    delete from public.push_notifications;
    get diagnostics deleted = row_count;
    return deleted;
end;
$$;

revoke all on function public.admin_clear_push_history() from public;
grant execute on function public.admin_clear_push_history() to authenticated;

notify pgrst, 'reload schema';
