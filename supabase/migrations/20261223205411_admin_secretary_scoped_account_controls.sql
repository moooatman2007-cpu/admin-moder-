
-- Account directory, relationship details and teacher-scoped secretary controls.
BEGIN;

-- Reproducible deployment of secretary invitation rows in account listings and relationship details.

BEGIN;

CREATE OR REPLACE FUNCTION public.admin_list_madar_accounts(p_account_type text DEFAULT 'all'::text, p_status text DEFAULT 'all'::text, p_search text DEFAULT NULL::text, p_limit integer DEFAULT 100, p_offset integer DEFAULT 0)
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO ''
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
        UNION ALL
        SELECT tsi.secretary_user_id AS user_id, tsi.owner_teacher_id, 'invited'::text AS status, tsi.created_at
        FROM public.teacher_secretary_invites tsi
        WHERE tsi.secretary_user_id IS NOT NULL AND tsi.status = 'pending'
    ),
    secretary_accounts AS (
        SELECT sr.user_id AS account_id,
            coalesce(nullif(btrim(au.raw_user_meta_data ->> 'full_name'), ''),
                nullif(split_part(coalesce(au.email, ''), '@', 1), ''), 'سكرتارية مدار') AS full_name,
            au.email, au.phone,
            CASE WHEN bool_or(sr.status = 'active') THEN 'active'
                 WHEN bool_or(sr.status IN ('invited','pending')) THEN 'pending'
                 ELSE 'revoked' END AS status,
            min(sr.created_at) AS created_at,
            count(DISTINCT sr.owner_teacher_id)::integer AS related_count,
            'مدرسون مرتبطون'::text AS relation_label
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
$function$
;

CREATE OR REPLACE FUNCTION public.admin_get_madar_account_details(p_account_type text, p_account_id uuid)
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO ''
AS $function$
DECLARE
    v_type text := lower(btrim(coalesce(p_account_type, '')));
    v_result jsonb;
BEGIN
    IF NOT public.has_admin_permission('system_accounts_read') THEN
        RAISE EXCEPTION 'Unauthorized: system_accounts_read required' USING ERRCODE = '42501';
    END IF;
    IF p_account_id IS NULL THEN
        RAISE EXCEPTION 'Account id is required' USING ERRCODE = '22023';
    END IF;

    IF v_type = 'parent' THEN
        SELECT jsonb_build_object(
            'account', jsonb_build_object(
                'id', pp.id, 'account_type', 'parent', 'full_name', pp.full_name,
                'email', coalesce(nullif(pp.email, ''), au.email),
                'phone', coalesce(nullif(pp.phone, ''), au.phone),
                'status', pp.status, 'created_at', pp.created_at
            ),
            'summary', jsonb_build_object(
                'children_count', count(DISTINCT psl.family_student_id),
                'active_children_count', count(DISTINCT psl.family_student_id)
                    FILTER (WHERE psl.status = 'active' AND fs.status = 'active'),
                'linked_teachers_count', count(DISTINCT stl.teacher_id)
                    FILTER (WHERE stl.status = 'active')
            ),
            'relationships', coalesce((
                SELECT jsonb_agg(jsonb_build_object(
                    'kind', 'student', 'id', child.id, 'full_name', child.display_name,
                    'status', child.status,
                    'detail', coalesce(child.relationship, 'صلة القرابة غير محددة'),
                    'secondary', coalesce(child.teacher_names, 'لا يوجد مدرسون مرتبطون حالياً')
                ) ORDER BY child.display_name)
                FROM (
                    SELECT DISTINCT fs.id, fs.display_name, fs.status, psl.relationship,
                        (
                            SELECT string_agg(DISTINCT t.full_name, '، ' ORDER BY t.full_name)
                            FROM public.student_teacher_links stl2
                            JOIN public.teachers t ON t.id = stl2.teacher_id
                            WHERE stl2.family_student_id = fs.id AND stl2.status = 'active'
                        ) AS teacher_names
                    FROM public.parent_student_links psl
                    JOIN public.family_students fs ON fs.id = psl.family_student_id
                    WHERE psl.parent_id = pp.id
                ) child
            ), '[]'::jsonb)
        )
        INTO v_result
        FROM public.parent_profiles pp
        JOIN auth.users au ON au.id = pp.id
        LEFT JOIN public.parent_student_links psl ON psl.parent_id = pp.id
        LEFT JOIN public.family_students fs ON fs.id = psl.family_student_id
        LEFT JOIN public.student_teacher_links stl
            ON stl.family_student_id = fs.id AND stl.status = 'active'
        WHERE pp.id = p_account_id
        GROUP BY pp.id, pp.full_name, pp.email, pp.phone, pp.status, pp.created_at, au.email, au.phone;

    ELSIF v_type = 'student' THEN
        SELECT jsonb_build_object(
            'account', jsonb_build_object(
                'id', fs.id, 'account_type', 'student', 'full_name', fs.display_name,
                'email', au.email, 'phone', au.phone, 'status', fs.status, 'created_at', fs.created_at
            ),
            'summary', jsonb_build_object(
                'parents_count', (
                    SELECT count(DISTINCT psl.parent_id) FROM public.parent_student_links psl
                    WHERE psl.family_student_id = fs.id AND psl.status = 'active'
                ),
                'teachers_count', (
                    SELECT count(DISTINCT stl.teacher_id) FROM public.student_teacher_links stl
                    WHERE stl.family_student_id = fs.id AND stl.status = 'active'
                )
            ),
            'relationships', coalesce((
                SELECT jsonb_agg(rel.item ORDER BY rel.sort_order, rel.full_name)
                FROM (
                    SELECT 1 AS sort_order, pp.full_name,
                        jsonb_build_object(
                            'kind','parent','id',pp.id,'full_name',pp.full_name,'status',psl.status,
                            'detail',coalesce(psl.relationship,'ولي أمر'),
                            'secondary',concat(
                                CASE WHEN psl.is_primary THEN 'ولي الأمر الأساسي' ELSE 'ولي أمر مرتبط' END,
                                CASE WHEN psl.can_view_payments THEN ' • يمكنه عرض المدفوعات' ELSE '' END
                            )
                        ) AS item
                    FROM public.parent_student_links psl
                    JOIN public.parent_profiles pp ON pp.id = psl.parent_id
                    WHERE psl.family_student_id = fs.id
                    UNION ALL
                    SELECT 2 AS sort_order, t.full_name,
                        jsonb_build_object(
                            'kind','teacher','id',t.id,'full_name',t.full_name,'status',stl.status,
                            'detail',coalesce(s.student_code,'ارتباط مدرسي'),
                            'secondary',coalesce(s.full_name,'سجل الطالب لدى المدرس')
                        ) AS item
                    FROM public.student_teacher_links stl
                    JOIN public.teachers t ON t.id = stl.teacher_id
                    LEFT JOIN public.students s ON s.id = stl.teacher_student_id
                    WHERE stl.family_student_id = fs.id
                ) rel
            ), '[]'::jsonb)
        )
        INTO v_result
        FROM public.family_students fs
        LEFT JOIN auth.users au ON au.id = fs.student_user_id
        WHERE fs.id = p_account_id;

    ELSIF v_type = 'secretary' THEN
        WITH secretary_relationships AS (
            SELECT ts.owner_teacher_id AS teacher_id, ts.status, ts.permissions, ts.created_at
            FROM public.teacher_secretaries ts WHERE ts.secretary_user_id = p_account_id
            UNION ALL
            SELECT o.owner_teacher_id AS teacher_id, om.status, om.permissions, om.created_at
            FROM public.organization_members om
            JOIN public.organizations o ON o.id = om.organization_id
            WHERE om.teacher_id = p_account_id AND om.role = 'secretary'
            UNION ALL
            SELECT tsi.owner_teacher_id AS teacher_id, 'invited'::text AS status, tsi.permissions, tsi.created_at
            FROM public.teacher_secretary_invites tsi
            WHERE tsi.secretary_user_id = p_account_id AND tsi.status = 'pending'
        ),
        unique_relationships AS (
            SELECT teacher_id,
                CASE WHEN bool_or(status = 'active') THEN 'active'
                     WHEN bool_or(status IN ('invited','pending')) THEN 'pending'
                     ELSE 'revoked' END AS status,
                bool_or(permissions IS NOT NULL) AS has_custom_permissions,
                min(created_at) AS created_at
            FROM secretary_relationships
            GROUP BY teacher_id
        )
        SELECT jsonb_build_object(
            'account', jsonb_build_object(
                'id', au.id, 'account_type', 'secretary',
                'full_name', coalesce(nullif(btrim(au.raw_user_meta_data ->> 'full_name'), ''),
                    nullif(split_part(coalesce(au.email, ''), '@', 1), ''), 'سكرتارية مدار'),
                'email', au.email, 'phone', au.phone,
                'status', CASE WHEN bool_or(ur.status = 'active') THEN 'active'
                    WHEN bool_or(ur.status = 'pending') THEN 'pending' ELSE 'revoked' END,
                'created_at', min(ur.created_at)
            ),
            'summary', jsonb_build_object(
                'teachers_count', count(DISTINCT ur.teacher_id),
                'active_links_count', count(DISTINCT ur.teacher_id) FILTER (WHERE ur.status = 'active')
            ),
            'relationships', coalesce(jsonb_agg(
                jsonb_build_object(
                    'kind','teacher','id',t.id,'full_name',t.full_name,'status',ur.status,
                    'detail','ارتباط خاص بهذا المدرس',
                    'secondary',CASE WHEN ur.has_custom_permissions
                        THEN 'صلاحيات مخصصة لهذا المدرس' ELSE 'الصلاحيات الافتراضية لهذا المدرس' END
                ) ORDER BY t.full_name
            ) FILTER (WHERE t.id IS NOT NULL), '[]'::jsonb)
        )
        INTO v_result
        FROM auth.users au
        JOIN unique_relationships ur ON true
        LEFT JOIN public.teachers t ON t.id = ur.teacher_id
        WHERE au.id = p_account_id
        GROUP BY au.id, au.raw_user_meta_data, au.email, au.phone;

    ELSE
        RAISE EXCEPTION 'Account details are available for parent, student, and secretary accounts only'
            USING ERRCODE = '22023';
    END IF;

    IF v_result IS NULL THEN
        RAISE EXCEPTION 'Account not found' USING ERRCODE = 'P0002';
    END IF;
    RETURN v_result;
END;
$function$
;

REVOKE ALL ON FUNCTION public.admin_list_madar_accounts(text,text,text,integer,integer) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.admin_list_madar_accounts(text,text,text,integer,integer) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_get_madar_account_details(text,uuid) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.admin_get_madar_account_details(text,uuid) TO authenticated;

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
