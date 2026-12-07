-- Grants Revibe administrator rights to an existing account.
--
-- Run this in the Supabase SQL editor (or with `psql`) as the project owner.
-- Never put this in the app: administrator permission is read from
-- public.profiles.role and enforced by RLS and SECURITY DEFINER functions.
--
-- 1. Pass the administrator address at run time; it is not stored here.
--    psql "$DATABASE_URL" -v admin_email=you@example.com -f supabase/scripts/grant_admin.sql
--    In the SQL editor, replace :'admin_email' with the address before running.
-- 2. Run the whole file once.
-- 3. Sign out and back in on each device so the profile role is refreshed.

update public.profiles p
set role = 'admin',
    updated_at = now()
from auth.users u
where u.id = p.id
  and lower(u.email) = lower(:'admin_email');

-- Verify the grant took effect (should return exactly one row).
select p.id, u.email, p.role
from public.profiles p
join auth.users u on u.id = p.id
where p.role = 'admin';

-- To remove administrator rights later:
-- update public.profiles set role = 'user', updated_at = now()
-- where id = (select id from auth.users where lower(email) = lower('you@example.com'));
