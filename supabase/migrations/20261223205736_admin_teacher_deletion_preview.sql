-- Protected preview for teacher deletion; execution is still rechecked by the Edge Function.

CREATE OR REPLACE FUNCTION public.admin_preview_teacher_deletion(p_teacher_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_teacher jsonb;
    v_audit jsonb;
    v_dependencies jsonb := '[]'::jsonb;
    v_total bigint := 0;
    v_dependency_count integer := 0;
BEGIN
    IF NOT public.has_admin_permission('teachers_delete') THEN
        RAISE EXCEPTION 'Unauthorized: teachers_delete required' USING ERRCODE = '42501';
    END IF;
    IF p_teacher_id IS NULL THEN
        RAISE EXCEPTION 'Teacher id is required' USING ERRCODE = '22023';
    END IF;

    SELECT jsonb_build_object(
        'id',t.id,
        'full_name',t.full_name,
        'email',t.email,
        'account_status',t.account_status,
        'subscription_status',t.subscription_status,
        'created_at',t.created_at
    )
    INTO v_teacher
    FROM public.teachers t
    WHERE t.id=p_teacher_id;

    IF v_teacher IS NULL THEN
        RAISE EXCEPTION 'Teacher account not found' USING ERRCODE = 'P0002';
    END IF;

    -- Reuse the exact FK scan used by admin-delete-teacher. It excludes admin audit
    -- rows because the deletion worker first preserves them by clearing the FK.
    v_audit := public.check_teacher_foreign_dependencies(p_teacher_id::text);
    v_dependencies := coalesce(v_audit->'found_dependencies','[]'::jsonb);
    v_dependency_count := jsonb_array_length(v_dependencies);

    SELECT coalesce(sum((item->>'count')::bigint),0)
    INTO v_total
    FROM jsonb_array_elements(v_dependencies) AS d(item);

    RETURN jsonb_build_object(
        'teacher',v_teacher,
        'can_delete',v_dependency_count=0,
        'dependency_table_count',v_dependency_count,
        'total_linked_rows',v_total,
        'dependencies',v_dependencies,
        'policy','الحذف النهائي متاح فقط عندما لا توجد سجلات مرتبطة. يتم إعادة فحص التبعيات عند تنفيذ الحذف.'
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.admin_preview_teacher_deletion(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_preview_teacher_deletion(uuid) TO authenticated;
