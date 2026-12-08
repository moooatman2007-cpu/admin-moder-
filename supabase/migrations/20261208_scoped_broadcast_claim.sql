-- Broadcast-specific claim routine avoids workers locking unrelated broadcasts.
create or replace function public.claim_admin_broadcast_notifications(
  p_broadcast_id uuid,
  p_claim_token uuid,
  p_limit integer default 100
)
returns setof public.push_notifications
language sql
security invoker
set search_path = ''
as $$
  with candidates as (
    select p.id
      from public.push_notifications p
     where p.event_type = 'admin_teacher_broadcast'
       and p.broadcast_id = p_broadcast_id
       and p.attempt_count < 5
       and (
         (p.status in ('pending','failed') and p.next_attempt_at <= now())
         or (p.status = 'sending' and p.lease_expires_at < now())
       )
     order by p.created_at, p.id
     limit greatest(1, least(coalesce(p_limit,100),500))
     for update skip locked
  )
  update public.push_notifications p
     set status = 'sending',
         attempt_count = p.attempt_count + 1,
         last_attempt_at = now(),
         lease_token = p_claim_token,
         lease_expires_at = now() + interval '4 minutes',
         last_error = null
    from candidates c
   where p.id = c.id
  returning p.*;
$$;

revoke all on function public.claim_admin_broadcast_notifications(uuid,uuid,integer) from public,anon,authenticated;
grant execute on function public.claim_admin_broadcast_notifications(uuid,uuid,integer) to service_role;
