-- MIDAR Admin Control Center: Complete Additive RBAC, Audit, Notifications, Support, Settings & Operations Migration
-- Safe, additive, idempotent migration. Does NOT drop or truncate any existing production table.

-- ============================================================================
-- 1. RBAC Extensions on admin_users & Anti-Escalation Guards
-- ============================================================================
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'admin_users') THEN
        ALTER TABLE public.admin_users ADD COLUMN IF NOT EXISTS permissions jsonb NOT NULL DEFAULT '[]'::jsonb;
        ALTER TABLE public.admin_users ADD COLUMN IF NOT EXISTS last_login_at timestamptz;
        ALTER TABLE public.admin_users ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();
    END IF;
END $$;

CREATE OR REPLACE FUNCTION public.current_admin_role()
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_role text;
    v_active boolean;
BEGIN
    IF v_uid IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT lower(btrim(coalesce(role, 'super_admin'))), coalesce(is_active, false)
    INTO v_role, v_active
    FROM public.admin_users
    WHERE user_id = v_uid
    LIMIT 1;

    IF NOT FOUND OR NOT v_active THEN
        RETURN NULL;
    END IF;

    RETURN CASE
        WHEN v_role IN ('super_admin', 'owner', 'admin', 'platform_admin', '') THEN 'super_admin'
        WHEN v_role IN ('operations_admin', 'operations', 'ops') THEN 'operations_admin'
        WHEN v_role IN ('finance_admin', 'finance', 'accounting') THEN 'finance_admin'
        WHEN v_role IN ('support_admin', 'support') THEN 'support_admin'
        WHEN v_role IN ('viewer_auditor', 'viewer', 'auditor', 'readonly') THEN 'viewer_auditor'
        ELSE 'viewer_auditor'
    END;
END;
$$;

CREATE OR REPLACE FUNCTION public.has_admin_permission(p_permission text)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_role text;
    v_perms jsonb;
    v_active boolean;
    v_perm text := lower(btrim(coalesce(p_permission, '')));
BEGIN
    IF v_uid IS NULL OR v_perm = '' THEN
        RETURN false;
    END IF;

    SELECT coalesce(is_active, false), coalesce(permissions, '[]'::jsonb)
    INTO v_active, v_perms
    FROM public.admin_users
    WHERE user_id = v_uid
    LIMIT 1;

    IF NOT FOUND OR NOT v_active THEN
        RETURN false;
    END IF;

    v_role := public.current_admin_role();
    IF v_role IS NULL THEN
        RETURN false;
    END IF;

    -- Super admin has full platform access
    IF v_role = 'super_admin' THEN
        RETURN true;
    END IF;

    -- Explicit per-user override permissions
    IF jsonb_typeof(v_perms) = 'array' AND (v_perms ? v_perm OR v_perms ? '*') THEN
        RETURN true;
    END IF;

    RETURN CASE v_role
        WHEN 'operations_admin' THEN v_perm IN (
            'dashboard_view', 'teachers_read', 'teachers_write',
            'students_read', 'subscriptions_read', 'subscriptions_write',
            'plans_read', 'notifications_read', 'notifications_send',
            'support_read', 'support_write', 'reports_view', 'reports_export',
            'audit_read', 'system_health_read'
        )
        WHEN 'finance_admin' THEN v_perm IN (
            'dashboard_view', 'revenue_read', 'payments_read', 'payments_review',
            'plans_read', 'plans_write', 'subscriptions_read',
            'teachers_read', 'notifications_read', 'reports_view', 'reports_export',
            'audit_read', 'system_health_read'
        )
        WHEN 'support_admin' THEN v_perm IN (
            'dashboard_view', 'teachers_read', 'students_read',
            'subscriptions_read', 'support_read', 'support_write',
            'notifications_read', 'notifications_send', 'audit_read', 'system_health_read'
        )
        WHEN 'viewer_auditor' THEN v_perm IN (
            'dashboard_view', 'revenue_read', 'teachers_read', 'students_read',
            'subscriptions_read', 'plans_read', 'payments_read',
            'notifications_read', 'support_read', 'reports_view',
            'audit_read', 'system_health_read'
        )
        ELSE false
    END;
END;
$$;

-- Prevent self-promotion, unauthorized admin mutation, or removing/demoting last active Super Admin
CREATE OR REPLACE FUNCTION public.guard_admin_users_mutation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_other_super_admins int := 0;
BEGIN
    -- Allow service_role/postgres migrations without auth.uid()
    IF v_actor IS NULL THEN
        RETURN COALESCE(NEW, OLD);
    END IF;

    IF public.current_admin_role() IS DISTINCT FROM 'super_admin' THEN
        RAISE EXCEPTION 'Forbidden: Only super_admin can modify admin_users' USING ERRCODE = '42501';
    END IF;

    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        IF lower(coalesce(OLD.role, 'super_admin')) IN ('super_admin', 'owner', 'admin', 'platform_admin', '')
           AND coalesce(OLD.is_active, false) = true THEN
            IF TG_OP = 'DELETE'
               OR coalesce(NEW.is_active, false) = false
               OR lower(coalesce(NEW.role, 'super_admin')) NOT IN ('super_admin', 'owner', 'admin', 'platform_admin', '') THEN
                SELECT count(*)
                INTO v_other_super_admins
                FROM public.admin_users
                WHERE id <> OLD.id
                  AND coalesce(is_active, false) = true
                  AND lower(coalesce(role, 'super_admin')) IN ('super_admin', 'owner', 'admin', 'platform_admin', '');

                IF v_other_super_admins = 0 THEN
                    RAISE EXCEPTION 'Cannot disable or demote the last active Super Admin' USING ERRCODE = '22023';
                END IF;
            END IF;
        END IF;

        IF TG_OP = 'UPDATE' AND OLD.user_id = v_actor AND NEW.is_active = false THEN
            RAISE EXCEPTION 'Super Admin cannot deactivate their own active account' USING ERRCODE = '22023';
        END IF;
    END IF;

    RETURN COALESCE(NEW, OLD);
END;
$$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'admin_users') THEN
        DROP TRIGGER IF EXISTS trg_admin_users_guard ON public.admin_users;
        CREATE TRIGGER trg_admin_users_guard
            BEFORE INSERT OR UPDATE OR DELETE ON public.admin_users
            FOR EACH ROW EXECUTE FUNCTION public.guard_admin_users_mutation();
    END IF;
END $$;

CREATE OR REPLACE FUNCTION public.admin_get_users()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_rows jsonb;
BEGIN
    IF NOT (public.has_admin_permission('admins_manage') OR public.has_admin_permission('audit_read')) THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(a) ORDER BY a.created_at DESC), '[]'::jsonb)
    INTO v_rows
    FROM (
        SELECT id, user_id, email, full_name, is_active, role, permissions, last_login_at, created_at, updated_at
        FROM public.admin_users
    ) a;

    RETURN v_rows;
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_upsert_user(
    p_user_id uuid,
    p_email text,
    p_full_name text,
    p_role text,
    p_permissions jsonb DEFAULT '[]'::jsonb,
    p_is_active boolean DEFAULT true,
    p_reason text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_role text := lower(btrim(coalesce(p_role, 'viewer_auditor')));
    v_old jsonb;
    v_new jsonb;
BEGIN
    IF public.current_admin_role() IS DISTINCT FROM 'super_admin' THEN
        RAISE EXCEPTION 'Forbidden: Only super_admin can manage admins' USING ERRCODE = '42501';
    END IF;

    IF v_role NOT IN ('super_admin', 'operations_admin', 'finance_admin', 'support_admin', 'viewer_auditor') THEN
        RAISE EXCEPTION 'Invalid admin role: %', p_role USING ERRCODE = '22023';
    END IF;

    SELECT to_jsonb(a) INTO v_old FROM public.admin_users a WHERE a.user_id = p_user_id LIMIT 1;

    IF v_old IS NULL THEN
        INSERT INTO public.admin_users (user_id, email, full_name, role, permissions, is_active, updated_at)
        VALUES (p_user_id, btrim(p_email), nullif(btrim(p_full_name), ''), v_role, coalesce(p_permissions, '[]'::jsonb), p_is_active, now())
        RETURNING to_jsonb(admin_users) INTO v_new;
    ELSE
        UPDATE public.admin_users
        SET email = coalesce(nullif(btrim(p_email), ''), email),
            full_name = coalesce(nullif(btrim(p_full_name), ''), full_name),
            role = v_role,
            permissions = coalesce(p_permissions, '[]'::jsonb),
            is_active = p_is_active,
            updated_at = now()
        WHERE user_id = p_user_id
        RETURNING to_jsonb(admin_users) INTO v_new;
    END IF;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_actor,
        CASE WHEN v_old IS NULL THEN 'CREATE_ADMIN_USER' ELSE 'UPDATE_ADMIN_USER' END,
        NULL,
        jsonb_build_object(
            'entity_type', 'admin_user',
            'entity_id', p_user_id::text,
            'previous_value', coalesce(v_old, '{}'::jsonb),
            'new_value', coalesce(v_new, '{}'::jsonb),
            'reason', coalesce(p_reason, 'تحديث صلاحيات المشرف'),
            'result_status', 'SUCCESS',
            'summary', 'تحديث حساب المشرف: ' || coalesce(nullif(btrim(p_email), ''), p_user_id::text) || ' (' || v_role || ')'
        )
    );

    RETURN jsonb_build_object('success', true, 'admin', v_new);
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_record_login()
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
BEGIN
    IF v_uid IS NULL OR NOT public.is_admin() THEN
        RETURN;
    END IF;

    UPDATE public.admin_users
    SET last_login_at = now(), updated_at = now()
    WHERE user_id = v_uid;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        'ADMIN_LOGIN',
        NULL,
        jsonb_build_object(
            'entity_type', 'admin_session',
            'entity_id', v_uid::text,
            'role', coalesce(public.current_admin_role(), 'unknown'),
            'result_status', 'SUCCESS',
            'summary', 'تسجيل دخول/تحقق جلسة المشرف'
        )
    );
END;
$$;

-- ============================================================================
-- 2. Audit Logs Immutable Hardening
-- ============================================================================
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'admin_audit_logs') THEN
        ALTER TABLE public.admin_audit_logs ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS "Admins read audit logs" ON public.admin_audit_logs;
        CREATE POLICY "Admins read audit logs"
            ON public.admin_audit_logs
            FOR SELECT
            USING (public.has_admin_permission('audit_read'));

        DROP POLICY IF EXISTS "Admins insert audit logs" ON public.admin_audit_logs;
        CREATE POLICY "Admins insert audit logs"
            ON public.admin_audit_logs
            FOR INSERT
            WITH CHECK (public.is_admin() AND admin_id = auth.uid());
        -- Explicitly NO UPDATE or DELETE policies for authenticated users to keep Audit Logs immutable.
    END IF;
END $$;

-- ============================================================================
-- 3. Persistent Admin Notifications Center & Teacher Broadcast Log
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.admin_notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type text NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    source text DEFAULT 'system',
    target_route text DEFAULT 'dashboard',
    entity_id text,
    dedupe_key text UNIQUE,
    is_read boolean NOT NULL DEFAULT false,
    read_by uuid,
    read_at timestamptz,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.admin_notifications ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Admins read notifications center" ON public.admin_notifications;
CREATE POLICY "Admins read notifications center"
    ON public.admin_notifications FOR SELECT
    USING (public.has_admin_permission('notifications_read'));

DROP POLICY IF EXISTS "Admins update notification read state" ON public.admin_notifications;
CREATE POLICY "Admins update notification read state"
    ON public.admin_notifications FOR UPDATE
    USING (public.has_admin_permission('notifications_read'))
    WITH CHECK (public.has_admin_permission('notifications_read'));

CREATE TABLE IF NOT EXISTS public.teacher_broadcast_notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    sender_admin_id uuid NOT NULL,
    target_scope text NOT NULL,
    target_filter jsonb NOT NULL DEFAULT '{}'::jsonb,
    title text NOT NULL,
    body text NOT NULL,
    expected_recipients int NOT NULL DEFAULT 0,
    sent_count int NOT NULL DEFAULT 0,
    status text NOT NULL DEFAULT 'queued',
    error_message text,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.teacher_broadcast_notifications ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Admins manage teacher broadcasts" ON public.teacher_broadcast_notifications;
CREATE POLICY "Admins manage teacher broadcasts"
    ON public.teacher_broadcast_notifications FOR ALL
    USING (public.has_admin_permission('notifications_send') OR public.has_admin_permission('notifications_read'))
    WITH CHECK (public.has_admin_permission('notifications_send'));

CREATE OR REPLACE FUNCTION public.get_admin_notifications(p_limit int DEFAULT 100)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_rows jsonb;
BEGIN
    IF NOT public.has_admin_permission('notifications_read') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(n) ORDER BY n.created_at DESC), '[]'::jsonb)
    INTO v_rows
    FROM (
        SELECT id, event_type, title, body, source, target_route, entity_id, dedupe_key, is_read, read_at, metadata, created_at
        FROM public.admin_notifications
        ORDER BY created_at DESC
        LIMIT greatest(1, least(coalesce(p_limit, 100), 250))
    ) n;

    RETURN v_rows;
END;
$$;

CREATE OR REPLACE FUNCTION public.mark_admin_notification_read(
    p_notification_id uuid DEFAULT NULL,
    p_mark_all boolean DEFAULT false
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
BEGIN
    IF NOT public.has_admin_permission('notifications_read') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF coalesce(p_mark_all, false) THEN
        UPDATE public.admin_notifications
        SET is_read = true, read_by = v_uid, read_at = now()
        WHERE is_read = false;
    ELSIF p_notification_id IS NOT NULL THEN
        UPDATE public.admin_notifications
        SET is_read = true, read_by = v_uid, read_at = now()
        WHERE id = p_notification_id;
    END IF;

    RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.send_teacher_broadcast_notification(
    p_target_scope text,
    p_target_filter jsonb DEFAULT '{}'::jsonb,
    p_title text DEFAULT '',
    p_body text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_title text := btrim(coalesce(p_title, ''));
    v_body text := btrim(coalesce(p_body, ''));
    v_scope text := lower(btrim(coalesce(p_target_scope, 'all')));
    v_recipient_ids uuid[];
    v_expected int := 0;
    v_broadcast_id uuid;
BEGIN
    IF NOT public.has_admin_permission('notifications_send') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF v_title = '' OR v_body = '' THEN
        RAISE EXCEPTION 'Notification title and body are required' USING ERRCODE = '22023';
    END IF;

    IF v_scope = 'teacher' THEN
        SELECT coalesce(array_agg(DISTINCT coalesce(t.user_id, t.id)), ARRAY[]::uuid[])
        INTO v_recipient_ids
        FROM public.teachers t
        WHERE t.id::text = coalesce(p_target_filter->>'teacher_id', '')
           OR t.user_id::text = coalesce(p_target_filter->>'teacher_id', '');
    ELSIF v_scope = 'plan' THEN
        SELECT coalesce(array_agg(DISTINCT coalesce(t.user_id, t.id)), ARRAY[]::uuid[])
        INTO v_recipient_ids
        FROM public.teachers t
        WHERE coalesce(t.plan_id::text, '') = coalesce(p_target_filter->>'plan_id', '')
           OR coalesce(t.subscription_plan_id::text, '') = coalesce(p_target_filter->>'plan_id', '');
    ELSIF v_scope = 'status' THEN
        SELECT coalesce(array_agg(DISTINCT coalesce(t.user_id, t.id)), ARRAY[]::uuid[])
        INTO v_recipient_ids
        FROM public.teachers t
        WHERE lower(coalesce(t.account_status, '')) = lower(coalesce(p_target_filter->>'status', ''))
           OR lower(coalesce(t.subscription_status, '')) = lower(coalesce(p_target_filter->>'status', ''));
    ELSE
        SELECT coalesce(array_agg(DISTINCT coalesce(t.user_id, t.id)), ARRAY[]::uuid[])
        INTO v_recipient_ids
        FROM public.teachers t;
    END IF;

    v_expected := coalesce(array_length(v_recipient_ids, 1), 0);

    INSERT INTO public.teacher_broadcast_notifications (
        sender_admin_id, target_scope, target_filter, title, body, expected_recipients, status
    )
    VALUES (
        v_uid, v_scope, coalesce(p_target_filter, '{}'::jsonb), v_title, v_body, v_expected, 'queued'
    )
    RETURNING id INTO v_broadcast_id;

    -- Queue push_notifications entries for targeted teachers when valid user_ids exist
    IF v_expected > 0 THEN
        INSERT INTO public.push_notifications (
            recipient_user_id, event_type, title, body, data, dedupe_key, status
        )
        SELECT
            uid,
            'admin_teacher_broadcast',
            v_title,
            v_body,
            jsonb_build_object('broadcast_id', v_broadcast_id::text, 'target_scope', v_scope),
            'broadcast_' || v_broadcast_id::text || '_' || uid::text,
            'pending'
        FROM unnest(v_recipient_ids) AS uid
        ON CONFLICT (dedupe_key) DO NOTHING;
    END IF;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        'SEND_TEACHER_BROADCAST',
        NULL,
        jsonb_build_object(
            'entity_type', 'broadcast_notification',
            'entity_id', v_broadcast_id::text,
            'target_scope', v_scope,
            'expected_recipients', v_expected,
            'title', v_title,
            'result_status', 'SUCCESS',
            'summary', 'إرسال إشعار جماعي للمدرسين (' || v_scope || ') - العدد المتوقع: ' || v_expected
        )
    );

    RETURN jsonb_build_object(
        'success', true,
        'broadcast_id', v_broadcast_id,
        'expected_recipients', v_expected
    );
END;
$$;

-- ============================================================================
-- 4. Support Center (Tickets + Replies)
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.support_tickets (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_number text UNIQUE NOT NULL DEFAULT ('TKT-' || upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 8))),
    teacher_id uuid,
    teacher_name text,
    issue_type text NOT NULL DEFAULT 'general',
    subject text NOT NULL,
    description text NOT NULL,
    status text NOT NULL DEFAULT 'new',
    priority text NOT NULL DEFAULT 'normal',
    assigned_admin_id uuid,
    assigned_admin_name text,
    attachment_url text,
    close_reason text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.support_ticket_replies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_id uuid NOT NULL REFERENCES public.support_tickets(id) ON DELETE CASCADE,
    sender_type text NOT NULL DEFAULT 'admin',
    sender_id uuid,
    sender_name text,
    message text NOT NULL,
    attachment_url text,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.support_tickets ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.support_ticket_replies ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Admins manage support tickets" ON public.support_tickets;
CREATE POLICY "Admins manage support tickets"
    ON public.support_tickets FOR ALL
    USING (public.has_admin_permission('support_read'))
    WITH CHECK (public.has_admin_permission('support_write'));

DROP POLICY IF EXISTS "Admins manage support replies" ON public.support_ticket_replies;
CREATE POLICY "Admins manage support replies"
    ON public.support_ticket_replies FOR ALL
    USING (public.has_admin_permission('support_read'))
    WITH CHECK (public.has_admin_permission('support_write'));

CREATE OR REPLACE FUNCTION public.get_support_tickets()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_rows jsonb;
BEGIN
    IF NOT public.has_admin_permission('support_read') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY t.updated_at DESC), '[]'::jsonb)
    INTO v_rows
    FROM public.support_tickets t;

    RETURN v_rows;
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_reply_support_ticket(
    p_ticket_id uuid,
    p_message text,
    p_attachment_url text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_admin_name text;
    v_msg text := btrim(coalesce(p_message, ''));
    v_reply jsonb;
BEGIN
    IF NOT public.has_admin_permission('support_write') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF v_msg = '' THEN
        RAISE EXCEPTION 'Reply message cannot be empty' USING ERRCODE = '22023';
    END IF;

    SELECT coalesce(full_name, email, 'مشرف الدعم') INTO v_admin_name FROM public.admin_users WHERE user_id = v_uid LIMIT 1;

    INSERT INTO public.support_ticket_replies (ticket_id, sender_type, sender_id, sender_name, message, attachment_url)
    VALUES (p_ticket_id, 'admin', v_uid, v_admin_name, v_msg, nullif(btrim(coalesce(p_attachment_url, '')), ''))
    RETURNING to_jsonb(support_ticket_replies) INTO v_reply;

    UPDATE public.support_tickets
    SET updated_at = now(),
        status = CASE WHEN status = 'new' THEN 'in_progress' ELSE status END,
        assigned_admin_id = coalesce(assigned_admin_id, v_uid),
        assigned_admin_name = coalesce(assigned_admin_name, v_admin_name)
    WHERE id = p_ticket_id;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        'REPLY_SUPPORT_TICKET',
        (SELECT teacher_id FROM public.support_tickets WHERE id = p_ticket_id),
        jsonb_build_object(
            'entity_type', 'support_ticket',
            'entity_id', p_ticket_id::text,
            'result_status', 'SUCCESS',
            'summary', 'إضافة رد إداري على تذكرة الدعم'
        )
    );

    RETURN jsonb_build_object('success', true, 'reply', v_reply);
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_update_support_ticket(
    p_ticket_id uuid,
    p_status text,
    p_assigned_admin_id uuid DEFAULT NULL,
    p_reason text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_old_status text;
    v_teacher_id uuid;
    v_status text := lower(btrim(coalesce(p_status, '')));
    v_assignee_name text;
BEGIN
    IF NOT public.has_admin_permission('support_write') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF v_status NOT IN ('new', 'in_progress', 'needs_info', 'resolved', 'closed') THEN
        RAISE EXCEPTION 'Invalid ticket status: %', p_status USING ERRCODE = '22023';
    END IF;

    SELECT status, teacher_id INTO v_old_status, v_teacher_id FROM public.support_tickets WHERE id = p_ticket_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Ticket not found' USING ERRCODE = 'P0002';
    END IF;

    IF p_assigned_admin_id IS NOT NULL THEN
        SELECT coalesce(full_name, email) INTO v_assignee_name FROM public.admin_users WHERE user_id = p_assigned_admin_id LIMIT 1;
    END IF;

    UPDATE public.support_tickets
    SET status = v_status,
        assigned_admin_id = coalesce(p_assigned_admin_id, assigned_admin_id),
        assigned_admin_name = coalesce(v_assignee_name, assigned_admin_name),
        close_reason = CASE WHEN v_status IN ('resolved', 'closed') THEN coalesce(nullif(btrim(coalesce(p_reason, '')), ''), close_reason) ELSE close_reason END,
        updated_at = now()
    WHERE id = p_ticket_id;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        CASE WHEN v_status = 'closed' THEN 'CLOSE_SUPPORT_TICKET' ELSE 'UPDATE_SUPPORT_TICKET' END,
        v_teacher_id,
        jsonb_build_object(
            'entity_type', 'support_ticket',
            'entity_id', p_ticket_id::text,
            'previous_value', jsonb_build_object('status', v_old_status),
            'new_value', jsonb_build_object('status', v_status),
            'reason', coalesce(p_reason, ''),
            'result_status', 'SUCCESS',
            'summary', 'تحديث حالة تذكرة الدعم من ' || v_old_status || ' إلى ' || v_status
        )
    );

    RETURN jsonb_build_object('success', true);
END;
$$;

-- ============================================================================
-- 5. System Settings (Super Admin Only + Audit Logged)
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.system_settings (
    key text PRIMARY KEY,
    category text NOT NULL DEFAULT 'general',
    value jsonb NOT NULL DEFAULT '{}'::jsonb,
    description text,
    updated_by uuid,
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.system_settings ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Admins read system settings" ON public.system_settings;
CREATE POLICY "Admins read system settings"
    ON public.system_settings FOR SELECT
    USING (public.is_admin());

DROP POLICY IF EXISTS "Super admin modify system settings" ON public.system_settings;
CREATE POLICY "Super admin modify system settings"
    ON public.system_settings FOR ALL
    USING (public.current_admin_role() = 'super_admin')
    WITH CHECK (public.current_admin_role() = 'super_admin');

INSERT INTO public.system_settings (key, category, value, description)
VALUES
    ('maintenance_mode', 'general', '{"enabled": false, "message": "المنصة قيد الصيانة المجدولة مؤقتاً"}'::jsonb, 'وضع الصيانة ورسالة التوقف'),
    ('trial_days', 'subscriptions', '{"days": 14, "auto_grant": true}'::jsonb, 'مدة الفترة التجريبية الافتراضية بالمنصة'),
    ('usage_limits', 'limits', '{"default_max_students": 50, "max_devices_per_teacher": 3}'::jsonb, 'حدود الاستخدام الافتراضية للمدرسين'),
    ('plan_display_options', 'plans', '{"show_annual_savings": true, "highlight_recommended": true, "currency_label": "ج.م"}'::jsonb, 'خيارات عرض الباقات في التطبيق'),
    ('feature_flags', 'features', '{"enable_manual_transfer": true, "enable_support_tickets": true, "enable_broadcast_push": true}'::jsonb, 'تفعيل أو تعطيل خصائص المنصة'),
    ('system_announcement', 'messages', '{"active": false, "title": "", "body": ""}'::jsonb, 'رسائل النظام العامة للمدرسين')
ON CONFLICT (key) DO NOTHING;

CREATE OR REPLACE FUNCTION public.get_system_settings()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_rows jsonb;
BEGIN
    IF NOT public.is_admin() THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(s) ORDER BY s.category, s.key), '[]'::jsonb)
    INTO v_rows
    FROM public.system_settings s;

    RETURN v_rows;
END;
$$;

CREATE OR REPLACE FUNCTION public.update_system_setting(
    p_key text,
    p_category text,
    p_value jsonb,
    p_reason text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_old jsonb;
BEGIN
    IF public.current_admin_role() IS DISTINCT FROM 'super_admin' THEN
        RAISE EXCEPTION 'Forbidden: Super Admin only' USING ERRCODE = '42501';
    END IF;

    SELECT value INTO v_old FROM public.system_settings WHERE key = p_key;

    INSERT INTO public.system_settings (key, category, value, updated_by, updated_at)
    VALUES (btrim(p_key), coalesce(nullif(btrim(p_category), ''), 'general'), coalesce(p_value, '{}'::jsonb), v_uid, now())
    ON CONFLICT (key) DO UPDATE SET
        category = EXCLUDED.category,
        value = EXCLUDED.value,
        updated_by = v_uid,
        updated_at = now();

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        'UPDATE_SYSTEM_SETTING',
        NULL,
        jsonb_build_object(
            'entity_type', 'system_setting',
            'entity_id', btrim(p_key),
            'previous_value', coalesce(v_old, '{}'::jsonb),
            'new_value', coalesce(p_value, '{}'::jsonb),
            'reason', coalesce(p_reason, 'تحديث إعدادات النظام'),
            'result_status', 'SUCCESS',
            'summary', 'تعديل إعداد النظام: ' || btrim(p_key)
        )
    );

    RETURN jsonb_build_object('success', true);
END;
$$;

-- ============================================================================
-- 6. Extended Dashboard, Subscription Control & Student Overview RPCs
-- ============================================================================
CREATE OR REPLACE FUNCTION public.get_admin_dashboard_extended()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_new_today int := 0;
    v_new_month int := 0;
    v_incomplete int := 0;
    v_revenue_today numeric := 0;
    v_prev_month_revenue numeric := 0;
    v_by_plan jsonb := '[]'::jsonb;
BEGIN
    IF NOT public.is_admin() THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    SELECT
        count(*) FILTER (WHERE created_at >= date_trunc('day', now())),
        count(*) FILTER (WHERE created_at >= date_trunc('month', now())),
        count(*) FILTER (WHERE coalesce(btrim(full_name), '') = '' OR coalesce(btrim(phone_number), '') = '')
    INTO v_new_today, v_new_month, v_incomplete
    FROM public.teachers;

    SELECT
        coalesce(sum(amount) FILTER (WHERE created_at >= date_trunc('day', now())), 0),
        coalesce(sum(amount) FILTER (WHERE created_at >= date_trunc('month', now()) - interval '1 month' AND created_at < date_trunc('month', now())), 0)
    INTO v_revenue_today, v_prev_month_revenue
    FROM public.subscription_payment_requests
    WHERE lower(coalesce(status, '')) IN ('approved', 'accepted', 'confirmed', 'paid', 'معتمد', 'مقبول')
      AND amount > 0;

    SELECT coalesce(jsonb_agg(row_to_json(p)), '[]'::jsonb)
    INTO v_by_plan
    FROM (
        SELECT
            coalesce(sp.name, spr.plan_id::text, 'باقة غير محددة') AS plan_name,
            count(*) AS approved_count,
            coalesce(sum(spr.amount), 0) AS total_revenue
        FROM public.subscription_payment_requests spr
        LEFT JOIN public.subscription_plans sp ON sp.id = spr.plan_id
        WHERE lower(coalesce(spr.status, '')) IN ('approved', 'accepted', 'confirmed', 'paid', 'معتمد', 'مقبول')
          AND spr.amount > 0
        GROUP BY coalesce(sp.name, spr.plan_id::text, 'باقة غير محددة')
        ORDER BY total_revenue DESC
    ) p;

    RETURN jsonb_build_object(
        'new_teachers_today', v_new_today,
        'new_teachers_month', v_new_month,
        'incomplete_registrations', v_incomplete,
        'revenue_today', v_revenue_today,
        'previous_month_revenue', v_prev_month_revenue,
        'revenue_by_plan', v_by_plan
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_manage_subscription(
    p_teacher_id uuid,
    p_action text,
    p_plan_id uuid DEFAULT NULL,
    p_duration_days int DEFAULT 30,
    p_reason text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_act text := lower(btrim(coalesce(p_action, '')));
    v_old_teacher jsonb;
    v_reason text := btrim(coalesce(p_reason, ''));
    v_new_end timestamptz;
BEGIN
    IF NOT public.has_admin_permission('subscriptions_write') THEN
        RAISE EXCEPTION 'Unauthorized' USING ERRCODE = '42501';
    END IF;

    IF v_reason = '' THEN
        RAISE EXCEPTION 'Reason is required for subscription modification' USING ERRCODE = '22023';
    END IF;

    SELECT jsonb_build_object(
        'subscription_status', subscription_status,
        'subscription_end_date', subscription_end_date,
        'plan_id', plan_id
    )
    INTO v_old_teacher
    FROM public.teachers WHERE id = p_teacher_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Teacher not found' USING ERRCODE = 'P0002';
    END IF;

    IF v_act IN ('upgrade', 'downgrade', 'change_plan') THEN
        v_new_end := now() + make_interval(days => greatest(1, coalesce(p_duration_days, 30)));
        UPDATE public.teachers
        SET plan_id = coalesce(p_plan_id, plan_id),
            subscription_status = 'active',
            subscription_start_date = coalesce(subscription_start_date, now()),
            subscription_end_date = greatest(coalesce(subscription_end_date, now()), now())
        WHERE id = p_teacher_id;
    ELSIF v_act = 'grant_grace' THEN
        v_new_end := greatest(coalesce((SELECT subscription_end_date FROM public.teachers WHERE id = p_teacher_id), now()), now()) + make_interval(days => greatest(1, coalesce(p_duration_days, 7)));
        UPDATE public.teachers
        SET subscription_status = 'active',
            subscription_end_date = v_new_end
        WHERE id = p_teacher_id;
    ELSIF v_act = 'cancel' THEN
        UPDATE public.teachers
        SET subscription_status = 'cancelled'
        WHERE id = p_teacher_id;
    ELSE
        RAISE EXCEPTION 'Invalid subscription action: %', p_action USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.admin_audit_logs (admin_id, action, target_teacher_id, details)
    VALUES (
        v_uid,
        'SUBSCRIPTION_' || upper(v_act),
        p_teacher_id,
        jsonb_build_object(
            'entity_type', 'teacher_subscription',
            'entity_id', p_teacher_id::text,
            'previous_value', coalesce(v_old_teacher, '{}'::jsonb),
            'new_value', jsonb_build_object('action', v_act, 'plan_id', p_plan_id, 'duration_days', p_duration_days),
            'reason', v_reason,
            'result_status', 'SUCCESS',
            'summary', 'إجراء اشتراك (' || v_act || '): ' || v_reason
        )
    );

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.current_admin_role() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.current_admin_role() TO authenticated;

REVOKE ALL ON FUNCTION public.has_admin_permission(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.has_admin_permission(text) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_get_users() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_get_users() TO authenticated;

REVOKE ALL ON FUNCTION public.admin_upsert_user(uuid, text, text, text, jsonb, boolean, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_upsert_user(uuid, text, text, text, jsonb, boolean, text) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_record_login() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_record_login() TO authenticated;

REVOKE ALL ON FUNCTION public.get_admin_notifications(int) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_admin_notifications(int) TO authenticated;

REVOKE ALL ON FUNCTION public.mark_admin_notification_read(uuid, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.mark_admin_notification_read(uuid, boolean) TO authenticated;

REVOKE ALL ON FUNCTION public.send_teacher_broadcast_notification(text, jsonb, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.send_teacher_broadcast_notification(text, jsonb, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.get_support_tickets() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_support_tickets() TO authenticated;

REVOKE ALL ON FUNCTION public.admin_reply_support_ticket(uuid, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_reply_support_ticket(uuid, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_update_support_ticket(uuid, text, uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_update_support_ticket(uuid, text, uuid, text) TO authenticated;

REVOKE ALL ON FUNCTION public.get_system_settings() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_system_settings() TO authenticated;

REVOKE ALL ON FUNCTION public.update_system_setting(text, text, jsonb, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.update_system_setting(text, text, jsonb, text) TO authenticated;

REVOKE ALL ON FUNCTION public.get_admin_dashboard_extended() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_admin_dashboard_extended() TO authenticated;

REVOKE ALL ON FUNCTION public.admin_manage_subscription(uuid, text, uuid, int, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.admin_manage_subscription(uuid, text, uuid, int, text) TO authenticated;
