-- MADAR Admin Control Plane hardening and completion.
-- Additive migration: preserves existing production rows and existing table identities.

begin;

-- ---------------------------------------------------------------------------
-- 1. Admin RBAC. Preserve the current active administrator as the first owner.
-- ---------------------------------------------------------------------------
alter table public.admin_users add column if not exists role text;
alter table public.admin_users add column if not exists permissions jsonb not null default '[]'::jsonb;
alter table public.admin_users add column if not exists last_login_at timestamptz;
alter table public.admin_users add column if not exists updated_at timestamptz not null default now();

update public.admin_users
   set role = case when is_active then 'super_admin' else 'viewer_auditor' end
 where role is null or btrim(role) = '';

alter table public.admin_users alter column role set default 'viewer_auditor';
alter table public.admin_users alter column role set not null;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conrelid = 'public.admin_users'::regclass
      and conname = 'admin_users_role_allowed'
  ) then
    alter table public.admin_users
      add constraint admin_users_role_allowed
      check (role in ('super_admin','operations_admin','finance_admin','support_admin','viewer_auditor'));
  end if;
  if not exists (
    select 1 from pg_constraint
    where conrelid = 'public.admin_users'::regclass
      and conname = 'admin_users_permissions_array'
  ) then
    alter table public.admin_users
      add constraint admin_users_permissions_array
      check (jsonb_typeof(permissions) = 'array');
  end if;
end $$;

create or replace function public.current_admin_role()
returns text
language sql
stable
security definer
set search_path = ''
as $$
  select case lower(btrim(coalesce(a.role, 'viewer_auditor')))
    when 'super_admin' then 'super_admin'
    when 'owner' then 'super_admin'
    when 'admin' then 'super_admin'
    when 'platform_admin' then 'super_admin'
    when 'operations_admin' then 'operations_admin'
    when 'operations' then 'operations_admin'
    when 'ops' then 'operations_admin'
    when 'finance_admin' then 'finance_admin'
    when 'finance' then 'finance_admin'
    when 'accounting' then 'finance_admin'
    when 'support_admin' then 'support_admin'
    when 'support' then 'support_admin'
    when 'viewer_auditor' then 'viewer_auditor'
    when 'viewer' then 'viewer_auditor'
    when 'auditor' then 'viewer_auditor'
    when 'readonly' then 'viewer_auditor'
    else 'viewer_auditor'
  end
  from public.admin_users a
  where a.user_id = (select auth.uid())
    and a.is_active = true
  limit 1;
$$;

create or replace function public.has_admin_permission(p_permission text)
returns boolean
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_role text;
  v_permissions jsonb;
  v_permission text := lower(btrim(coalesce(p_permission, '')));
begin
  if (select auth.uid()) is null or v_permission = '' then
    return false;
  end if;

  select public.current_admin_role(), coalesce(a.permissions, '[]'::jsonb)
    into v_role, v_permissions
    from public.admin_users a
   where a.user_id = (select auth.uid())
     and a.is_active = true
   limit 1;

  if v_role is null then
    return false;
  end if;

  if v_role = 'super_admin' then
    return true;
  end if;

  if jsonb_typeof(v_permissions) = 'array'
     and v_permissions ? v_permission then
    return true;
  end if;

  return case v_role
    when 'operations_admin' then v_permission in (
      'dashboard_view','teachers_read','teachers_write','students_read',
      'subscriptions_read','subscriptions_write','plans_read',
      'notifications_read','notifications_send','support_read','support_write',
      'reports_view','reports_export','audit_read','system_health_read'
    )
    when 'finance_admin' then v_permission in (
      'dashboard_view','revenue_read','payments_read','payments_review',
      'plans_read','plans_write','subscriptions_read','teachers_read',
      'notifications_read','reports_view','reports_export','audit_read',
      'system_health_read'
    )
    when 'support_admin' then v_permission in (
      'dashboard_view','teachers_read','students_read','subscriptions_read',
      'support_read','support_write','notifications_read','audit_read',
      'system_health_read'
    )
    when 'viewer_auditor' then v_permission in (
      'dashboard_view','revenue_read','teachers_read','students_read',
      'subscriptions_read','plans_read','payments_read','notifications_read',
      'support_read','reports_view','audit_read','system_health_read'
    )
    else false
  end;
end;
$$;

create or replace function public.guard_admin_users_mutation()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := (select auth.uid());
  v_other_active_super_admins integer := 0;
  v_target_is_super boolean := false;
  v_target_will_lose_super boolean := false;
begin
  -- Migrations and service_role maintenance have no user auth.uid().
  if v_actor is null then
    if tg_op = 'DELETE' then return old; else return new; end if;
  end if;

  if public.current_admin_role() is distinct from 'super_admin' then
    raise exception 'Forbidden: only an active super_admin may modify admin_users'
      using errcode = '42501';
  end if;

  if tg_op = 'UPDATE' or tg_op = 'DELETE' then
    v_target_is_super := old.is_active and old.role = 'super_admin';
    if tg_op = 'DELETE' then
      v_target_will_lose_super := true;
    else
      v_target_will_lose_super := (not new.is_active) or new.role <> 'super_admin';
    end if;

    if old.user_id = v_actor and (
      tg_op = 'DELETE'
      or (tg_op = 'UPDATE' and (not new.is_active or new.role <> 'super_admin'))
    ) then
      raise exception 'You cannot deactivate or demote your own active super admin account'
        using errcode = '42501';
    end if;

    if v_target_is_super and v_target_will_lose_super then
      select count(*) into v_other_active_super_admins
        from public.admin_users a
       where a.user_id <> old.user_id
         and a.is_active = true
         and a.role = 'super_admin';
      if v_other_active_super_admins = 0 then
        raise exception 'Cannot remove or demote the last active super admin'
          using errcode = '22023';
      end if;
    end if;
  end if;

  if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;

drop trigger if exists trg_admin_users_guard on public.admin_users;
create trigger trg_admin_users_guard
before insert or update or delete on public.admin_users
for each row execute function public.guard_admin_users_mutation();

create or replace function public.admin_get_users()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_rows jsonb;
begin
  if not (public.has_admin_permission('admins_manage') or public.has_admin_permission('audit_read')) then
    raise exception 'Unauthorized' using errcode = '42501';
  end if;

  select coalesce(jsonb_agg(to_jsonb(a) order by a.created_at desc), '[]'::jsonb)
    into v_rows
    from (
      select id,user_id,email,full_name,is_active,role,permissions,last_login_at,created_at,updated_at
        from public.admin_users
    ) a;
  return v_rows;
end;
$$;

create or replace function public.admin_upsert_user(
  p_user_id uuid,
  p_email text,
  p_full_name text,
  p_role text,
  p_permissions jsonb default '[]'::jsonb,
  p_is_active boolean default true,
  p_reason text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := (select auth.uid());
  v_role text := lower(btrim(coalesce(p_role, 'viewer_auditor')));
  v_permissions jsonb := coalesce(p_permissions, '[]'::jsonb);
  v_old jsonb;
  v_new jsonb;
  v_allowed text[] := array[
    'dashboard_view','teachers_read','teachers_write','teachers_delete',
    'students_read','students_pii_read','subscriptions_read','subscriptions_write',
    'plans_read','plans_write','payments_read','payments_review','revenue_read',
    'notifications_read','notifications_send','support_read','support_write',
    'reports_view','reports_export','audit_read','admins_manage','settings_manage',
    'system_health_read'
  ];
begin
  if public.current_admin_role() is distinct from 'super_admin' then
    raise exception 'Forbidden: only super_admin can manage admins' using errcode = '42501';
  end if;
  if p_user_id is null or nullif(btrim(coalesce(p_email,'')), '') is null then
    raise exception 'User ID and email are required' using errcode = '22023';
  end if;
  if v_role not in ('super_admin','operations_admin','finance_admin','support_admin','viewer_auditor') then
    raise exception 'Invalid admin role' using errcode = '22023';
  end if;
  if jsonb_typeof(v_permissions) <> 'array' then
    raise exception 'Permissions must be a JSON array' using errcode = '22023';
  end if;
  if exists (
    select 1 from jsonb_array_elements_text(v_permissions) p(value)
    where not (p.value = any(v_allowed))
  ) then
    raise exception 'Unknown or unsupported permission key' using errcode = '22023';
  end if;

  select to_jsonb(a) into v_old
    from public.admin_users a
   where a.user_id = p_user_id
   limit 1;

  if v_old is null then
    insert into public.admin_users
      (user_id,email,full_name,role,permissions,is_active,updated_at)
    values
      (p_user_id,btrim(p_email),coalesce(nullif(btrim(coalesce(p_full_name,'')),''),btrim(p_email)),v_role,v_permissions,p_is_active,now())
    returning to_jsonb(admin_users) into v_new;
  else
    update public.admin_users
       set email = btrim(p_email),
           full_name = coalesce(nullif(btrim(coalesce(p_full_name,'')),''),btrim(p_email)),
           role = v_role,
           permissions = v_permissions,
           is_active = p_is_active,
           updated_at = now()
     where user_id = p_user_id
    returning to_jsonb(admin_users) into v_new;
  end if;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_actor,
    case when v_old is null then 'CREATE_ADMIN_USER' else 'UPDATE_ADMIN_USER' end,
    null,
    jsonb_build_object(
      'entity_type','admin_user',
      'entity_id',p_user_id::text,
      'previous_value',coalesce(v_old,'{}'::jsonb),
      'new_value',coalesce(v_new,'{}'::jsonb),
      'reason',coalesce(nullif(btrim(coalesce(p_reason,'')),''),'تحديث صلاحيات المشرف'),
      'result_status','SUCCESS'
    )
  );

  return jsonb_build_object('success',true,'admin',v_new);
end;
$$;

create or replace function public.admin_record_login()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if v_uid is null or public.current_admin_role() is null then
    return;
  end if;

  update public.admin_users
     set last_login_at = now(), updated_at = now()
   where user_id = v_uid;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,'ADMIN_LOGIN',null,
    jsonb_build_object('entity_type','admin_session','entity_id',v_uid::text,'result_status','SUCCESS')
  );
end;
$$;

-- ---------------------------------------------------------------------------
-- 2. Admin notifications. Read receipts are per administrator, not global.
-- ---------------------------------------------------------------------------
create table if not exists public.admin_notifications (
  id uuid primary key default gen_random_uuid(),
  event_type text not null,
  title text not null,
  body text not null,
  source text not null default 'system',
  target_route text not null default 'dashboard',
  entity_id text,
  dedupe_key text unique,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create table if not exists public.admin_notification_reads (
  notification_id uuid not null references public.admin_notifications(id) on delete cascade,
  admin_id uuid not null references auth.users(id) on delete cascade,
  read_at timestamptz not null default now(),
  primary key (notification_id,admin_id)
);

alter table public.admin_notifications enable row level security;
alter table public.admin_notification_reads enable row level security;

drop policy if exists admin_notifications_read_authorized on public.admin_notifications;
create policy admin_notifications_read_authorized
  on public.admin_notifications for select to authenticated
  using (public.has_admin_permission('notifications_read'));

drop policy if exists admin_notification_reads_select_own on public.admin_notification_reads;
create policy admin_notification_reads_select_own
  on public.admin_notification_reads for select to authenticated
  using (admin_id = (select auth.uid()));

drop policy if exists admin_notification_reads_insert_own on public.admin_notification_reads;
create policy admin_notification_reads_insert_own
  on public.admin_notification_reads for insert to authenticated
  with check (
    admin_id = (select auth.uid())
    and public.has_admin_permission('notifications_read')
  );

create or replace function public.get_admin_notifications(p_limit integer default 100)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_rows jsonb;
begin
  if not public.has_admin_permission('notifications_read') then
    raise exception 'Unauthorized' using errcode = '42501';
  end if;

  select coalesce(jsonb_agg(x.item order by x.created_at desc),'[]'::jsonb)
    into v_rows
    from (
      select
        n.created_at,
        jsonb_build_object(
          'id',n.id,
          'event_type',n.event_type,
          'title',n.title,
          'body',n.body,
          'source',n.source,
          'target_route',n.target_route,
          'entity_id',n.entity_id,
          'dedupe_key',n.dedupe_key,
          'metadata',n.metadata,
          'created_at',n.created_at,
          'is_read',(r.notification_id is not null),
          'read_at',r.read_at
        ) as item
      from public.admin_notifications n
      left join public.admin_notification_reads r
        on r.notification_id = n.id and r.admin_id = v_uid
      order by n.created_at desc
      limit greatest(1,least(coalesce(p_limit,100),250))
    ) x;
  return v_rows;
end;
$$;

create or replace function public.mark_admin_notification_read(
  p_notification_id uuid default null,
  p_mark_all boolean default false
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if not public.has_admin_permission('notifications_read') then
    raise exception 'Unauthorized' using errcode = '42501';
  end if;

  if coalesce(p_mark_all,false) then
    insert into public.admin_notification_reads(notification_id,admin_id)
    select n.id,v_uid
      from public.admin_notifications n
      left join public.admin_notification_reads r
        on r.notification_id=n.id and r.admin_id=v_uid
     where r.notification_id is null
    on conflict do nothing;
  elsif p_notification_id is not null then
    insert into public.admin_notification_reads(notification_id,admin_id)
    select n.id,v_uid from public.admin_notifications n where n.id=p_notification_id
    on conflict (notification_id,admin_id) do update set read_at=now();
  end if;
  return jsonb_build_object('success',true);
end;
$$;

-- ---------------------------------------------------------------------------
-- 3. Broadcast queue and delivery state.
-- ---------------------------------------------------------------------------
create table if not exists public.teacher_broadcast_notifications (
  id uuid primary key default gen_random_uuid(),
  sender_admin_id uuid not null references auth.users(id),
  target_scope text not null,
  target_filter jsonb not null default '{}'::jsonb,
  title text not null,
  body text not null,
  expected_recipients integer not null default 0,
  sent_count integer not null default 0,
  failed_count integer not null default 0,
  no_token_count integer not null default 0,
  queued_count integer not null default 0,
  status text not null default 'queued',
  error_message text,
  request_key text unique,
  created_at timestamptz not null default now(),
  finished_at timestamptz
);

alter table public.push_notifications add column if not exists broadcast_id uuid;
alter table public.push_notifications add column if not exists attempt_count integer not null default 0;
alter table public.push_notifications add column if not exists next_attempt_at timestamptz not null default now();
alter table public.push_notifications add column if not exists last_attempt_at timestamptz;
alter table public.push_notifications add column if not exists last_error text;
alter table public.push_notifications add column if not exists lease_token uuid;
alter table public.push_notifications add column if not exists lease_expires_at timestamptz;
alter table public.push_notifications add column if not exists delivered_at timestamptz;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conrelid='public.push_notifications'::regclass
      and conname='push_notifications_broadcast_id_fkey'
  ) then
    alter table public.push_notifications
      add constraint push_notifications_broadcast_id_fkey
      foreign key (broadcast_id) references public.teacher_broadcast_notifications(id) on delete set null;
  end if;
end $$;

create index if not exists idx_push_notifications_due
  on public.push_notifications(status,next_attempt_at,created_at)
  where event_type='admin_teacher_broadcast';

create index if not exists idx_push_notifications_broadcast
  on public.push_notifications(broadcast_id,status);

alter table public.teacher_broadcast_notifications enable row level security;

drop policy if exists teacher_broadcast_read_authorized on public.teacher_broadcast_notifications;
create policy teacher_broadcast_read_authorized
  on public.teacher_broadcast_notifications for select to authenticated
  using (
    public.has_admin_permission('notifications_read')
    or public.has_admin_permission('notifications_send')
  );

create or replace function public.send_teacher_broadcast_notification(
  p_target_scope text,
  p_target_filter jsonb default '{}'::jsonb,
  p_title text default '',
  p_body text default '',
  p_request_key text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_scope text := lower(btrim(coalesce(p_target_scope,'all')));
  v_title text := btrim(coalesce(p_title,''));
  v_body text := btrim(coalesce(p_body,''));
  v_filter jsonb := coalesce(p_target_filter,'{}'::jsonb);
  v_ids uuid[];
  v_expected integer := 0;
  v_queued integer := 0;
  v_broadcast_id uuid;
  v_existing public.teacher_broadcast_notifications%rowtype;
begin
  if not public.has_admin_permission('notifications_send') then
    raise exception 'Unauthorized: notifications_send permission required' using errcode='42501';
  end if;
  if v_title='' or v_body='' then
    raise exception 'Title and body are required' using errcode='22023';
  end if;
  if jsonb_typeof(v_filter) <> 'object' then
    raise exception 'Target filter must be a JSON object' using errcode='22023';
  end if;
  if v_scope not in ('all','teacher','plan','status') then
    raise exception 'Unsupported target scope' using errcode='22023';
  end if;

  if p_request_key is not null then
    select * into v_existing
      from public.teacher_broadcast_notifications
     where request_key = btrim(p_request_key)
     limit 1;
    if found then
      return jsonb_build_object(
        'success',true,
        'broadcast_id',v_existing.id,
        'expected_recipients',v_existing.expected_recipients,
        'sent_count',v_existing.sent_count,
        'failed_count',v_existing.failed_count,
        'no_token_count',v_existing.no_token_count,
        'queued_count',v_existing.queued_count,
        'status',v_existing.status,
        'deduplicated',true
      );
    end if;
  end if;

  if v_scope='teacher' then
    if nullif(btrim(coalesce(v_filter->>'teacher_id','')),'') is null then
      raise exception 'teacher_id is required for teacher scope' using errcode='22023';
    end if;
    select coalesce(array_agg(t.id),array[]::uuid[])
      into v_ids from public.teachers t
     where t.id::text = v_filter->>'teacher_id';
  elsif v_scope='plan' then
    if nullif(btrim(coalesce(v_filter->>'plan_id','')),'') is null then
      raise exception 'plan_id is required for plan scope' using errcode='22023';
    end if;
    select coalesce(array_agg(t.id),array[]::uuid[])
      into v_ids from public.teachers t
     where t.plan_id::text = v_filter->>'plan_id';
  elsif v_scope='status' then
    if nullif(btrim(coalesce(v_filter->>'status','')),'') is null then
      raise exception 'status is required for status scope' using errcode='22023';
    end if;
    select coalesce(array_agg(t.id),array[]::uuid[])
      into v_ids from public.teachers t
     where lower(coalesce(t.account_status,'')) = lower(v_filter->>'status')
        or lower(coalesce(t.subscription_status,'')) = lower(v_filter->>'status');
  else
    select coalesce(array_agg(t.id),array[]::uuid[])
      into v_ids from public.teachers t;
  end if;

  v_expected := coalesce(cardinality(v_ids),0);

  insert into public.teacher_broadcast_notifications
    (sender_admin_id,target_scope,target_filter,title,body,expected_recipients,queued_count,status,request_key)
  values
    (v_uid,v_scope,v_filter,v_title,v_body,v_expected,v_expected,
     case when v_expected=0 then 'completed' else 'queued' end,
     nullif(btrim(coalesce(p_request_key,'')),'' ))
  returning id into v_broadcast_id;

  if v_expected > 0 then
    insert into public.push_notifications
      (recipient_user_id,event_type,title,body,data,dedupe_key,status,broadcast_id,attempt_count,next_attempt_at)
    select distinct
      uid,
      'admin_teacher_broadcast',
      v_title,
      v_body,
      jsonb_build_object(
        'type','admin_broadcast',
        'broadcast_id',v_broadcast_id::text,
        'target_scope',v_scope,
        'title',v_title,
        'body',v_body
      ),
      'broadcast_'||v_broadcast_id::text||'_'||uid::text,
      'pending',
      v_broadcast_id,
      0,
      now()
    from unnest(v_ids) as uid
    on conflict (dedupe_key) do nothing;
    get diagnostics v_queued = row_count;
  end if;

  update public.teacher_broadcast_notifications
     set queued_count=v_queued,
         status=case when v_expected=0 then 'completed' else 'queued' end
   where id=v_broadcast_id;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,'SEND_TEACHER_BROADCAST',null,
    jsonb_build_object(
      'entity_type','broadcast_notification',
      'entity_id',v_broadcast_id::text,
      'target_scope',v_scope,
      'expected_recipients',v_expected,
      'queued_recipients',v_queued,
      'title',v_title,
      'result_status','QUEUED'
    )
  );

  return jsonb_build_object(
    'success',true,
    'broadcast_id',v_broadcast_id,
    'expected_recipients',v_expected,
    'queued_count',v_queued,
    'sent_count',0,
    'failed_count',0,
    'no_token_count',0,
    'status',case when v_expected=0 then 'completed' else 'queued' end
  );
end;
$$;

create or replace function public.claim_admin_push_notifications(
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
     where p.event_type='admin_teacher_broadcast'
       and p.attempt_count < 5
       and (
         (p.status in ('pending','failed') and p.next_attempt_at <= now())
         or (p.status='sending' and p.lease_expires_at < now())
       )
     order by p.created_at,p.id
     limit greatest(1,least(coalesce(p_limit,100),500))
     for update skip locked
  )
  update public.push_notifications p
     set status='sending',
         attempt_count=p.attempt_count+1,
         last_attempt_at=now(),
         lease_token=p_claim_token,
         lease_expires_at=now()+interval '4 minutes',
         last_error=null
    from candidates c
   where p.id=c.id
  returning p.*;
$$;

revoke all on function public.claim_admin_push_notifications(uuid,integer) from public,anon,authenticated;
grant execute on function public.claim_admin_push_notifications(uuid,integer) to service_role;

-- ---------------------------------------------------------------------------
-- 4. Support center.
-- ---------------------------------------------------------------------------
create table if not exists public.support_tickets (
  id uuid primary key default gen_random_uuid(),
  ticket_number text not null unique default ('TKT-'||upper(substr(replace(gen_random_uuid()::text,'-',''),1,8))),
  teacher_id uuid references public.teachers(id) on delete set null,
  teacher_name text,
  issue_type text not null default 'general',
  subject text not null,
  description text not null,
  status text not null default 'new',
  priority text not null default 'normal',
  assigned_admin_id uuid references auth.users(id) on delete set null,
  assigned_admin_name text,
  attachment_url text,
  close_reason text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.support_ticket_replies (
  id uuid primary key default gen_random_uuid(),
  ticket_id uuid not null references public.support_tickets(id) on delete cascade,
  sender_type text not null default 'admin',
  sender_id uuid references auth.users(id) on delete set null,
  sender_name text,
  message text not null,
  attachment_url text,
  created_at timestamptz not null default now()
);

grant select on public.support_ticket_replies to authenticated;

create index if not exists idx_support_tickets_updated on public.support_tickets(updated_at desc);
create index if not exists idx_support_replies_ticket_created on public.support_ticket_replies(ticket_id,created_at);

alter table public.support_tickets enable row level security;
alter table public.support_ticket_replies enable row level security;

drop policy if exists support_tickets_select on public.support_tickets;
create policy support_tickets_select on public.support_tickets
  for select to authenticated using (public.has_admin_permission('support_read'));
drop policy if exists support_tickets_insert on public.support_tickets;
create policy support_tickets_insert on public.support_tickets
  for insert to authenticated with check (public.has_admin_permission('support_write'));
drop policy if exists support_tickets_update on public.support_tickets;
create policy support_tickets_update on public.support_tickets
  for update to authenticated
  using (public.has_admin_permission('support_write'))
  with check (public.has_admin_permission('support_write'));

drop policy if exists support_replies_select on public.support_ticket_replies;
create policy support_replies_select on public.support_ticket_replies
  for select to authenticated using (public.has_admin_permission('support_read'));
drop policy if exists support_replies_insert on public.support_ticket_replies;
create policy support_replies_insert on public.support_ticket_replies
  for insert to authenticated with check (public.has_admin_permission('support_write'));

create or replace function public.get_support_tickets()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare v_rows jsonb;
begin
  if not public.has_admin_permission('support_read') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;
  select coalesce(jsonb_agg(to_jsonb(t) order by t.updated_at desc),'[]'::jsonb)
    into v_rows from public.support_tickets t;
  return v_rows;
end;
$$;

create or replace function public.admin_reply_support_ticket(
  p_ticket_id uuid,p_message text,p_attachment_url text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_name text;
  v_message text := btrim(coalesce(p_message,''));
  v_reply jsonb;
begin
  if not public.has_admin_permission('support_write') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;
  if v_message='' then
    raise exception 'Reply message cannot be empty' using errcode='22023';
  end if;
  select coalesce(full_name,email,'مشرف الدعم') into v_name
    from public.admin_users where user_id=v_uid limit 1;
  if not exists(select 1 from public.support_tickets where id=p_ticket_id) then
    raise exception 'Ticket not found' using errcode='P0002';
  end if;

  insert into public.support_ticket_replies
    (ticket_id,sender_type,sender_id,sender_name,message,attachment_url)
  values
    (p_ticket_id,'admin',v_uid,v_name,v_message,nullif(btrim(coalesce(p_attachment_url,'')),''))
  returning to_jsonb(support_ticket_replies) into v_reply;

  update public.support_tickets
     set updated_at=now(),
         status=case when status='new' then 'in_progress' else status end,
         assigned_admin_id=coalesce(assigned_admin_id,v_uid),
         assigned_admin_name=coalesce(assigned_admin_name,v_name)
   where id=p_ticket_id;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,'REPLY_SUPPORT_TICKET',
    (select teacher_id from public.support_tickets where id=p_ticket_id),
    jsonb_build_object('entity_type','support_ticket','entity_id',p_ticket_id::text,'result_status','SUCCESS')
  );
  return jsonb_build_object('success',true,'reply',v_reply);
end;
$$;

create or replace function public.admin_update_support_ticket(
  p_ticket_id uuid,p_status text,p_assigned_admin_id uuid default null,p_reason text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_status text := lower(btrim(coalesce(p_status,'')));
  v_old_status text;
  v_teacher uuid;
  v_assignee text;
begin
  if not public.has_admin_permission('support_write') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;
  if v_status not in ('new','in_progress','needs_info','resolved','closed') then
    raise exception 'Invalid ticket status' using errcode='22023';
  end if;
  select status,teacher_id into v_old_status,v_teacher
    from public.support_tickets where id=p_ticket_id for update;
  if not found then raise exception 'Ticket not found' using errcode='P0002'; end if;

  if p_assigned_admin_id is not null then
    select coalesce(full_name,email) into v_assignee
      from public.admin_users where user_id=p_assigned_admin_id and is_active=true limit 1;
    if v_assignee is null then
      raise exception 'Assigned administrator does not exist or is inactive' using errcode='22023';
    end if;
  end if;

  update public.support_tickets
     set status=v_status,
         assigned_admin_id=coalesce(p_assigned_admin_id,assigned_admin_id),
         assigned_admin_name=coalesce(v_assignee,assigned_admin_name),
         close_reason=case when v_status in ('resolved','closed')
                      then coalesce(nullif(btrim(coalesce(p_reason,'')),''),close_reason)
                      else close_reason end,
         updated_at=now()
   where id=p_ticket_id;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,case when v_status='closed' then 'CLOSE_SUPPORT_TICKET' else 'UPDATE_SUPPORT_TICKET' end,
    v_teacher,
    jsonb_build_object(
      'entity_type','support_ticket','entity_id',p_ticket_id::text,
      'previous_value',jsonb_build_object('status',v_old_status),
      'new_value',jsonb_build_object('status',v_status),
      'reason',coalesce(p_reason,''),'result_status','SUCCESS'
    )
  );
  return jsonb_build_object('success',true);
end;
$$;

-- ---------------------------------------------------------------------------
-- 5. System settings. Read/write access is limited to the super administrator.
-- ---------------------------------------------------------------------------
create table if not exists public.system_settings (
  key text primary key,
  category text not null default 'general',
  value jsonb not null default '{}'::jsonb,
  description text,
  updated_by uuid references auth.users(id) on delete set null,
  updated_at timestamptz not null default now()
);

alter table public.system_settings enable row level security;

drop policy if exists system_settings_super_admin_select on public.system_settings;
create policy system_settings_super_admin_select on public.system_settings
  for select to authenticated using (public.current_admin_role()='super_admin');

insert into public.system_settings(key,category,value,description)
values
 ('maintenance_mode','general','{"enabled":false,"message":"المنصة قيد الصيانة المجدولة مؤقتاً"}'::jsonb,'وضع الصيانة ورسالة التوقف'),
 ('trial_days','subscriptions','{"days":14,"auto_grant":true}'::jsonb,'مدة الفترة التجريبية الافتراضية'),
 ('usage_limits','limits','{"default_max_students":50,"max_devices_per_teacher":3}'::jsonb,'حدود الاستخدام الافتراضية'),
 ('plan_display_options','plans','{"show_annual_savings":true,"highlight_recommended":true,"currency_label":"ج.م"}'::jsonb,'خيارات عرض الباقات'),
 ('feature_flags','features','{"enable_manual_transfer":true,"enable_support_tickets":true,"enable_broadcast_push":true}'::jsonb,'مفاتيح تفعيل الخصائص'),
 ('system_announcement','messages','{"active":false,"title":"","body":""}'::jsonb,'إعلان المنصة')
on conflict(key) do nothing;

create or replace function public.get_system_settings()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare v_rows jsonb;
begin
  if public.current_admin_role() is distinct from 'super_admin' then
    raise exception 'Super admin only' using errcode='42501';
  end if;
  select coalesce(jsonb_agg(to_jsonb(s) order by s.category,s.key),'[]'::jsonb)
    into v_rows from public.system_settings s;
  return v_rows;
end;
$$;

create or replace function public.update_system_setting(
  p_key text,p_category text,p_value jsonb,p_reason text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_old jsonb;
  v_key text := btrim(coalesce(p_key,''));
begin
  if public.current_admin_role() is distinct from 'super_admin' then
    raise exception 'Super admin only' using errcode='42501';
  end if;
  if v_key='' then raise exception 'Setting key is required' using errcode='22023'; end if;
  select value into v_old from public.system_settings where key=v_key;
  insert into public.system_settings(key,category,value,updated_by,updated_at)
  values(v_key,coalesce(nullif(btrim(p_category),''),'general'),coalesce(p_value,'{}'::jsonb),v_uid,now())
  on conflict(key) do update
    set category=excluded.category,value=excluded.value,updated_by=v_uid,updated_at=now();

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,'UPDATE_SYSTEM_SETTING',null,
    jsonb_build_object('entity_type','system_setting','entity_id',v_key,
      'previous_value',coalesce(v_old,'{}'::jsonb),'new_value',coalesce(p_value,'{}'::jsonb),
      'reason',coalesce(p_reason,'تحديث إعدادات النظام'),'result_status','SUCCESS')
  );
  return jsonb_build_object('success',true);
end;
$$;

-- ---------------------------------------------------------------------------
-- 6. Dashboard snapshot and safe subscription administration.
-- ---------------------------------------------------------------------------
create or replace function public.get_admin_dashboard_extended()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_new_today integer := 0;
  v_new_month integer := 0;
  v_incomplete integer := 0;
  v_revenue_today numeric := 0;
  v_prev_month_revenue numeric := 0;
  v_by_plan jsonb := '[]'::jsonb;
begin
  if not public.has_admin_permission('dashboard_view') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;

  select
    count(*) filter(where t.created_at >= date_trunc('day',now())),
    count(*) filter(where t.created_at >= date_trunc('month',now())),
    count(*) filter(where coalesce(btrim(t.full_name),'')='' or coalesce(btrim(t.phone_number),'')='')
  into v_new_today,v_new_month,v_incomplete
  from public.teachers t;

  select
    coalesce(sum(spr.amount) filter(where spr.created_at >= date_trunc('day',now())),0),
    coalesce(sum(spr.amount) filter(
      where spr.created_at >= date_trunc('month',now())-interval '1 month'
        and spr.created_at < date_trunc('month',now())
    ),0)
  into v_revenue_today,v_prev_month_revenue
  from public.subscription_payment_requests spr
  where lower(coalesce(spr.status,'')) in ('approved','accepted','confirmed','paid','معتمد','مقبول')
    and spr.amount > 0;

  select coalesce(jsonb_agg(row_to_json(x)),'[]'::jsonb)
    into v_by_plan
    from (
      select coalesce(sp.name,spr.plan_id::text,'باقة غير محددة') as plan_name,
             count(*) as approved_count,
             coalesce(sum(spr.amount),0) as total_revenue
        from public.subscription_payment_requests spr
        left join public.subscription_plans sp on sp.id=spr.plan_id
       where lower(coalesce(spr.status,'')) in ('approved','accepted','confirmed','paid','معتمد','مقبول')
         and spr.amount > 0
       group by coalesce(sp.name,spr.plan_id::text,'باقة غير محددة')
       order by total_revenue desc
    ) x;

  return jsonb_build_object(
    'new_teachers_today',v_new_today,
    'new_teachers_month',v_new_month,
    'incomplete_registrations',v_incomplete,
    'revenue_today',v_revenue_today,
    'previous_month_revenue',v_prev_month_revenue,
    'revenue_by_plan',v_by_plan
  );
end;
$$;

create or replace function public.admin_manage_subscription(
  p_teacher_id uuid,
  p_action text,
  p_plan_id uuid default null,
  p_duration_days integer default 30,
  p_reason text default ''
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_action text := lower(btrim(coalesce(p_action,'')));
  v_reason text := btrim(coalesce(p_reason,''));
  v_teacher public.teachers%rowtype;
  v_old jsonb;
  v_duration integer := greatest(1,least(coalesce(p_duration_days,30),3660));
  v_start timestamptz;
  v_end timestamptz;
  v_plan_limit integer;
  v_plan_price numeric;
begin
  if not public.has_admin_permission('subscriptions_write') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;
  if v_reason='' then
    raise exception 'A reason is required for subscription changes' using errcode='22023';
  end if;

  select * into v_teacher from public.teachers where id=p_teacher_id for update;
  if not found then raise exception 'Teacher not found' using errcode='P0002'; end if;

  v_old := jsonb_build_object(
    'subscription_status',v_teacher.subscription_status,
    'subscription_start_date',v_teacher.subscription_start_date,
    'subscription_end_date',v_teacher.subscription_end_date,
    'plan_id',v_teacher.plan_id
  );

  if v_action in ('upgrade','downgrade','change_plan','renew','grant_grace') then
    if p_plan_id is not null then
      select student_limit,monthly_price into v_plan_limit,v_plan_price
        from public.subscription_plans
       where id=p_plan_id and is_active=true;
      if not found then
        raise exception 'The selected subscription plan is missing or inactive' using errcode='22023';
      end if;
    else
      v_plan_limit := null;
      v_plan_price := null;
    end if;

    v_start := case
      when v_teacher.subscription_end_date is not null
       and v_teacher.subscription_end_date > now()
        then v_teacher.subscription_end_date
      else now()
    end;
    v_end := v_start + make_interval(days=>v_duration);

    update public.teachers
       set plan_id=coalesce(p_plan_id,plan_id),
           subscription_status='active',
           subscription_start_date=coalesce(subscription_start_date,v_start),
           subscription_end_date=v_end,
           updated_at=now()
     where id=p_teacher_id;

    insert into public.teacher_subscriptions
      (teacher_id,duration_days,start_date,end_date,action_type,admin_id,notes,plan_id,price_paid,student_limit_snapshot)
    values
      (p_teacher_id,v_duration,v_start,v_end,v_action,v_uid,v_reason,
       coalesce(p_plan_id,v_teacher.plan_id),v_plan_price,v_plan_limit);
  elsif v_action='cancel' then
    update public.teachers
       set subscription_status='expired',
           subscription_end_date=now(),
           updated_at=now()
     where id=p_teacher_id;

    insert into public.teacher_subscriptions
      (teacher_id,duration_days,start_date,end_date,action_type,admin_id,notes,plan_id,price_paid,student_limit_snapshot)
    values
      (p_teacher_id,1,coalesce(v_teacher.subscription_start_date,now()),now(),
       'cancel',v_uid,v_reason,v_teacher.plan_id,null,null);
  else
    raise exception 'Invalid subscription action' using errcode='22023';
  end if;

  insert into public.admin_audit_logs(admin_id,action,target_teacher_id,details)
  values (
    v_uid,'SUBSCRIPTION_'||upper(v_action),p_teacher_id,
    jsonb_build_object(
      'entity_type','teacher_subscription',
      'entity_id',p_teacher_id::text,
      'previous_value',v_old,
      'new_value',jsonb_build_object(
        'action',v_action,'plan_id',coalesce(p_plan_id,v_teacher.plan_id),
        'duration_days',v_duration,'subscription_start_date',v_start,
        'subscription_end_date',v_end
      ),
      'reason',v_reason,'result_status','SUCCESS'
    )
  );
  return jsonb_build_object('success',true,'subscription_end_date',v_end);
end;
$$;

-- ---------------------------------------------------------------------------
-- 7. Least-privilege policies and function grants.
-- ---------------------------------------------------------------------------
drop policy if exists admin_users_select_admin on public.admin_users;
drop policy if exists admin_users_select_self_or_manage on public.admin_users;
create policy admin_users_select_self_or_manage on public.admin_users
  for select to authenticated
  using (
    user_id=(select auth.uid())
    or public.has_admin_permission('admins_manage')
    or public.has_admin_permission('audit_read')
  );

drop policy if exists admin_audit_logs_select_admin on public.admin_audit_logs;
drop policy if exists admins_read_audit_logs on public.admin_audit_logs;
create policy admins_read_audit_logs on public.admin_audit_logs
  for select to authenticated
  using (public.has_admin_permission('audit_read'));

drop policy if exists admins_insert_own_audit_logs on public.admin_audit_logs;
create policy admins_insert_own_audit_logs on public.admin_audit_logs
  for insert to authenticated
  with check (public.is_admin() and admin_id=(select auth.uid()));

-- There are deliberately no authenticated UPDATE or DELETE policies on audit logs.
-- Direct table writes for sensitive tables remain unavailable; mutations go through
-- permission-checking RPCs or service_role Edge Functions.

revoke all on function public.current_admin_role() from public,anon;
grant execute on function public.current_admin_role() to authenticated;

revoke all on function public.has_admin_permission(text) from public,anon;
grant execute on function public.has_admin_permission(text) to authenticated;

revoke all on function public.admin_get_users() from public,anon;
grant execute on function public.admin_get_users() to authenticated;

revoke all on function public.admin_upsert_user(uuid,text,text,text,jsonb,boolean,text) from public,anon;
grant execute on function public.admin_upsert_user(uuid,text,text,text,jsonb,boolean,text) to authenticated;

revoke all on function public.admin_record_login() from public,anon;
grant execute on function public.admin_record_login() to authenticated;

revoke all on function public.get_admin_notifications(integer) from public,anon;
grant execute on function public.get_admin_notifications(integer) to authenticated;

revoke all on function public.mark_admin_notification_read(uuid,boolean) from public,anon;
grant execute on function public.mark_admin_notification_read(uuid,boolean) to authenticated;

revoke all on function public.send_teacher_broadcast_notification(text,jsonb,text,text,text) from public,anon;
grant execute on function public.send_teacher_broadcast_notification(text,jsonb,text,text,text) to authenticated;

revoke all on function public.get_support_tickets() from public,anon;
grant execute on function public.get_support_tickets() to authenticated;

revoke all on function public.admin_reply_support_ticket(uuid,text,text) from public,anon;
grant execute on function public.admin_reply_support_ticket(uuid,text,text) to authenticated;

revoke all on function public.admin_update_support_ticket(uuid,text,uuid,text) from public,anon;
grant execute on function public.admin_update_support_ticket(uuid,text,uuid,text) to authenticated;

revoke all on function public.get_system_settings() from public,anon;
grant execute on function public.get_system_settings() to authenticated;

revoke all on function public.update_system_setting(text,text,jsonb,text) from public,anon;
grant execute on function public.update_system_setting(text,text,jsonb,text) to authenticated;

revoke all on function public.get_admin_dashboard_extended() from public,anon;
grant execute on function public.get_admin_dashboard_extended() to authenticated;

revoke all on function public.admin_manage_subscription(uuid,text,uuid,integer,text) from public,anon;
grant execute on function public.admin_manage_subscription(uuid,text,uuid,integer,text) to authenticated;

commit;
