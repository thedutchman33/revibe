-- L-01 follow-up found by the disposable-project test: the tightened
-- playlist_tracks UPDATE policy requires the parent playlist to be live, but
-- sync_soft_delete deleted the playlist first and then its tracks. The second
-- UPDATE matched no rows, leaving live tracks behind a deleted playlist.
--
-- Soft-delete the tracks first, while the parent is still live, then the
-- playlist. Ownership checks are unchanged.
create or replace function public.sync_soft_delete(p_table text, p_id text)
returns void
language plpgsql
security invoker
set search_path = public
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'not authenticated';
    end if;

    case p_table
        when 'playlists' then
            update public.playlist_tracks set deleted_at = now()
            where playlist_id = p_id::uuid and user_id = uid and deleted_at is null;
            update public.playlists set deleted_at = now()
            where id = p_id::uuid and user_id = uid and deleted_at is null;
        when 'liked_songs' then
            update public.liked_songs set deleted_at = now()
            where track_id = p_id and user_id = uid and deleted_at is null;
        when 'saved_albums' then
            update public.saved_albums set deleted_at = now()
            where album_id = p_id and user_id = uid and deleted_at is null;
        when 'followed_artists' then
            update public.followed_artists set deleted_at = now()
            where artist_id = p_id and user_id = uid and deleted_at is null;
        when 'import_batches' then
            update public.import_batches set deleted_at = now()
            where id = p_id and user_id = uid and deleted_at is null;
        when 'listening_history' then
            update public.listening_history set deleted_at = now()
            where id = p_id::uuid and user_id = uid and deleted_at is null;
        when 'search_history' then
            update public.search_history set deleted_at = now()
            where id = p_id::uuid and user_id = uid and deleted_at is null;
        else
            raise exception 'unsupported table: %', p_table;
    end case;
end;
$$;

revoke all on function public.sync_soft_delete(text, text) from public;
grant execute on function public.sync_soft_delete(text, text) to authenticated;

notify pgrst, 'reload schema';
