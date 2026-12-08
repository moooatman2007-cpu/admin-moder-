-- Authenticate the dedicated pg_cron broadcaster without exposing the Vault secret.
-- The Edge Function calls this RPC only through a service-role Supabase client.
begin;

create or replace function public.verify_admin_broadcast_worker_secret(p_secret text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce(length(p_secret),0) > 0
     and exists (
       select 1
         from vault.decrypted_secrets s
        where s.name = 'worker_secret'
          and s.decrypted_secret = p_secret
     );
$$;

revoke all on function public.verify_admin_broadcast_worker_secret(text) from public,anon,authenticated;
grant execute on function public.verify_admin_broadcast_worker_secret(text) to service_role;

do $$
declare
  v_job_id bigint;
begin
  for v_job_id in
    select jobid from cron.job
     where jobname = 'admin-broadcast-delivery-worker-every-minute'
  loop
    perform cron.unschedule(v_job_id);
  end loop;

  perform cron.schedule(
    'admin-broadcast-delivery-worker-every-minute',
    '* * * * *',
    $job$
      select net.http_post(
        url := 'https://oknpfsvmopdsgsfbbdcs.supabase.co/functions/v1/send-teacher-broadcast',
        headers := jsonb_build_object(
          'Content-Type','application/json',
          'x-worker-secret',
          (select decrypted_secret from vault.decrypted_secrets where name='worker_secret')
        ),
        body := '{"mode":"drain"}'::jsonb
      );
    $job$
  );
end $$;

commit;
