-- Reassert the teacher-scoped secretary lifecycle after the account directory rollout.

BEGIN;

CREATE OR REPLACE FUNCTION public.admin_set_madar_account_status(
    p_account_type text, p_account_id uuid, p_new_status text, p_reason text
)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
AS $function$
DECLARE
    v_type text := lower(btrim(coalesce(p_account_type,'')));
    v_status text := lower(btrim(coalesce(p_new_status,'')));
    v_reason text := btrim(coalesce(p_reason,''));
    v_old_status text;
BEGIN
    IF NOT public.has_admin_permission('system_accounts_write') THEN
        RAISE EXCEPTION 'Unauthorized: system_accounts_write required' USING ERRCODE = '42501';
    END IF;
    IF p_account_id IS NULL OR char_length(v_reason) < 4 THEN
        RAISE EXCEPTION 'Account id and a meaningful reason are required' USING ERRCODE = '22023';
    END IF;
    IF v_type = 'teacher' THEN
        RAISE EXCEPTION 'Use the dedicated teacher approval, suspension, subscription, and deletion workflows'
            USING ERRCODE = '22023';
    ELSIF v_type = 'secretary' THEN
        RAISE EXCEPTION 'Manage secretary access per teacher using admin_set_secretary_teacher_link_status'
            USING ERRCODE = '22023';
    ELSIF v_type = 'parent' THEN
        IF v_status NOT IN ('active','suspended') THEN
            RAISE EXCEPTION 'Parent status must be active or suspended' USING ERRCODE = '22023';
        END IF;
        SELECT pp.status INTO v_old_status FROM public.parent_profiles pp WHERE pp.id=p_account_id FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'Parent account not found' USING ERRCODE = 'P0002'; END IF;
        UPDATE public.parent_profiles SET status=v_status,updated_at=now() WHERE id=p_account_id;
    ELSIF v_type = 'student' THEN
        IF v_status NOT IN ('active','archived') THEN
            RAISE EXCEPTION 'Student status must be active or archived' USING ERRCODE = '22023';
        END IF;
        SELECT fs.status INTO v_old_status FROM public.family_students fs WHERE fs.id=p_account_id FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'Student account not found' USING ERRCODE = 'P0002'; END IF;
        UPDATE public.family_students SET status=v_status,updated_at=now() WHERE id=p_account_id;
    ELSE
        RAISE EXCEPTION 'Invalid account type' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.admin_audit_logs (
        admin_id,action,target_teacher_id,details,result_status,operation_details
    ) VALUES (
        auth.uid(),'ADMIN_ACCOUNT_STATUS_CHANGED',NULL,
        jsonb_build_object('entity_type',v_type,'entity_id',p_account_id,'previous_status',v_old_status,
            'new_status',v_status,'reason',v_reason,'result_status','SUCCESS'),
        'SUCCESS',
        jsonb_build_object('entity_type',v_type,'entity_id',p_account_id,'previous_status',v_old_status,
            'new_status',v_status,'reason',v_reason)
    );
    RETURN jsonb_build_object('success',true,'account_type',v_type,'account_id',p_account_id,
        'previous_status',v_old_status,'new_status',v_status);
END;
$function$;

CREATE OR REPLACE FUNCTION public.admin_set_secretary_teacher_link_status(
    p_secretary_user_id uuid, p_owner_teacher_id uuid, p_new_status text, p_reason text
)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
AS $function$
DECLARE
    v_status text := lower(btrim(coalesce(p_new_status,'')));
    v_reason text := btrim(coalesce(p_reason,''));
    v_teacher_secretary_rows integer := 0;
    v_organization_member_rows integer := 0;
    v_invite_rows integer := 0;
    v_old_status text;
BEGIN
    IF NOT public.has_admin_permission('system_accounts_write') THEN
        RAISE EXCEPTION 'Unauthorized: system_accounts_write required' USING ERRCODE = '42501';
    END IF;
    IF p_secretary_user_id IS NULL OR p_owner_teacher_id IS NULL OR char_length(v_reason) < 4 THEN
        RAISE EXCEPTION 'Secretary, teacher and meaningful reason are required' USING ERRCODE = '22023';
    END IF;
    IF v_status NOT IN ('active','revoked') THEN
        RAISE EXCEPTION 'Secretary link status must be active or revoked' USING ERRCODE = '22023';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.teachers WHERE id=p_owner_teacher_id) THEN
        RAISE EXCEPTION 'Teacher account not found' USING ERRCODE = 'P0002';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM auth.users WHERE id=p_secretary_user_id) THEN
        RAISE EXCEPTION 'Secretary user not found' USING ERRCODE = 'P0002';
    END IF;

    SELECT CASE
        WHEN EXISTS (SELECT 1 FROM public.teacher_secretaries ts
            WHERE ts.secretary_user_id=p_secretary_user_id AND ts.owner_teacher_id=p_owner_teacher_id AND ts.status='active')
          OR EXISTS (SELECT 1 FROM public.organization_members om
            JOIN public.organizations o ON o.id=om.organization_id
            WHERE om.teacher_id=p_secretary_user_id AND om.role='secretary'
              AND o.owner_teacher_id=p_owner_teacher_id AND om.status='active')
        THEN 'active' ELSE 'inactive' END
    INTO v_old_status;

    UPDATE public.teacher_secretaries
       SET status=v_status, revoked_at=CASE WHEN v_status='revoked' THEN now() ELSE NULL END, updated_at=now()
     WHERE secretary_user_id=p_secretary_user_id AND owner_teacher_id=p_owner_teacher_id
       AND status<>v_status;
    GET DIAGNOSTICS v_teacher_secretary_rows=ROW_COUNT;

    UPDATE public.organization_members om
       SET status=CASE WHEN v_status='revoked' THEN 'suspended' ELSE 'active' END
      FROM public.organizations o
     WHERE o.id=om.organization_id AND o.owner_teacher_id=p_owner_teacher_id
       AND om.teacher_id=p_secretary_user_id AND om.role='secretary'
       AND om.status<>CASE WHEN v_status='revoked' THEN 'suspended' ELSE 'active' END;
    GET DIAGNOSTICS v_organization_member_rows=ROW_COUNT;

    IF v_status='revoked' THEN
        UPDATE public.teacher_secretary_invites
           SET status='revoked',updated_at=now()
         WHERE secretary_user_id=p_secretary_user_id AND owner_teacher_id=p_owner_teacher_id
           AND status='pending';
        GET DIAGNOSTICS v_invite_rows=ROW_COUNT;
    END IF;

    IF v_teacher_secretary_rows + v_organization_member_rows + v_invite_rows = 0
       AND NOT EXISTS (SELECT 1 FROM public.teacher_secretaries ts
           WHERE ts.secretary_user_id=p_secretary_user_id AND ts.owner_teacher_id=p_owner_teacher_id)
       AND NOT EXISTS (SELECT 1 FROM public.organization_members om
           JOIN public.organizations o ON o.id=om.organization_id
           WHERE om.teacher_id=p_secretary_user_id AND om.role='secretary' AND o.owner_teacher_id=p_owner_teacher_id)
       AND NOT EXISTS (SELECT 1 FROM public.teacher_secretary_invites i
           WHERE i.secretary_user_id=p_secretary_user_id AND i.owner_teacher_id=p_owner_teacher_id) THEN
        RAISE EXCEPTION 'Secretary is not linked to this teacher' USING ERRCODE = 'P0002';
    END IF;

    INSERT INTO public.admin_audit_logs (
        admin_id,action,target_teacher_id,details,result_status,operation_details
    ) VALUES (
        auth.uid(),'ADMIN_ACCOUNT_STATUS_CHANGED',p_owner_teacher_id,
        jsonb_build_object('entity_type','secretary_teacher_link','secretary_user_id',p_secretary_user_id,
            'teacher_id',p_owner_teacher_id,'previous_status',v_old_status,'new_status',v_status,
            'reason',v_reason,'result_status','SUCCESS'),
        'SUCCESS',
        jsonb_build_object('entity_type','secretary_teacher_link','secretary_user_id',p_secretary_user_id,
            'teacher_id',p_owner_teacher_id,'previous_status',v_old_status,'new_status',v_status,
            'reason',v_reason)
    );
    RETURN jsonb_build_object('success',true,'secretary_user_id',p_secretary_user_id,
        'teacher_id',p_owner_teacher_id,'previous_status',v_old_status,'new_status',v_status);
END;
$function$;

REVOKE ALL ON FUNCTION public.admin_set_madar_account_status(text,uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_set_madar_account_status(text,uuid,text,text) TO authenticated;
REVOKE ALL ON FUNCTION public.admin_set_secretary_teacher_link_status(uuid,uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_set_secretary_teacher_link_status(uuid,uuid,text,text) TO authenticated;

COMMIT;
