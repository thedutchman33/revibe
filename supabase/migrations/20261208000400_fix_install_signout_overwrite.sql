-- L-07 follow-up found by the disposable-project test: the anonymous branch
-- cleared signed_in/user_id but also rewrote device_name and app_version in the
-- same ON CONFLICT update. A guest sign-out must only clear the account link.
--
-- Anonymous callers can now:
--   * clear a signed-in install (preserving its name and version), or
--   * create/update a row that is already a guest.
-- They still cannot rename or overwrite a signed-in installation.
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
    was_signed_in boolean := false;
begin
    if v_device_id !~ '^[A-Za-z0-9._:-]{8,200}$' then
        return;
    end if;

    if uid is null then
        select (i.user_id is not null or i.signed_in)
          into was_signed_in
          from public.android_app_installs i
         where i.device_id = v_device_id
           for update;

        if coalesce(was_signed_in, false) then
            update public.android_app_installs
            set signed_in = false,
                user_id = null,
                last_seen_at = now()
            where device_id = v_device_id;
            return;
        end if;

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
            last_seen_at = now()
        where public.android_app_installs.user_id is null;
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

notify pgrst, 'reload schema';
