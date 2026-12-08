-- Admin Mode needs the real FCM reason, not just a FAILED badge. The Edge
-- Function writes the first failed delivery here; the app still stores the
-- per-device detail in push_deliveries.
alter table public.push_notifications
    add column if not exists last_error text;

-- Backfill existing failed/partial notifications from their latest error.
update public.push_notifications n
set last_error = latest.error
from (
    select distinct on (delivery.notification_id)
        delivery.notification_id,
        left(delivery.error, 500) as error
    from public.push_deliveries delivery
    where delivery.error is not null
      and btrim(delivery.error) <> ''
    order by delivery.notification_id, delivery.created_at desc
) latest
where latest.notification_id = n.id
  and n.last_error is null
  and n.status in ('failed', 'partial');

-- The old function disabled a token on any 404, including NOT_FOUND caused by
-- a server-side Firebase project mismatch. Restore those rows; genuinely
-- unregistered tokens include UNREGISTERED and stay disabled.
update public.android_device_tokens t
set enabled = true,
    updated_at = now()
where t.enabled = false
  and exists (
    select 1
    from public.push_deliveries delivery
    where delivery.device_token_id = t.id
      and delivery.status = 'unregistered'
      and delivery.error like '%NOT_FOUND%'
      and delivery.error not like '%UNREGISTERED%'
  );

notify pgrst, 'reload schema';
