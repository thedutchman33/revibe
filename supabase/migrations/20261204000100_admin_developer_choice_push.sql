-- Revibe 1.1: role-based administration, the public Developer's Choice shelf,
-- Android device registrations and Android push notification records.
--
-- Safe to apply after 20261130000100_pinned_playlists.sql. Existing playlists,
-- imports, likes and listening history are untouched. Administrator permission
-- is always checked in the database; the clients never decide what is allowed.

-- ------------------------------------------------------------------ admin role
alter table public.profiles add column if not exists role text not null default 'user';

do $$
begin
    alter table public.profiles
        add constraint profiles_role_check check (role in ('user', 'admin'));
exception
    when duplicate_object then null;
end;
$$;

-- Security definer so RLS on profiles cannot hide the caller's own role, and so
-- policies on other tables can call this without recursive policy evaluation.
create or replace function public.is_admin(p_user uuid default auth.uid())
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1 from public.profiles
        where id = p_user and role = 'admin'
    );
$$;

revoke all on function public.is_admin(uuid) from public;
grant execute on function public.is_admin(uuid) to anon, authenticated;

-- profiles has an existing "self-updatable" policy, so without this guard any
-- signed-in user could PATCH their own row to role = 'admin'. Role changes are
-- allowed only from a trusted server-side context (SQL editor, migration or
-- service role); ordinary app sessions keep updating display name and avatar.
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

-- ------------------------------------------------------ developer's choice
create table if not exists public.dev_choice_playlists (
    id uuid primary key default gen_random_uuid(),
    -- The original library playlist stays owned by the administrator. Removing
    -- it from the library only clears this reference, never the publication.
    playlist_id uuid references public.playlists (id) on delete set null,
    published_by uuid not null default auth.uid() references auth.users (id) on delete cascade,
    title text not null check (char_length(title) between 1 and 200),
    description text not null default '' check (char_length(description) <= 2000),
    artwork_url text,
    sort_order integer not null default 0,
    published boolean not null default true,
    published_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz
);

-- One live publication per library playlist: publishing twice edits the same row.
create unique index if not exists dev_choice_playlist_unique
    on public.dev_choice_playlists (playlist_id)
    where deleted_at is null and playlist_id is not null;
create index if not exists dev_choice_published_order
    on public.dev_choice_playlists (published, sort_order, created_at);

create table if not exists public.dev_choice_tracks (
    publication_id uuid not null references public.dev_choice_playlists (id) on delete cascade,
    entry_id text not null,
    track_id text not null,
    position integer not null check (position > 0),
    track jsonb not null default '{}'::jsonb,
    primary key (publication_id, entry_id)
);

create index if not exists dev_choice_tracks_order
    on public.dev_choice_tracks (publication_id, position);

-- --------------------------------------------------------- android devices
create table if not exists public.android_device_tokens (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
    device_id text not null,
    token text not null unique,
    platform text not null default 'android',
    app_version text not null default '',
    enabled boolean not null default true,
    last_seen_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (user_id, device_id)
);

create index if not exists android_device_tokens_user on public.android_device_tokens (user_id);
create index if not exists android_device_tokens_enabled on public.android_device_tokens (enabled);

-- ---------------------------------------------------- notifications + delivery
create table if not exists public.push_notifications (
    id uuid primary key default gen_random_uuid(),
    created_by uuid not null default auth.uid() references auth.users (id) on delete cascade,
    title text not null check (char_length(title) between 1 and 120),
    body text not null check (char_length(body) between 1 and 1000),
    route text,
    audience text not null default 'all' check (audience in ('all', 'selected')),
    target_user_ids uuid[] not null default '{}',
    status text not null default 'queued'
        check (status in ('queued', 'sending', 'sent', 'partial', 'failed')),
    recipient_count integer not null default 0,
    success_count integer not null default 0,
    failure_count integer not null default 0,
    created_at timestamptz not null default now(),
    sent_at timestamptz
);

create index if not exists push_notifications_created on public.push_notifications (created_at desc);

create table if not exists public.push_deliveries (
    id uuid primary key default gen_random_uuid(),
    notification_id uuid not null references public.push_notifications (id) on delete cascade,
    user_id uuid references auth.users (id) on delete set null,
    device_token_id uuid references public.android_device_tokens (id) on delete set null,
    status text not null default 'pending'
        check (status in ('pending', 'sent', 'failed', 'unregistered')),
    error text,
    created_at timestamptz not null default now(),
    delivered_at timestamptz
);

create index if not exists push_deliveries_notification on public.push_deliveries (notification_id);

-- --------------------------------------------------------------- updated_at
drop trigger if exists set_updated_at on public.dev_choice_playlists;
create trigger set_updated_at before insert or update on public.dev_choice_playlists
for each row execute function public.touch_updated_at();

drop trigger if exists set_updated_at on public.android_device_tokens;
create trigger set_updated_at before insert or update on public.android_device_tokens
for each row execute function public.touch_updated_at();

-- ---------------------------------------------------------------------- RLS
alter table public.dev_choice_playlists enable row level security;
alter table public.dev_choice_tracks enable row level security;
alter table public.android_device_tokens enable row level security;
alter table public.push_notifications enable row level security;
alter table public.push_deliveries enable row level security;

-- Anyone, including guests, may read published Developer's Choice content.
drop policy if exists "published playlists are public" on public.dev_choice_playlists;
create policy "published playlists are public" on public.dev_choice_playlists
    for select using (published = true and deleted_at is null);

drop policy if exists "published tracks are public" on public.dev_choice_tracks;
create policy "published tracks are public" on public.dev_choice_tracks
    for select using (
        exists (
            select 1 from public.dev_choice_playlists p
            where p.id = publication_id
              and p.published = true
              and p.deleted_at is null
        )
    );

-- Administrators manage every row regardless of publication state.
drop policy if exists "admins manage publications" on public.dev_choice_playlists;
create policy "admins manage publications" on public.dev_choice_playlists
    for all using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins manage published tracks" on public.dev_choice_tracks;
create policy "admins manage published tracks" on public.dev_choice_tracks
    for all using (public.is_admin()) with check (public.is_admin());

-- A device token belongs to the signed-in account that registered it.
drop policy if exists "owner select device token" on public.android_device_tokens;
create policy "owner select device token" on public.android_device_tokens
    for select using ((select auth.uid()) = user_id or public.is_admin());
drop policy if exists "owner insert device token" on public.android_device_tokens;
create policy "owner insert device token" on public.android_device_tokens
    for insert with check ((select auth.uid()) = user_id);
drop policy if exists "owner update device token" on public.android_device_tokens;
create policy "owner update device token" on public.android_device_tokens
    for update using ((select auth.uid()) = user_id or public.is_admin())
    with check ((select auth.uid()) = user_id or public.is_admin());
drop policy if exists "owner delete device token" on public.android_device_tokens;
create policy "owner delete device token" on public.android_device_tokens
    for delete using ((select auth.uid()) = user_id or public.is_admin());

drop policy if exists "admins manage notifications" on public.push_notifications;
create policy "admins manage notifications" on public.push_notifications
    for all using (public.is_admin()) with check (public.is_admin());

drop policy if exists "admins read deliveries" on public.push_deliveries;
create policy "admins read deliveries" on public.push_deliveries
    for select using (public.is_admin());

-- ------------------------------------------------------------------- grants
revoke all on public.dev_choice_playlists, public.dev_choice_tracks from anon;
grant select on public.dev_choice_playlists, public.dev_choice_tracks to anon;
grant select, insert, update, delete on public.dev_choice_playlists, public.dev_choice_tracks
    to authenticated;

revoke all on public.android_device_tokens from anon;
grant select, insert, update, delete on public.android_device_tokens to authenticated;

revoke all on public.push_notifications, public.push_deliveries from anon;
grant select, insert, update, delete on public.push_notifications, public.push_deliveries
    to authenticated;

-- --------------------------------------------------------- publish a playlist
-- Copies a snapshot of the administrator's playlist so guests can read it without
-- access to the private playlist tables. Only online YouTube Music rows are
-- eligible; local files and archived rows are never published. Stream URLs and
-- local paths are stripped even if a client sent them.
create or replace function public.admin_publish_playlist(
    p_playlist_id uuid,
    p_title text default null,
    p_description text default null,
    p_artwork_url text default null
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    publication uuid;
    next_order integer;
    source_name text;
    source_description text;
    first_track_cover text;
    track_count integer;
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    -- The cloud playlist row does not carry a cover; the first playable track's
    -- artwork is the fallback when the administrator does not set one.
    select name, coalesce(description, '')
    into source_name, source_description
    from public.playlists
    where id = p_playlist_id and user_id = uid and deleted_at is null;

    if source_name is null then
        raise exception 'playlist not found';
    end if;

    select track->>'artworkUrl'
    into first_track_cover
    from public.playlist_tracks
    where playlist_id = p_playlist_id
      and user_id = uid
      and deleted_at is null
      and coalesce(track->>'source', 'YOUTUBE_MUSIC') = 'YOUTUBE_MUSIC'
    order by position, added_at
    limit 1;

    select id into publication
    from public.dev_choice_playlists
    where playlist_id = p_playlist_id and deleted_at is null
    limit 1;

    if publication is null then
        select coalesce(max(sort_order), 0) + 1 into next_order
        from public.dev_choice_playlists where deleted_at is null;

        insert into public.dev_choice_playlists (
            playlist_id, published_by, title, description, artwork_url,
            sort_order, published, published_at
        ) values (
            p_playlist_id,
            uid,
            coalesce(nullif(btrim(p_title), ''), source_name),
            coalesce(p_description, source_description),
            coalesce(nullif(btrim(p_artwork_url), ''), first_track_cover),
            next_order,
            true,
            now()
        ) returning id into publication;
    else
        update public.dev_choice_playlists
        set title = coalesce(nullif(btrim(p_title), ''), title),
            description = coalesce(p_description, description),
            artwork_url = coalesce(nullif(btrim(p_artwork_url), ''), artwork_url, first_track_cover),
            published = true,
            published_at = now(),
            updated_at = now()
        where id = publication;
    end if;

    delete from public.dev_choice_tracks where publication_id = publication;

    -- Rebuild only the public fields so a legacy or crafted row can never leak a
    -- stream URL, local path or other device-specific value to guests.
    insert into public.dev_choice_tracks (publication_id, entry_id, track_id, position, track)
    select publication,
           pt.entry_id::text,
           pt.track_id,
           row_number() over (order by pt.position, pt.added_at),
           jsonb_build_object(
               'id', pt.track->>'id',
               'title', coalesce(pt.track->>'title', ''),
               'artist', coalesce(pt.track->>'artist', ''),
               'album', coalesce(pt.track->>'album', ''),
               'durationMs', coalesce(nullif(pt.track->>'durationMs', '')::bigint, 0),
               'artworkUrl', pt.track->>'artworkUrl',
               'source', 'YOUTUBE_MUSIC',
               'artistId', pt.track->>'artistId',
               'albumId', pt.track->>'albumId',
               'year', nullif(pt.track->>'year', '')::integer,
               'trackNumber', nullif(pt.track->>'trackNumber', '')::integer,
               'genre', pt.track->>'genre',
               'explicit', coalesce((pt.track->>'explicit')::boolean, false)
           )
    from public.playlist_tracks pt
    where pt.playlist_id = p_playlist_id
      and pt.user_id = uid
      and pt.deleted_at is null
      and coalesce(pt.track->>'source', 'YOUTUBE_MUSIC') = 'YOUTUBE_MUSIC'
      and coalesce(pt.track->>'localPath', '') = ''
      and coalesce(pt.track->>'trackId', pt.track->>'id', '') <> ''
    order by pt.position, pt.added_at;

    get diagnostics track_count = row_count;
    if track_count = 0 then
        raise exception 'this playlist has no playable online tracks to publish';
    end if;

    return publication;
end;
$$;

create or replace function public.admin_update_publication(
    p_id uuid,
    p_title text,
    p_description text,
    p_artwork_url text,
    p_sort_order integer default null
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    update public.dev_choice_playlists
    set title = coalesce(nullif(btrim(p_title), ''), title),
        description = coalesce(p_description, description),
        artwork_url = nullif(btrim(p_artwork_url), ''),
        sort_order = coalesce(p_sort_order, sort_order),
        updated_at = now()
    where id = p_id and deleted_at is null;
end;
$$;

create or replace function public.admin_set_publication_published(
    p_id uuid,
    p_published boolean
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    update public.dev_choice_playlists
    set published = p_published,
        published_at = case when p_published then now() else published_at end,
        updated_at = now()
    where id = p_id and deleted_at is null;
end;
$$;

create or replace function public.admin_delete_publication(p_id uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    update public.dev_choice_playlists
    set published = false, deleted_at = now(), updated_at = now()
    where id = p_id and deleted_at is null;
end;
$$;

create or replace function public.admin_reorder_publications(p_ids uuid[])
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    item uuid;
    index integer := 0;
begin
    if uid is null or not public.is_admin(uid) then
        raise exception 'administrator permission required' using errcode = '42501';
    end if;

    foreach item in array coalesce(p_ids, '{}'::uuid[]) loop
        index := index + 1;
        update public.dev_choice_playlists
        set sort_order = index, updated_at = now()
        where id = item and deleted_at is null;
    end loop;
end;
$$;

-- ------------------------------------------------------- queue a notification
-- The client may create the record, but only the Edge Function holds the FCM
-- service account and can actually deliver it. Secrets never enter the app.
create or replace function public.admin_create_notification(
    p_title text,
    p_body text,
    p_route text default null,
    p_audience text default 'all',
    p_target_user_ids uuid[] default '{}'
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
    if p_audience = 'selected' and coalesce(array_length(p_target_user_ids, 1), 0) = 0 then
        raise exception 'select at least one recipient';
    end if;

    insert into public.push_notifications (
        created_by, title, body, route, audience, target_user_ids, status
    ) values (
        uid, btrim(p_title), btrim(p_body), nullif(btrim(p_route), ''),
        p_audience, coalesce(p_target_user_ids, '{}'), 'queued'
    ) returning id into notification;

    return notification;
end;
$$;

-- Associates this device's current FCM token with the signed-in account. A
-- token is unique per app install, so switching accounts on one phone moves the
-- token safely; the old association is removed first.
create or replace function public.register_android_device_token(
    p_device_id text,
    p_token text,
    p_app_version text default ''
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
        user_id, device_id, token, platform, app_version, enabled, last_seen_at
    ) values (
        uid, coalesce(nullif(btrim(p_device_id), ''), 'android'), btrim(p_token),
        'android', coalesce(p_app_version, ''), true, now()
    )
    on conflict (user_id, device_id) do update
    set token = excluded.token,
        platform = 'android',
        app_version = excluded.app_version,
        enabled = true,
        last_seen_at = now(),
        updated_at = now();
end;
$$;

revoke all on function public.register_android_device_token(text, text, text) from public;
grant execute on function public.register_android_device_token(text, text, text) to authenticated;

-- Eligible Android recipients for the "selected accounts" audience. Only the
-- email and a device count are exposed; no token ever reaches the client.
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
    select t.user_id, coalesce(u.email, ''), count(*)::bigint
    from public.android_device_tokens t
    left join auth.users u on u.id = t.user_id
    where t.enabled = true and t.platform = 'android'
    group by t.user_id, u.email
    order by lower(coalesce(u.email, ''));
end;
$$;

revoke all on function public.admin_publish_playlist(uuid, text, text, text) from public;
revoke all on function public.admin_list_push_recipients() from public;
grant execute on function public.admin_list_push_recipients() to authenticated;
revoke all on function public.admin_update_publication(uuid, text, text, text, integer) from public;
revoke all on function public.admin_set_publication_published(uuid, boolean) from public;
revoke all on function public.admin_delete_publication(uuid) from public;
revoke all on function public.admin_reorder_publications(uuid[]) from public;
revoke all on function public.admin_create_notification(text, text, text, text, uuid[]) from public;

grant execute on function public.admin_publish_playlist(uuid, text, text, text) to authenticated;
grant execute on function public.admin_update_publication(uuid, text, text, text, integer) to authenticated;
grant execute on function public.admin_set_publication_published(uuid, boolean) to authenticated;
grant execute on function public.admin_delete_publication(uuid) to authenticated;
grant execute on function public.admin_reorder_publications(uuid[]) to authenticated;
grant execute on function public.admin_create_notification(text, text, text, text, uuid[]) to authenticated;

comment on table public.dev_choice_playlists is
    'Backend-managed Developer''s Choice shelf. Public read when published; every write is administrator-only.';
comment on table public.dev_choice_tracks is
    'Sanitized track snapshot for a published playlist. Never contains stream URLs or local file paths.';
comment on table public.android_device_tokens is
    'FCM registration tokens associated with the signed-in account that registered them.';
