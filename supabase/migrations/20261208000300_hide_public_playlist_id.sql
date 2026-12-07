-- L-02 (complete): the public Developer's Choice shelf must not expose the
-- administrator's private playlist identifier.
--
-- Clients released from this commit select only publication-facing columns
-- (see DeveloperChoiceApi.publicPublicationSelect). Older installed builds
-- included playlist_id in the public query and will receive 42501 until they
-- update; that is the cost of closing the exposure.
revoke select on public.dev_choice_playlists from anon;
grant select (
    id, title, description, artwork_url, sort_order,
    published, published_at, created_at, deleted_at
) on public.dev_choice_playlists to anon;

notify pgrst, 'reload schema';

-- Verify:
-- select has_column_privilege('anon', 'public.dev_choice_playlists', 'playlist_id', 'SELECT');  -- false
-- select has_column_privilege('anon', 'public.dev_choice_playlists', 'published_by', 'SELECT'); -- false
