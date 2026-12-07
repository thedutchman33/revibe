-- The push function runs with the service-role key, but this project's tables
-- have no grants for that role, so every admin lookup inside the Edge Function
-- failed with "permission denied for table ...". Grant only what delivery needs.
grant select on public.profiles to service_role;
grant select, update on public.push_notifications to service_role;
grant select, update on public.android_device_tokens to service_role;
grant insert on public.push_deliveries to service_role;
