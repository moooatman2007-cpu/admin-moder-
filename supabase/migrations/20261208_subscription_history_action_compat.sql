-- Keep subscription administration compatible with production history constraints.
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
  v_history_action text;
begin
  if not public.has_admin_permission('subscriptions_write') then
    raise exception 'Unauthorized' using errcode='42501';
  end if;
  if v_reason='' then
    raise exception 'A reason is required for subscription changes' using errcode='22023';
  end if;

  select * into v_teacher
    from public.teachers
   where id=p_teacher_id
   for update;
  if not found then
    raise exception 'Teacher not found' using errcode='P0002';
  end if;

  v_old := jsonb_build_object(
    'subscription_status',v_teacher.subscription_status,
    'subscription_start_date',v_teacher.subscription_start_date,
    'subscription_end_date',v_teacher.subscription_end_date,
    'plan_id',v_teacher.plan_id
  );

  if v_action in ('upgrade','downgrade','change_plan','renew','grant_grace') then
    select student_limit,monthly_price
      into v_plan_limit,v_plan_price
      from public.subscription_plans
     where id=coalesce(p_plan_id,v_teacher.plan_id);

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

    v_history_action := case
      when v_action='upgrade' then 'upgrade'
      when v_action='renew' then 'renewal'
      else 'custom_extension'
    end;

    insert into public.teacher_subscriptions
      (teacher_id,duration_days,start_date,end_date,action_type,admin_id,notes,plan_id,price_paid,student_limit_snapshot)
    values
      (p_teacher_id,v_duration,v_start,v_end,v_history_action,v_uid,v_reason,
       coalesce(p_plan_id,v_teacher.plan_id),v_plan_price,v_plan_limit);

  elsif v_action='cancel' then
    update public.teachers
       set subscription_status='expired',
           subscription_end_date=now(),
           updated_at=now()
     where id=p_teacher_id;
    v_end := now();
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
        'action',v_action,
        'history_action_type',v_history_action,
        'plan_id',coalesce(p_plan_id,v_teacher.plan_id),
        'duration_days',case when v_action='cancel' then null else v_duration end,
        'subscription_start_date',v_start,
        'subscription_end_date',v_end
      ),
      'reason',v_reason,
      'result_status','SUCCESS'
    )
  );

  return jsonb_build_object(
    'success',true,
    'action',v_action,
    'subscription_end_date',v_end
  );
end;
$$;

revoke all on function public.admin_manage_subscription(uuid,text,uuid,integer,text) from public,anon;
grant execute on function public.admin_manage_subscription(uuid,text,uuid,integer,text) to authenticated;
