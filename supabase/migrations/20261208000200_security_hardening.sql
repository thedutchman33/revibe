-- Revibe security hardening: closes the remaining findings from
-- docs/SECURITY_SQL_INJECTION_AUDIT.md section 11.
--
-- C-01 and L-03 were fixed in 20261208000100_restore_profile_role_guard.sql.
-- This migration is idempotent, changes no rows, and only replaces policies,
-- function bodies and grants. It must run after every earlier migration.

-- ------------------------------------------------------- L-02: is_admin scope
-- Only self-inspection is allowed from a signed-in app session. An anonymous
-- request can no longer confirm whether an arbitrary UUID is an administrator,
-- and PUBLIC/anon lose execute entirely; the public Developer's Choice policies
-- do not call this function and the admin policies are scoped below.
create or replace function public.is_admin(p_user uuid default auth.uid())
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select case
        when coalesce(current_setting('request.jwt.claim.role', true), '')
                 in ('anon', 'authenticated')
             and p_user is distinct from auth.uid()
            then false
        else exists (
            select 1 from public.profiles
            where id = p_user and role = 'admin'
        )
    end;
$$;

revoke all on function public.is_admin(uuid) from public, anon;
grant execute on function public.is_admin(uuid) to authenticated;

-- Admin policies only apply to signed-in roles, so an anonymous read of the
-- public shelf never evaluates is_admin().
drop policy if exists "admins manage publications" on public.dev_choice_playlists;
create policy "admins manage publications" on public.dev_choice_playlists
    for all to authenticated
    using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins manage published tracks" on public.dev_choice_tracks;
create policy "admins manage published tracks" on public.dev_choice_tracks
    for all to authenticated
    using (public.is_admin()) with check (public.is_admin());

drop policy if exists "owner select device token" on public.android_device_tokens;
create policy "owner select device token" on public.android_device_tokens
    for select to authenticated
    using ((select auth.uid()) = user_id or public.is_admin());

drop policy if exists "owner insert device token" on public.android_device_tokens;
create policy "owner insert device token" on public.android_device_tokens
    for insert to authenticated
    with check ((select auth.uid()) = user_id);

drop policy if exists "owner update device token" on public.android_device_tokens;
create policy "owner update device token" on public.android_device_tokens
    for update to authenticated
    using ((select auth.uid()) = user_id or public.is_admin())
    with check ((select auth.uid()) = user_id or public.is_admin());

drop policy if exists "owner delete device token" on public.android_device_tokens;
create policy "owner delete device token" on public.android_device_tokens
    for delete to authenticated
    using ((select auth.uid()) = user_id or public.is_admin());

drop policy if exists "admins manage notifications" on public.push_notifications;
create policy "admins manage notifications" on public.push_notifications
    for all to authenticated
    using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins read deliveries" on public.push_deliveries;
create policy "admins read deliveries" on public.push_deliveries
    for select to authenticated
    using (public.is_admin());

-- L-02: guests may read only the public shelf columns. published_by (the
-- administrator's account UUID) is no longer exposed. playlist_id stays
-- readable for clients released before this change, which selected it in the
-- public shelf query; it only identifies a private playlist already protected
-- by RLS. Remove it once those builds are no longer in use.
revoke select on public.dev_choice_playlists, public.dev_choice_tracks from anon;
grant select (
    id, playlist_id, title, description, artwork_url, sort_order,
    published, published_at, created_at, deleted_at
) on public.dev_choice_playlists to anon;
grant select (
    publication_id, entry_id, track_id, position, track
) on public.dev_choice_tracks to anon;

-- ------------------------------------- L-01: playlist track ownership check
-- A playlist_tracks row may only be written when the parent playlist belongs
-- to the caller. Direct writes are no longer a path into another user's
-- playlist; the sync RPC already enforced this in its function body.
drop policy if exists "owner insert" on public.playlist_tracks;
create policy "owner insert" on public.playlist_tracks
    for insert with check (
        (select auth.uid()) = user_id
        and exists (
            select 1 from public.playlists p
            where p.id = playlist_id
              and p.user_id = (select auth.uid())
              and p.deleted_at is null
        )
    );

drop policy if exists "owner update" on public.playlist_tracks;
create policy "owner update" on public.playlist_tracks
    for update using (
        (select auth.uid()) = user_id
        and exists (
            select 1 from public.playlists p
            where p.id = playlist_id
              and p.user_id = (select auth.uid())
              and p.deleted_at is null
        )
    ) with check (
        (select auth.uid()) = user_id
        and exists (
            select 1 from public.playlists p
            where p.id = playlist_id
              and p.user_id = (select auth.uid())
              and p.deleted_at is null
        )
    );

drop policy if exists "owner delete" on public.playlist_tracks;
create policy "owner delete" on public.playlist_tracks
    for delete using (
        (select auth.uid()) = user_id
        and exists (
            select 1 from public.playlists p
            where p.id = playlist_id
              and p.user_id = (select auth.uid())
        )
    );

-- ------------------------------------ L-05: safe device-token reassignment
-- Only the caller's own rows (or a row for the same physical device during an
-- account switch) may be removed before the token is re-registered.
create or replace function public.register_android_device_token(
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
    v_device_id text := coalesce(nullif(btrim(p_device_id), ''), 'android');
    v_token text := btrim(coalesce(p_token, ''));
begin
    if uid is null then
        raise exception 'not authenticated' using errcode = '42501';
    end if;
    if v_token = '' then
        raise exception 'a device token is required';
    end if;
    if length(v_token) > 4096 then
        raise exception 'the device token is too long';
    end if;

    if exists (
        select 1 from public.android_device_tokens
        where token = v_token
          and user_id <> uid
          and device_id <> v_device_id
    ) then
        raise exception 'this device token is registered to another device'
            using errcode = '42501';
    end if;

    delete from public.android_device_tokens
    where token = v_token
      and (user_id = uid or device_id = v_device_id);

    insert into public.android_device_tokens (
        user_id, device_id, token, platform, app_version, device_name, enabled, last_seen_at
    ) values (
        uid,
        v_device_id,
        v_token,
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

-- ------------------------------------- L-07: guest install inventory is safe
-- Anonymous callers can create a guest row and may update details only while
-- the row is still a guest, or clear a signed-in row on sign-out. They can no
-- longer rename or overwrite a signed-in installation. Signed-in callers may
-- update guest rows and their own rows, never another account's row.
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
    v_device_id text := btrim(coalesce(p_device_id, ''));
begin
    if v_device_id !~ '^[A-Za-z0-9._:-]{8,200}$' then
        return;
    end if;

    if uid is null then
        insert into public.android_app_installs (
            device_id, device_name, app_version, platform, signed_in, user_id, last_seen_at
        ) values (
            v_device_id,
            left(coalesce(p_device_name, ''), 120),
            left(coalesce(p_app_version, ''), 100),
            'android',
            false,
            null,
            now()
        )
        on conflict (device_id) do update
        set device_name = excluded.device_name,
            app_version = excluded.app_version,
            signed_in = false,
            user_id = null,
            last_seen_at = now()
        where public.android_app_installs.user_id is null
           or public.android_app_installs.signed_in = true;
        return;
    end if;

    insert into public.android_app_installs (
        device_id, device_name, app_version, platform, signed_in, user_id, last_seen_at
    ) values (
        v_device_id,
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
        last_seen_at = now()
    where public.android_app_installs.user_id is null
       or public.android_app_installs.user_id = uid;
end;
$$;

revoke all on function public.register_android_app_install(text, text, text, boolean) from public;
grant execute on function public.register_android_app_install(text, text, text, boolean) to anon, authenticated;

-- ------------------------------- profile INSERT/DELETE is backend-only
-- Profiles are created by handle_new_user() and are never inserted or deleted
-- by a client. Removing the policy and the grants closes the last self-service
-- write path beyond the display_name/avatar_url/updated_at columns.
drop policy if exists "profiles are self-insertable" on public.profiles;
revoke insert, delete on table public.profiles from anon, authenticated;

-- -------------------------------------- I-01: trigger-only function ACLs
-- PostgreSQL runs triggers without checking EXECUTE on the function, so these
-- grants are pure surface area. Trigger creation by the owner still works.
revoke all on function public.handle_new_user() from public;
revoke all on function public.touch_updated_at() from public;

-- ------------------------------------------- I-03: least-privilege grants
-- All administrative writes go through SECURITY DEFINER RPCs (or the service
-- role used by send-push). Authenticated clients only need SELECT here.
revoke insert, update, delete on public.dev_choice_playlists, public.dev_choice_tracks
    from authenticated;
revoke insert, update, delete on public.push_notifications, public.push_deliveries
    from authenticated;
revoke insert, update, delete on public.android_device_tokens
    from authenticated;

notify pgrst, 'reload schema';

-- Verification (run after applying):
-- select has_function_privilege('anon', 'public.is_admin(uuid)', 'EXECUTE');       -- false
-- select has_function_privilege('authenticated', 'public.is_admin(uuid)', 'EXECUTE'); -- true
-- select has_column_privilege('anon', 'public.dev_choice_playlists', 'published_by', 'SELECT'); -- false
-- select has_column_privilege('anon', 'public.dev_choice_playlists', 'published_by', 'SELECT'); -- false
-- select has_column_privilege('authenticated', 'public.push_notifications', 'title', 'INSERT'); -- false
-- select has_function_privilege('authenticated', 'public.handle_new_user()', 'EXECUTE');         -- false
