-- Unified admin account directory across Madar Teacher + Madar Family.
-- Additive only: no user rows, role links, academic records, or payment records are deleted.
BEGIN;

-- Extend the existing audit action allow-list for account lifecycle events.
ALTER TABLE public.admin_audit_logs
    DROP CONSTRAINT IF EXISTS chk_audit_action;
ALTER TABLE public.admin_audit_logs
    ADD CONSTRAINT chk_audit_action
    CHECK (action = ANY (ARRAY[
        'approve_subscription',
        'renew_subscription',
        'reject_request',
        'suspend_teacher',
        'reactivate_teacher',
        'DELETE_TEACHER_INITIATED',
        'DELETE_TEACHER',
        'sync_qa_teacher_subscription',
        'activate_teacher',
        'resolve_stuck_whatsapp_delivery',
        'ADMIN_ACCOUNT_STATUS_CHANGED'
    ]::text[]));

CREATE OR REPLACE FUNCTION public.admin_list_madar_accounts(
    p_account_type text DEFAULT 'all', p_status text DEFAULT 'all',
    p_search text DEFAULT NULL, p_limit integer DEFAULT 100, p_offset integer DEFAULT 0
)
RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = ''
AS $function$
DECLARE
    v_type text := lower(btrim(coalesce(nullif(p_account_type, ''), 'all')));
    v_status text := lower(btrim(coalesce(nullif(p_status, ''), 'all')));
    v_search text := nullif(btrim(coalesce(p_search, '')), '');
    v_limit integer := least(greatest(coalesce(p_limit, 100), 1), 200);
    v_offset integer := greatest(coalesce(p_offset, 0), 0);
    v_result jsonb;
BEGIN
    IF NOT public.has_admin_permission('system_accounts_read') THEN
        RAISE EXCEPTION 'Unauthorized: system_accounts_read required' USING ERRCODE = '42501';
    END IF;
    IF v_type NOT IN ('all', 'teacher', 'student', 'parent', 'secretary') THEN
        RAISE EXCEPTION 'Invalid account type' USING ERRCODE = '22023';
    END IF;

    WITH secretary_relationships AS (
        SELECT ts.secretary_user_id AS user_id, ts.owner_teacher_id, ts.status, ts.created_at
        FROM public.teacher_secretaries ts
        UNION ALL
        SELECT om.teacher_id AS user_id, o.owner_teacher_id, om.status, om.created_at
        FROM public.organization_members om
        JOIN public.organizations o ON o.id = om.organization_id
        WHERE om.role = 'secretary'
    ),
    secretary_accounts AS (
        SELECT
            sr.user_id AS account_id,
            coalesce(nullif(btrim(au.raw_user_meta_data ->> 'full_name'), ''),
                nullif(split_part(coalesce(au.email, ''), '@', 1), ''), 'سكرتارية مدار') AS full_name,
            au.email, au.phone,
            CASE WHEN bool_or(sr.status = 'active') THEN 'active'
                 WHEN bool_or(sr.status = 'invited') THEN 'pending' ELSE 'revoked' END AS status,
            min(sr.created_at) AS created_at,
            count(DISTINCT sr.owner_teacher_id)::integer AS related_count,
            'مدرس مرتبط'::text AS relation_label
        FROM secretary_relationships sr
        JOIN auth.users au ON au.id = sr.user_id
        WHERE NOT EXISTS (SELECT 1 FROM public.teachers t WHERE t.id = sr.user_id)
        GROUP BY sr.user_id, au.raw_user_meta_data, au.email, au.phone
    ),
    accounts AS (
        SELECT 'teacher'::text AS account_type, t.id AS account_id, t.full_name, t.email,
            t.phone_number AS phone, t.account_status AS status, t.created_at,
            (SELECT count(*)::integer FROM public.students s
             WHERE s.teacher_id = t.id AND s.deleted_at IS NULL) AS related_count,
            'طلاب نشطون'::text AS relation_label
        FROM public.teachers t
        UNION ALL
        SELECT 'parent', pp.id, pp.full_name, coalesce(nullif(pp.email, ''), au.email),
            pp.phone, pp.status, pp.created_at,
            (SELECT count(DISTINCT psl.family_student_id)::integer
             FROM public.parent_student_links psl
             JOIN public.family_students fs ON fs.id = psl.family_student_id
             WHERE psl.parent_id = pp.id AND psl.status = 'active' AND fs.status = 'active'),
            'أبناء مرتبطون'
        FROM public.parent_profiles pp JOIN auth.users au ON au.id = pp.id
        UNION ALL
        SELECT 'student', fs.id, fs.display_name, au.email, au.phone,
            fs.status, fs.created_at,
            (SELECT count(DISTINCT stl.teacher_id)::integer FROM public.student_teacher_links stl
             WHERE stl.family_student_id = fs.id AND stl.status = 'active'),
            'مدرسون مرتبطون'
        FROM public.family_students fs LEFT JOIN auth.users au ON au.id = fs.student_user_id
        UNION ALL
        SELECT 'secretary', sa.account_id, sa.full_name, sa.email, sa.phone,
            sa.status, sa.created_at, sa.related_count, sa.relation_label
        FROM secretary_accounts sa
    ),
    summary AS (
        SELECT count(*)::integer AS all_count,
            count(*) FILTER (WHERE account_type = 'teacher')::integer AS teachers_count,
            count(*) FILTER (WHERE account_type = 'student')::integer AS students_count,
            count(*) FILTER (WHERE account_type = 'parent')::integer AS parents_count,
            count(*) FILTER (WHERE account_type = 'secretary')::integer AS secretaries_count,
            count(*) FILTER (WHERE lower(status) IN ('suspended','archived','revoked','rejected','cancelled'))::integer AS inactive_count,
            count(*) FILTER (WHERE lower(status) IN ('pending','invited','new','submitted'))::integer AS pending_count
        FROM accounts
    ),
    filtered AS (
        SELECT * FROM accounts a
        WHERE (v_type = 'all' OR a.account_type = v_type)
          AND (v_status = 'all' OR lower(a.status) = v_status)
          AND (v_search IS NULL OR lower(concat_ws(' ',a.full_name,a.email,a.phone,a.relation_label))
               LIKE '%' || lower(v_search) || '%')
    ),
    page AS (
        SELECT coalesce(jsonb_agg(jsonb_build_object(
            'account_type',p.account_type,'account_id',p.account_id,'full_name',p.full_name,
            'email',p.email,'phone',p.phone,'status',p.status,'created_at',p.created_at,
            'related_count',p.related_count,'relation_label',p.relation_label
        ) ORDER BY p.created_at DESC NULLS LAST,p.account_id),'[]'::jsonb) AS accounts
        FROM (SELECT * FROM filtered ORDER BY created_at DESC NULLS LAST,account_id
              LIMIT v_limit OFFSET v_offset) p
    )
    SELECT jsonb_build_object(
        'accounts',page.accounts,
        'summary',(SELECT jsonb_build_object(
            'all_count',summary.all_count,'teachers_count',summary.teachers_count,
            'students_count',summary.students_count,'parents_count',summary.parents_count,
            'secretaries_count',summary.secretaries_count,'inactive_count',summary.inactive_count,
            'pending_count',summary.pending_count) FROM summary),
        'filtered_count',(SELECT count(*)::integer FROM filtered)
    ) INTO v_result FROM page;

    RETURN coalesce(v_result,jsonb_build_object('accounts','[]'::jsonb,'summary','{}'::jsonb,'filtered_count',0));
END;
$function$;

CREATE OR REPLACE FUNCTION public.admin_set_madar_account_status(
    p_account_type text,p_account_id uuid,p_new_status text,p_reason text
)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = ''
AS $function$
DECLARE
    v_type text := lower(btrim(coalesce(p_account_type,'')));
    v_status text := lower(btrim(coalesce(p_new_status,'')));
    v_reason text := btrim(coalesce(p_reason,''));
    v_old_status text;
    v_rows integer := 0;
    v_changed integer := 0;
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
        SELECT fs.status INTO v_old_status FROM public.family_students fs
        WHERE fs.id=p_account_id FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'Student account not found' USING ERRCODE = 'P0002'; END IF;
        UPDATE public.family_students SET status=v_status,updated_at=now() WHERE id=p_account_id;
    ELSIF v_type = 'secretary' THEN
        IF v_status NOT IN ('active','revoked') THEN
            RAISE EXCEPTION 'Secretary status must be active or revoked' USING ERRCODE = '22023';
        END IF;
        SELECT CASE
            WHEN EXISTS (SELECT 1 FROM public.teacher_secretaries ts WHERE ts.secretary_user_id=p_account_id AND ts.status='active')
              OR EXISTS (SELECT 1 FROM public.organization_members om WHERE om.teacher_id=p_account_id AND om.role='secretary' AND om.status='active')
            THEN 'active' ELSE 'revoked' END INTO v_old_status;

        UPDATE public.teacher_secretaries SET status=v_status,
            revoked_at=CASE WHEN v_status='revoked' THEN now() ELSE NULL END,updated_at=now()
        WHERE secretary_user_id=p_account_id AND status<>v_status;
        GET DIAGNOSTICS v_changed=ROW_COUNT;
        v_rows:=v_rows+v_changed;

        UPDATE public.organization_members SET status=CASE WHEN v_status='revoked' THEN 'suspended' ELSE 'active' END
        WHERE teacher_id=p_account_id AND role='secretary'
          AND status<>CASE WHEN v_status='revoked' THEN 'suspended' ELSE 'active' END;
        GET DIAGNOSTICS v_changed=ROW_COUNT;
        v_rows:=v_rows+v_changed;

        IF v_rows=0
           AND NOT EXISTS (SELECT 1 FROM public.teacher_secretaries ts WHERE ts.secretary_user_id=p_account_id)
           AND NOT EXISTS (SELECT 1 FROM public.organization_members om WHERE om.teacher_id=p_account_id AND om.role='secretary') THEN
            RAISE EXCEPTION 'Secretary account link not found' USING ERRCODE = 'P0002';
        END IF;

        IF v_status='revoked' THEN
            UPDATE public.teacher_secretary_invites SET status='revoked',updated_at=now()
            WHERE secretary_user_id=p_account_id AND status='pending';
        END IF;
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

REVOKE ALL ON FUNCTION public.admin_list_madar_accounts(text,text,text,integer,integer) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_list_madar_accounts(text,text,text,integer,integer) TO authenticated;
REVOKE ALL ON FUNCTION public.admin_set_madar_account_status(text,uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_set_madar_account_status(text,uuid,text,text) TO authenticated;

COMMIT;
