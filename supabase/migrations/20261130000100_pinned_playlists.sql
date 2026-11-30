-- Revibe 0.9.x: keep pinned library playlists in the synced preference row so
-- every signed-in device shows the same pin set. Existing accounts start with
-- no pins; their local pins upload on the next preference push.
--
-- Safe to apply after 20261127000100_import_integrity.sql.

alter table public.user_preferences
    add column if not exists pinned_playlist_ids text[] not null default '{}';
