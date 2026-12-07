-- Per-device Android presence for Admin Mode.
--
-- Guests never obtain an FCM token, so android_device_tokens alone cannot show
-- which app versions are installed. android_app_installs records one row per
-- install (keyed by the app's stable local device id), with the current account
-- when the device is signed in. Rows contain no token and no personal data
-- beyond the account already associated with the device.

create table if not exists public.android_app_installs (
    device_id text primary key,
    device_name text not null default '',
    app_version text not null default '',
    platform text not null default 'android',
    signed_in boolean not null default false,
    user_id uuid references auth.users (id) on delete set null,
    first_seen_at timestamptz not null default now(),
    last_seen_at timestamptz not null default now()
);

create index if not exists android_app_installs_last_seen
    on public.android_app_installs (last_seen_at desc);
create index if not exists android_app_installs_user
    on public.android_app_installs (user_id);

alter table public.android_app_installs enable row level security;
revoke all on public.android_app_installs from anon, authenticated;

-- Device names travel with the push token registration too, so the recipient
-- view and the device list describe the same install.
alter table public.android_device_tokens
    add column if not exists device_name text not null default '';

drop function if exists public.register_android_device_token(text, text, text);

create function public.register_android_device_token(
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
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'not authenticated' using errcode = '42501';
    end if;
    if coalesce(btrim(p_token), '') = '' then
        raise exception 'a device token is required';
    end if;

    delete from public.android_device_tokens where token = btrim(p_token);

    insert into public.android_device_tokens (
        user_id, device_id, token, platform, app_version, device_name, enabled, last_seen_at
    ) values (
        uid,
        coalesce(nullif(btrim(p_device_id), ''), 'android'),
        btrim(p_token),
        'android',
        left(coalesce(p_app_version, ''), 100),
        left(coalesce(p_device_name, ''), 120),
        true,
        now()
    )
    on conflict (user_id, device_id) do update
    set token = excluded.token,
        platform = 'android',
        app_version = excluded.app_version,
        device_name = excluded.device_name,
        enabled = true,
        last_seen_at = now(),
        updated_at = now();
end;
$$;

revoke all on function public.register_android_device_token(text, text, text, text) from public;
grant execute on function public.register_android_device_token(text, text, text, text) to authenticated;

-- Called on app start and on every sign-in/sign-out. The account is taken from
-- the caller's JWT, never trusted from the request body. Anonymous callers can
-- only create a guest row keyed by their own install id.
create or replace function public.register_android_app_install(
    p_device_id text,
    p_device_name text default '',
    p_app_version text default '',
    p_signed_in boolean default false
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    signed_in_now boolean := coalesce(p_signed_in, false) and uid is not null;
begin
    if coalesce(btrim(p_device_id), '') = '' then
        return;
    end if;

    insert into public.android_app_installs (
        device_id, device_name, app_version, platform, signed_in, user_id, last_seen_at
    ) values (
        left(btrim(p_device_id), 200),
        left(coalesce(p_device_name, ''), 120),
        left(coalesce(p_app_version, ''), 100),
        'android',
        signed_in_now,
        case when signed_in_now then uid else null end,
        now()
    )
    on conflict (device_id) do update
    set device_name = excluded.device_name,
        app_version = excluded.app_version,
        signed_in = excluded.signed_in,
        user_id = excluded.user_id,
        last_seen_at = now();
end;
$$;

revoke all on function public.register_android_app_install(text, text, text, boolean) from public;
grant execute on function public.register_android_app_install(text, text, text, boolean) to anon, authenticated;

-- One row per install, newest activity first. The account email is included
-- when the device is currently signed in; guests have no email.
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
        i.device_id,
        coalesce(nullif(i.device_name, ''), 'Android device'),
        i.app_version,
        i.last_seen_at,
        i.user_id,
        coalesce(u.email, '')::text
    from public.android_app_installs i
    left join auth.users u on u.id = i.user_id
    where i.platform = 'android'
    order by i.last_seen_at desc
    limit 200;
end;
$$;

revoke all on function public.admin_list_android_devices() from public;
grant execute on function public.admin_list_android_devices() to authenticated;

notify pgrst, 'reload schema';
