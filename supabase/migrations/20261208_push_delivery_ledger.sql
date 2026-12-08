-- Per-device FCM delivery ledger for admin broadcasts.
-- Access is restricted to service_role; authenticated clients cannot read device hashes.

begin;

create table if not exists public.push_notification_deliveries (
  id uuid primary key default gen_random_uuid(),
  push_notification_id uuid not null references public.push_notifications(id) on delete cascade,
  recipient_user_id uuid not null references auth.users(id) on delete cascade,
  device_token_hash text not null,
  status text not null default 'pending',
  attempt_count integer not null default 0,
  provider_message_id text,
  error_code text,
  error_message text,
  attempted_at timestamptz,
  accepted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint push_notification_deliveries_status_check
    check (status in ('pending','sending','accepted','failed','invalid_token')),
  constraint push_notification_deliveries_unique_device
    unique (push_notification_id, device_token_hash)
);

create index if not exists idx_push_notification_deliveries_by_notification
  on public.push_notification_deliveries(push_notification_id,status);

create index if not exists idx_push_notification_deliveries_by_recipient
  on public.push_notification_deliveries(recipient_user_id,created_at desc);

alter table public.push_notification_deliveries enable row level security;
revoke all on public.push_notification_deliveries from public, anon, authenticated;
grant all on public.push_notification_deliveries to service_role;

commit;
