-- Server-controlled Android/Windows minimum-version policy.
--
-- The public `android-version-check` Edge Function reads this table with the
-- service role (server side only) and returns the fields a client needs to
-- decide whether it must update. Clients never read the table directly, so a
-- policy change ships without another APK release.
--
-- Only administrators may read or write the table through PostgREST. The
-- service role used by the Edge Function bypasses RLS by design; that key is
-- never returned to a client.

create table if not exists public.app_update_policy (
    platform text primary key check (platform in ('android', 'windows')),
    enabled boolean not null default false,
    minimum_supported_version_code integer not null default 0
        check (minimum_supported_version_code >= 0),
    minimum_supported_version_name text not null default '',
    latest_version_code integer
        check (latest_version_code is null or latest_version_code > 0),
    latest_version_name text,
    download_url text
        check (download_url is null or download_url ~ '^https://'),
    sha256 text
        check (sha256 is null or sha256 ~ '^[0-9a-f]{64}$'),
    release_notes text not null default '',
    updated_at timestamptz not null default now(),
    updated_by uuid references auth.users (id) on delete set null
);

drop trigger if exists set_updated_at on public.app_update_policy;
create trigger set_updated_at before insert or update on public.app_update_policy
for each row execute function public.touch_updated_at();

alter table public.app_update_policy enable row level security;

-- No anonymous access at all: version checks go through the Edge Function,
-- which needs no session, and administrators use an authenticated session.
revoke all on public.app_update_policy from anon, authenticated;
grant select, insert, update on public.app_update_policy to authenticated;

-- This project grants nothing on new tables to service_role by default (see
-- 20261204000300_grant_service_role_push.sql), and the public function reads
-- this table with the service role. Without this line every check returns 503,
-- because PostgREST answers "permission denied for table app_update_policy".
grant select on table public.app_update_policy to service_role;

drop policy if exists "admins read update policy" on public.app_update_policy;
create policy "admins read update policy" on public.app_update_policy
    for select to authenticated
    using (public.is_admin());

drop policy if exists "admins write update policy" on public.app_update_policy;
create policy "admins write update policy" on public.app_update_policy
    for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- 1.7.3 = versionCode 10703. The row starts disabled so deploying the
-- migration cannot block anyone; an administrator enables it when 1.7.3 is
-- actually downloadable. android_app_installs (admin device list) is
-- unaffected.
insert into public.app_update_policy (
    platform,
    enabled,
    minimum_supported_version_code,
    minimum_supported_version_name,
    release_notes
) values (
    'android',
    false,
    10703,
    '1.7.3',
    ''
) on conflict (platform) do nothing;
