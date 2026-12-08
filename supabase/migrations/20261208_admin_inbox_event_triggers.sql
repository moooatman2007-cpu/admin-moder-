-- Automatically populate the administration inbox from platform events.
begin;

create or replace function public.enqueue_admin_teacher_registration_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_name text := coalesce(nullif(btrim(new.full_name),''),nullif(btrim(new.email),''),'مدرس جديد');
begin
  insert into public.admin_notifications(
    event_type,title,body,source,target_route,entity_id,dedupe_key,metadata
  )
  values(
    'new_teacher_registered',
    'تسجيل مدرس جديد',
    'انضم '||v_name||' إلى المنصة وبانتظار مراجعة الحساب.',
    'database_trigger',
    'teachers',
    new.id::text,
    'admin_teacher_registered_'||new.id::text,
    jsonb_build_object('teacher_id',new.id,'teacher_name',v_name,'email',new.email)
  )
  on conflict(dedupe_key) do nothing;
  return new;
end;
$$;

create or replace function public.enqueue_admin_subscription_request_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_row jsonb := to_jsonb(new);
  v_request_id text := coalesce(v_row->>'id','');
  v_teacher_id uuid := nullif(v_row->>'teacher_id','')::uuid;
  v_plan_id uuid := nullif(v_row->>'plan_id','')::uuid;
  v_status text := lower(coalesce(v_row->>'status','pending'));
  v_teacher_name text := 'مدرس';
  v_plan_name text := 'باقة غير محددة';
  v_amount numeric := 0;
  v_event_type text;
  v_title text;
  v_route text;
  v_source text;
  v_dedupe text;
begin
  if v_status not in ('pending','new','submitted','awaiting_review','قيد_المراجعة','معلق') then
    return new;
  end if;

  if v_teacher_id is not null then
    select coalesce(nullif(btrim(t.full_name),''),nullif(btrim(t.email),''),'مدرس')
      into v_teacher_name
      from public.teachers t where t.id=v_teacher_id;
    v_teacher_name := coalesce(v_teacher_name,'مدرس');
  end if;

  if v_plan_id is not null then
    select coalesce(nullif(btrim(p.name),''),'باقة غير محددة')
      into v_plan_name
      from public.subscription_plans p where p.id=v_plan_id;
    v_plan_name := coalesce(v_plan_name,'باقة غير محددة');
  end if;

  if nullif(v_row->>'amount','') is not null then
    v_amount := (v_row->>'amount')::numeric;
  elsif nullif(v_row->>'price_at_request','') is not null then
    v_amount := (v_row->>'price_at_request')::numeric;
  end if;

  if tg_table_name='subscription_payment_requests' then
    v_event_type := 'payment_proof_uploaded';
    v_title := 'طلب دفع أو إيصال جديد';
    v_route := 'payments';
    v_source := 'subscription_payment_requests';
    v_dedupe := 'admin_payment_request_'||v_request_id;
  else
    v_event_type := 'teacher_subscription_request';
    v_title := 'طلب اشتراك جديد';
    v_route := 'payments';
    v_source := 'teacher_subscription_requests';
    v_dedupe := 'admin_teacher_subscription_'||v_request_id;
  end if;

  insert into public.admin_notifications(
    event_type,title,body,source,target_route,entity_id,dedupe_key,metadata
  )
  values(
    v_event_type,
    v_title,
    v_teacher_name||' • '||v_plan_name||' • '||v_amount::text||' ج.م',
    'database_trigger:'||v_source,
    v_route,
    v_request_id,
    v_dedupe,
    jsonb_build_object(
      'request_id',v_request_id,
      'teacher_id',v_teacher_id,
      'teacher_name',v_teacher_name,
      'plan_id',v_plan_id,
      'plan_name',v_plan_name,
      'amount',v_amount,
      'status',v_status
    )
  )
  on conflict(dedupe_key) do nothing;

  return new;
end;
$$;

drop trigger if exists trg_admin_teacher_registration_inbox on public.teachers;
create trigger trg_admin_teacher_registration_inbox
after insert on public.teachers
for each row execute function public.enqueue_admin_teacher_registration_notification();

drop trigger if exists trg_admin_teacher_subscription_inbox on public.teacher_subscription_requests;
create trigger trg_admin_teacher_subscription_inbox
after insert on public.teacher_subscription_requests
for each row execute function public.enqueue_admin_subscription_request_notification();

drop trigger if exists trg_admin_payment_request_inbox_insert on public.subscription_payment_requests;
create trigger trg_admin_payment_request_inbox_insert
after insert on public.subscription_payment_requests
for each row execute function public.enqueue_admin_subscription_request_notification();

drop trigger if exists trg_admin_payment_request_inbox_update on public.subscription_payment_requests;
create trigger trg_admin_payment_request_inbox_update
after update of proof_url,status on public.subscription_payment_requests
for each row
when (
  coalesce(new.proof_url,'') is distinct from coalesce(old.proof_url,'')
  or (old.status is distinct from new.status and lower(new.status) in ('pending','submitted','awaiting_review'))
)
execute function public.enqueue_admin_subscription_request_notification();

revoke all on function public.enqueue_admin_teacher_registration_notification() from public,anon,authenticated;
revoke all on function public.enqueue_admin_subscription_request_notification() from public,anon,authenticated;

commit;
