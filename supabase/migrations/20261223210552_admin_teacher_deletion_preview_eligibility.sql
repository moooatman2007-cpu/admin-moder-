-- Keep the deletion preview eligibility in lockstep with admin-delete-teacher.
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
    v_reasons jsonb := '[]'::jsonb;
    v_total bigint := 0;
    v_dependency_count integer := 0;
    v_account_status text;
    v_subscription_status text;
    v_subscription_start_date text;
    v_can_delete boolean := false;
BEGIN
    IF NOT public.has_admin_permission('teachers_delete') THEN
        RAISE EXCEPTION 'Unauthorized: teachers_delete required' USING ERRCODE = '42501';
    END IF;
    IF p_teacher_id IS NULL THEN
        RAISE EXCEPTION 'Teacher id is required' USING ERRCODE = '22023';
    END IF;

    SELECT jsonb_build_object(
        'id',t.id,'full_name',t.full_name,'email',t.email,
        'account_status',t.account_status,'subscription_status',t.subscription_status,
        'subscription_start_date',t.subscription_start_date,'created_at',t.created_at
    )
    INTO v_teacher
    FROM public.teachers t WHERE t.id=p_teacher_id;

    IF v_teacher IS NULL THEN
        RAISE EXCEPTION 'Teacher account not found' USING ERRCODE = 'P0002';
    END IF;

    v_account_status := lower(btrim(coalesce(v_teacher->>'account_status','')));
    v_subscription_status := lower(btrim(coalesce(v_teacher->>'subscription_status','')));
    v_subscription_start_date := btrim(coalesce(v_teacher->>'subscription_start_date',''));

    IF v_account_status NOT IN (
        'pending','new','معلق','قيد_المراجعة','تحت_المراجعة','submitted','rejected','مرفوض'
    ) THEN
        v_reasons := v_reasons || jsonb_build_array(
            'حالة الحساب الحالية غير مؤهلة للحذف النهائي؛ المسموح فقط بطلبات التسجيل المعلقة أو المرفوضة التي لم تبدأ العمل.'
        );
    END IF;

    IF v_subscription_status IN ('active','paid','trial','نشط','مدفوع')
       OR v_subscription_start_date <> '' THEN
        v_reasons := v_reasons || jsonb_build_array(
            'يوجد اشتراك نشط أو فترة اشتراك مسجلة؛ يجب الاحتفاظ بالسجل المالي واستخدام إيقاف الحساب بدلاً من الحذف.'
        );
    END IF;

    v_audit := public.check_teacher_foreign_dependencies(p_teacher_id::text);
    v_dependencies := coalesce(v_audit->'found_dependencies','[]'::jsonb);
    v_dependency_count := jsonb_array_length(v_dependencies);

    SELECT coalesce(sum((item->>'count')::bigint),0)
    INTO v_total
    FROM jsonb_array_elements(v_dependencies) AS d(item);

    IF v_dependency_count > 0 THEN
        v_reasons := v_reasons || jsonb_build_array(
            'توجد سجلات مرتبطة في جداول أخرى؛ لا يمكن حذفها تلقائياً حفاظاً على البيانات التعليمية والعائلية والمالية.'
        );
    END IF;

    v_can_delete := v_dependency_count = 0 AND jsonb_array_length(v_reasons) = 0;

    RETURN jsonb_build_object(
        'teacher',v_teacher,'can_delete',v_can_delete,
        'dependency_table_count',v_dependency_count,'total_linked_rows',v_total,
        'dependencies',v_dependencies,'eligibility_reasons',v_reasons,
        'policy','تعرض المعاينة نفس شروط خادم الحذف: حالة تسجيل معلقة/مرفوضة، لا اشتراك سابق/نشط، ولا أي تبعيات. يعيد الخادم فحص هذه الشروط عند التنفيذ.'
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.admin_preview_teacher_deletion(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.admin_preview_teacher_deletion(uuid) TO authenticated;
